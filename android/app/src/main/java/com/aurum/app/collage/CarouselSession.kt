package com.aurum.app.collage

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.aurum.app.AppContainer
import com.aurum.app.imaging.ImageLoader
import com.aurum.app.imaging.OverlayPainter
import com.aurum.app.imaging.PhotoExporter
import com.aurum.app.l10n.tr
import com.aurum.core.AspectPreset
import com.aurum.core.AtelierDraft
import com.aurum.core.CarouselCut
import com.aurum.core.Entitlement
import com.aurum.core.ExportGate
import com.aurum.core.PixelSize
import com.aurum.core.PrintRecord
import com.aurum.core.SourceAsset
import com.aurum.core.wholeSeconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Drives the carousel splitter (the counterpart of iOS `CarouselViewModel`):
 * one wide photo cut into 2-10 panels that line up seamlessly when swiped,
 * saved to the library in order.
 */
class CarouselSession(
    private val app: Application,
    private val container: AppContainer,
    private val scope: CoroutineScope,
    /** The carousel to go on with; null starts an empty one. */
    draft: AtelierDraft? = null,
) : AtelierSession {
    sealed interface Phase {
        data object Empty : Phase
        data object Loading : Phase
        data object Ready : Phase
        data class Exporting(val done: Int, val total: Int) : Phase
        data class Saved(val count: Int) : Phase
        data class Failed(val message: String) : Phase
    }

    var source by mutableStateOf(draft?.carousel?.source)
        private set
    var count by mutableStateOf(draft?.carousel?.count ?: 3)
        private set
    var aspect by mutableStateOf(draft?.carousel?.aspect ?: AspectPreset.portrait)
        private set
    /** Where the strip lies on the photo's free side, 0 to 1. */
    var position by mutableStateOf(draft?.carousel?.position ?: 0.5)
        private set
    /** The whole photo at preview size. */
    var preview by mutableStateOf<ImageBitmap?>(null)
        private set
    var phase by mutableStateOf<Phase>(Phase.Empty)
        private set

    private val painter = OverlayPainter(app)
    private val keeper = AtelierKeeper(container.atelierDrafts, scope, draft) { id ->
        source?.let { AtelierDraft(id, carousel = CarouselCut(it, count, aspect, position)) }
    }

    init {
        source?.let { load(it) }
    }

    override fun keep(withPicture: Boolean) = keeper.keep(withPicture)
    override fun close() = keeper.close()

    val panelAspect: Double get() = aspect.ratio ?: 1.0

    val canExport: Boolean
        get() = preview != null && (phase is Phase.Ready || phase is Phase.Saved || phase is Phase.Failed)

    /** Panels as pixel rects of [preview]. */
    val panelRects: List<Rect>
        get() = preview?.let { CarouselRenderer.panelRects(it.width, it.height, count, panelAspect, position) }.orEmpty()

    fun updateCount(value: Int) {
        val clamped = clampCount(value)
        if (clamped == count) return
        count = clamped
        changed()
    }

    fun updateAspect(value: AspectPreset) {
        if (value == aspect) return
        aspect = value
        changed()
    }

    /** Slides the strip over the photo. */
    fun slide(to: Double) {
        val next = to.coerceIn(0.0, 1.0)
        if (next == position) return
        position = next
        resetPhase()
        keeper.keepAtRest()
    }

    private fun changed() {
        resetPhase()
        keeper.keep()
    }

    fun choosePhoto(uri: Uri) {
        scope.launch {
            val before = phase
            phase = Phase.Loading
            val picked = withContext(Dispatchers.IO) { atelierSource(app, uri) }
            if (picked == null) {
                phase = if (preview != null) before else Phase.Failed(app.tr("This photo couldn't be opened."))
                return@launch
            }
            source = picked
            position = 0.5
            keeper.keep()
            load(picked)
        }
    }

    private fun load(from: SourceAsset) {
        phase = Phase.Loading
        preview = null
        scope.launch {
            val bitmap = withContext(Dispatchers.IO) { ImageLoader.decode(app, Uri.parse(from.localIdentifier), PREVIEW_PIXEL_SIZE) }
            preview = bitmap?.asImageBitmap()
            phase = if (bitmap == null) Phase.Failed(app.tr("This photo couldn't be opened.")) else Phase.Ready
        }
    }

    private fun resetPhase() {
        if (preview != null && phase !is Phase.Exporting) phase = Phase.Ready
    }

    fun permissionDenied() {
        phase = Phase.Failed(app.tr("AURUM needs permission to add photos. You can allow it in Settings."))
    }

    /**
     * Free exports follow the photo rules (panels up to 2048 px); the small
     * mark goes on the last panel only, so the swipe stays clean.
     */
    fun export(entitlement: Entitlement) {
        val uri = source?.let { Uri.parse(it.localIdentifier) } ?: return
        if (!canExport) return
        val isFree = entitlement == Entitlement.free
        val panelSide = if (isFree) ExportGate.FREE_MAX_PIXEL_SIZE else MEMBER_PANEL_SIDE
        val total = count
        val aspectRatio = panelAspect
        val at = position
        phase = Phase.Exporting(0, total)
        // What is printed is kept first, so the print is never older than the work.
        keeper.keep()
        val startedAt = Instant.now().wholeSeconds
        scope.launch {
            phase = try {
                val saved = withContext(Dispatchers.Default) {
                    // Enough pixels for every panel at full panel size, within reason and within memory.
                    val full = ImageLoader.size(app, uri) ?: throw IllegalStateException("unreadable source")
                    val needed = min(panelSide * max(total, 1) * 1.1, 12_000.0).toInt()
                    val image = ImageLoader.decode(app, uri, min(needed, memoryLimitedLongest(full))) ?: throw IllegalStateException("decode failed")
                    val exporter = PhotoExporter(app, container.renderer, painter, container.brand.watermarkText)
                    try {
                        var first: Pair<PrintRecord, Bitmap>? = null
                        val rects = CarouselRenderer.panelRects(image.width, image.height, total, aspectRatio, at)
                        rects.forEachIndexed { index, rect ->
                            val panel = CarouselRenderer.cut(image, rect, panelSide)
                            try {
                                if (isFree && index == rects.lastIndex) {
                                    painter.drawWatermark(Canvas(panel), container.brand.watermarkText, panel.width.toFloat(), panel.height.toFloat())
                                }
                                val saved = exporter.saveToLibrary(panel, "_${index + 1}")
                                if (index == 0) {
                                    first = PrintRecord(createdAt = startedAt, kind = PrintRecord.CAROUSEL, documentID = keeper.id, assetID = saved.toString(), width = panel.width, height = panel.height) to
                                        PhotoExporter.thumbnail(panel)
                                }
                            } finally {
                                panel.recycle()
                            }
                            withContext(Dispatchers.Main) { phase = Phase.Exporting(index + 1, total) }
                        }
                        // One print for the whole carousel, shown by its first panel.
                        first?.let { (record, thumbnail) -> container.prints.record(record, thumbnail) }
                        rects.size
                    } finally {
                        image.recycle()
                    }
                }
                Phase.Saved(saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Phase.Failed(app.tr("The export didn't finish. Please try again."))
            } catch (e: OutOfMemoryError) {
                Phase.Failed(app.tr("The export didn't finish. Please try again."))
            }
        }
    }

    /** The longest side that keeps the decoded photo (about 4 bytes a pixel) within ~40% of the heap. */
    private fun memoryLimitedLongest(size: PixelSize): Int {
        val maxPixels = Runtime.getRuntime().maxMemory() * 0.4 / 4.0
        val aspect = size.width.toDouble() / max(1, size.height)
        val longest = if (aspect >= 1) sqrt(maxPixels * aspect) else sqrt(maxPixels / aspect)
        return max(512, longest.toInt())
    }

    companion object {
        const val MIN_PANELS = 2
        const val MAX_PANELS = 10
        const val PREVIEW_PIXEL_SIZE = 1600
        /** Longest side of each exported panel for members. */
        const val MEMBER_PANEL_SIDE = 2160

        /** Panel shapes offered: the common feed shapes. */
        val aspects = listOf(AspectPreset.portrait, AspectPreset.square, AspectPreset.landscape)

        fun clampCount(value: Int): Int = min(max(value, MIN_PANELS), MAX_PANELS)
    }
}
