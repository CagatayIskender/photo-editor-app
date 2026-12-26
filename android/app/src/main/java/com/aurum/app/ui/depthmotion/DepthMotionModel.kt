package com.aurum.app.ui.depthmotion

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aurum.app.AppContainer
import com.aurum.app.collage.AtelierKeeper
import com.aurum.app.collage.AtelierSession
import com.aurum.app.collage.atelierSource
import com.aurum.app.data.PrintStore
import com.aurum.app.depth.DepthEstimator
import com.aurum.app.depth.DepthMotionExporter
import com.aurum.app.depth.DepthMotionRenderer
import com.aurum.app.imaging.ImageLoader
import com.aurum.app.imaging.OverlayPainter
import com.aurum.app.l10n.tr
import com.aurum.core.AtelierDraft
import com.aurum.core.DepthMotion
import com.aurum.core.DepthMotionPreset
import com.aurum.core.DepthScene
import com.aurum.core.Entitlement
import com.aurum.core.PixelSize
import com.aurum.core.PrintRecord
import com.aurum.core.SourceAsset
import com.aurum.core.wholeSeconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/** Where 3D Motion is, the counterpart of `DepthMotionViewModel.Phase`. */
sealed interface DepthMotionPhase {
    data object Empty : DepthMotionPhase
    data object Loading : DepthMotionPhase
    data object Ready : DepthMotionPhase
    data class Exporting(val progress: Double) : DepthMotionPhase
    data class Saved(val uri: Uri) : DepthMotionPhase
    data class Failed(val message: String) : DepthMotionPhase
}

/**
 * Drives 3D Motion: one photo, a camera move and its intensity, a live
 * looping preview, and export as a video to Movies/AURUM. Ported from the iOS
 * `DepthMotionViewModel`; all work is on the device.
 */
class DepthMotionModel(
    private val context: Context,
    private val container: AppContainer,
    /** Outlives the screen, so turning the phone or closing the page doesn't cut off a running export. */
    private val scope: CoroutineScope,
    /** The move to go on with; null starts an empty one. */
    draft: AtelierDraft? = null,
) : AtelierSession {
    var source by mutableStateOf(draft?.depthMotion?.source)
        private set
    var preset by mutableStateOf(draft?.depthMotion?.preset ?: DepthMotionPreset.dolly)
        private set
    var intensity by mutableStateOf(draft?.depthMotion?.intensity ?: 0.6)
        private set
    var phase by mutableStateOf<DepthMotionPhase>(DepthMotionPhase.Empty)
        private set
    /** The preview-size layers, drawn every frame by the preview. */
    var renderer by mutableStateOf<DepthMotionRenderer?>(null)
        private set
    /** Android always estimates depth (see [DepthEstimator]). */
    var usesRealDepth by mutableStateOf(false)
        private set
    var isPaywallPresented by mutableStateOf(false)

    private var loadJob: Job? = null
    private val painter by lazy { OverlayPainter(context) }
    private val keeper = AtelierKeeper(container.atelierDrafts, scope, draft) { id ->
        source?.let { AtelierDraft(id, depthMotion = DepthScene(it, preset, intensity)) }
    }

    init {
        source?.let { load(it) }
    }

    override fun keep(withPicture: Boolean) = keeper.keep(withPicture)

    override fun close() {
        loadJob?.cancel()
        keeper.close()
    }

    val motion: DepthMotion get() = DepthMotion.of(preset, intensity)

    val isReady: Boolean get() = renderer != null && phase !is DepthMotionPhase.Exporting && phase != DepthMotionPhase.Loading

    fun requiresMembership(entitlement: Entitlement): Boolean = DepthMotion.requiresMembership(preset, entitlement)

    fun choosePreset(value: DepthMotionPreset) {
        if (value == preset) return
        preset = value
        reset()
        keeper.keep()
    }

    fun turnIntensity(value: Double) {
        intensity = value
        reset()
        keeper.keepAtRest()
    }

    // Loading

    fun choosePhoto(uri: Uri) {
        loadJob?.cancel()
        val before = phase
        phase = DepthMotionPhase.Loading
        loadJob = scope.launch {
            val picked = withContext(Dispatchers.IO) { atelierSource(context, uri) }
            if (picked == null) {
                phase = if (renderer != null) before else DepthMotionPhase.Failed(context.tr("This photo couldn't be opened."))
                return@launch
            }
            source = picked
            keeper.keep()
            load(picked)
        }
    }

    private fun load(from: SourceAsset) {
        phase = DepthMotionPhase.Loading
        renderer = null
        loadJob = scope.launch {
            try {
                val prepared = withContext(Dispatchers.Default) {
                    val image = ImageLoader.decode(context, Uri.parse(from.localIdentifier), PREVIEW_PIXEL_SIZE) ?: return@withContext null
                    try {
                        val depth = DepthEstimator.depth(image)
                        DepthMotionRenderer.prepare(image, depth)
                    } finally {
                        image.recycle()
                    }
                }
                if (prepared == null) {
                    phase = DepthMotionPhase.Failed(context.tr("This photo couldn't be opened."))
                } else {
                    usesRealDepth = !prepared.depth.isEstimated
                    renderer = prepared
                    phase = DepthMotionPhase.Ready
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Includes OutOfMemoryError on very large photos.
                phase = DepthMotionPhase.Failed(context.tr("This photo couldn't be opened."))
            }
        }
    }

    // Export

    fun export(entitlement: Entitlement) {
        val photo = source?.let { Uri.parse(it.localIdentifier) } ?: return
        val preview = renderer ?: return
        if (requiresMembership(entitlement)) {
            isPaywallPresented = true
            return
        }
        if (phase is DepthMotionPhase.Exporting) return
        phase = DepthMotionPhase.Exporting(0.0)
        val watermark = if (entitlement == Entitlement.free) container.brand.watermarkText else null
        val move = motion
        // What is printed is kept first, so the print is never older than the work.
        keeper.keep()
        val startedAt = Instant.now().wholeSeconds
        scope.launch {
            try {
                val uri = withContext(Dispatchers.Default) {
                    val image = ImageLoader.decode(context, photo, DepthMotion.EXPORT_LONGEST_SIDE)
                        ?: throw DepthMotionExporter.ExportFailed("decode failed")
                    val size = DepthMotion.exportSize(image.width, image.height)
                    val full = try {
                        DepthMotionRenderer.prepare(image, preview.depth)
                    } finally {
                        image.recycle()
                    }
                    val overlay: ((android.graphics.Canvas, Float, Float) -> Unit)? =
                        watermark?.let { text -> { canvas: android.graphics.Canvas, w: Float, h: Float -> painter.drawWatermark(canvas, text, w, h) } }
                    val saved = DepthMotionExporter.export(context, full, move, DURATION, size.width, size.height, overlay) { value ->
                        if (phase is DepthMotionPhase.Exporting) phase = DepthMotionPhase.Exporting(value)
                    }
                    val record = PrintRecord(
                        createdAt = startedAt, kind = PrintRecord.VIDEO, documentID = keeper.id,
                        assetID = saved.toString(), width = size.width, height = size.height,
                    )
                    container.prints.record(record, still(full, move))
                    saved
                }
                phase = DepthMotionPhase.Saved(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                phase = DepthMotionPhase.Failed(context.tr("The export didn't finish. Please try again."))
            }
        }
    }

    /** Android 8–9 refused the storage permission needed to add a video. */
    fun permissionDenied() {
        phase = DepthMotionPhase.Failed(context.tr("AURUM needs permission to add videos. You can allow it in Settings."))
    }

    /** One frame of the move, to stand for the video in the Vault. */
    private fun still(renderer: DepthMotionRenderer, move: DepthMotion): Bitmap {
        val fit = PixelSize(renderer.width, renderer.height).fitting(PrintStore.THUMBNAIL_SIZE)
        val picture = Bitmap.createBitmap(fit.width, fit.height, Bitmap.Config.ARGB_8888)
        renderer.draw(Canvas(picture), fit.width.toFloat(), fit.height.toFloat(), move, DURATION / 4, DURATION)
        return picture
    }

    /** Switches to a free move, for the paywall's alternative. */
    fun useFreeMove() {
        choosePreset(DepthMotionPreset.dolly)
        isPaywallPresented = false
    }

    /** Back to the ready state after a save or a failed export. */
    private fun reset() {
        if (isReady) phase = DepthMotionPhase.Ready
    }

    companion object {
        /** Preview proxy size and loop length, as on iOS. */
        const val PREVIEW_PIXEL_SIZE = 900
        const val DURATION = DepthMotion.DEFAULT_DURATION
    }
}
