package com.aurum.app.collage

import android.app.Application
import android.graphics.Canvas
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.aurum.app.AppContainer
import com.aurum.app.imaging.ImageLoader
import com.aurum.app.imaging.OverlayPainter
import com.aurum.app.imaging.PhotoExporter
import com.aurum.app.l10n.tr
import com.aurum.core.AtelierDraft
import com.aurum.core.CollageCellGeometry
import com.aurum.core.CollageLayout
import com.aurum.core.CollageProject
import com.aurum.core.Entitlement
import com.aurum.core.ExportDecision
import com.aurum.core.PrintRecord
import com.aurum.core.ExportGate
import com.aurum.core.Tier
import com.aurum.core.render.RenderPurpose
import com.aurum.core.wholeSeconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/**
 * Drives the collage editor (the counterpart of iOS `CollageViewModel`):
 * layout, photos per cell, swapping, per-cell framing, spacing, corners and
 * background, then export. [scope] outlives the screen so a running export is
 * not cancelled by closing it.
 */
class CollageSession(
    private val app: Application,
    private val container: AppContainer,
    private val scope: CoroutineScope,
    /** The collage to go on with; null starts an empty one. */
    draft: AtelierDraft? = null,
    /** Some of its photos are gone from the phone. */
    hasLostPhotos: Boolean = false,
) : AtelierSession {
    sealed interface Phase {
        data object Editing : Phase
        data object Exporting : Phase
        data class Saved(val uri: Uri) : Phase
        data class Failed(val message: String) : Phase
    }

    var project by mutableStateOf(draft?.collage ?: CollageProject.of(CollageLayout.library.first { it.tier == Tier.free }))
        private set
    val thumbnails = mutableStateMapOf<String, ImageBitmap>()
    var selectedCell by mutableStateOf<Int?>(null)
        private set
    var phase by mutableStateOf(if (hasLostPhotos) Phase.Failed(app.tr("Some photos are no longer on this phone. The rest of the collage is here.")) else Phase.Editing)
        private set
    var isPaywallPresented by mutableStateOf(false)

    private val loading = HashSet<String>()
    private val painter = OverlayPainter(app)
    private val keeper = AtelierKeeper(container.atelierDrafts, scope, draft) { id ->
        project.takeIf { it.filledCount > 0 }?.let { AtelierDraft(id, collage = it) }
    }

    init {
        project.cells.filterNotNull().forEach { loadThumbnail(it.source.localIdentifier) }
    }

    override fun keep(withPicture: Boolean) = keeper.keep(withPicture)
    override fun close() = keeper.close()

    val layouts: List<CollageLayout> get() = CollageLayout.library
    val emptyCellCount: Int get() = project.cells.count { it == null }
    val canExport: Boolean get() = project.filledCount > 0 && phase != Phase.Exporting

    fun decision(entitlement: Entitlement): ExportDecision = ExportGate.collageDecision(project, entitlement)

    // Layout and photos

    fun setLayout(layout: CollageLayout) {
        project = project.withLayout(layout)
        selectedCell = null
        resetPhase()
        keeper.keep()
    }

    /** Fills empty cells with picked photos, in picking order. */
    fun add(uris: List<Uri>) {
        scope.launch {
            val sources = withContext(Dispatchers.IO) { uris.mapNotNull { atelierSource(app, it) } }
            // More photos than empty cells: move to the smallest free layout that holds them all, so none are dropped.
            val needed = project.filledCount + sources.size
            if (needed > project.layout.photoCount) {
                CollageLayout.library
                    .filter { it.tier == Tier.free && it.photoCount >= needed }
                    .minByOrNull { it.photoCount }
                    ?.let { project = project.withLayout(it) }
            }
            for (source in sources) {
                val (next, _) = project.add(source) ?: break
                project = next
                loadThumbnail(source.localIdentifier)
            }
            resetPhase()
            keeper.keep()
        }
    }

    /** Puts a photo in one cell, replacing what was there. */
    fun replace(index: Int, uri: Uri) {
        scope.launch {
            val source = withContext(Dispatchers.IO) { atelierSource(app, uri) } ?: return@launch
            project = project.assign(CollageProject.Cell.of(source), index)
            loadThumbnail(source.localIdentifier)
            selectedCell = null
            keeper.keep()
        }
    }

    fun clear(index: Int) {
        project = project.assign(null, index)
        selectedCell = null
        keeper.keep()
    }

    /** Tapping a cell selects it; tapping another while one is selected swaps them. Returns true when it swapped. */
    fun tap(index: Int): Boolean {
        resetPhase()
        val selected = selectedCell
        if (selected != null) {
            if (selected == index) {
                selectedCell = null
                return false
            }
            project = project.swapCells(selected, index)
            selectedCell = null
            keeper.keep()
            return true
        }
        selectedCell = index
        return false
    }


    private fun loadThumbnail(id: String) {
        if (thumbnails.containsKey(id) || !loading.add(id)) return
        scope.launch {
            val bitmap = withContext(Dispatchers.IO) { ImageLoader.decode(app, Uri.parse(id), THUMBNAIL_SIDE) }
            if (bitmap != null) thumbnails[id] = bitmap.asImageBitmap()
            loading.remove(id)
        }
    }

    // Framing

    /** Pans (in cell pixels) and zooms a cell's photo by the change since the last event. */
    fun adjust(index: Int, panX: Double, panY: Double, zoomChange: Double, cellWidth: Double, cellHeight: Double) {
        val cell = project.cells.getOrNull(index) ?: return
        val iw = cell.source.pixelSize.width.toDouble()
        val ih = cell.source.pixelSize.height.toDouble()
        val zoom = (cell.zoom * zoomChange).coerceIn(1.0, 4.0)
        val center = CollageCellGeometry.panned(cell.center, panX, panY, cellWidth, cellHeight, iw, ih, zoom)
        project = project.assign(CollageProject.Cell(cell.source, zoom, center), index)
        resetPhase()
        keeper.keepAtRest()
    }

    fun setSpacing(value: Double) {
        project = project.copy(spacing = value.coerceIn(CollageProject.SPACING_RANGE.start, CollageProject.SPACING_RANGE.endInclusive))
        resetPhase()
        keeper.keepAtRest()
    }

    fun setCornerRadius(value: Double) {
        project = project.copy(cornerRadius = value.coerceIn(CollageProject.CORNER_RADIUS_RANGE.start, CollageProject.CORNER_RADIUS_RANGE.endInclusive))
        resetPhase()
        keeper.keepAtRest()
    }

    fun setBackground(hex: String) {
        project = project.copy(backgroundHex = CollageProject.normalizedHex(hex) ?: project.backgroundHex)
        resetPhase()
        keeper.keep()
    }

    fun permissionDenied() {
        phase = Phase.Failed(app.tr("AURUM needs permission to add photos. You can allow it in Settings."))
    }

    // Export

    /** Membership is asked for here and only here, when the layout is a member's. */
    fun export() {
        if (!canExport) return
        val allowed = when (val d = decision(container.membership.entitlement.value)) {
            is ExportDecision.Allowed -> d
            is ExportDecision.RequiresMembership -> {
                isPaywallPresented = true
                return
            }
        }
        phase = Phase.Exporting
        val snapshot = project
        // What is printed is kept first, so the print is never older than the work.
        keeper.keep()
        val startedAt = Instant.now().wholeSeconds
        scope.launch {
            phase = try {
                val uri = withContext(Dispatchers.Default) { renderAndSave(snapshot, allowed, startedAt) }
                Phase.Saved(uri)
            } catch (e: CancellationException) {
                phase = Phase.Editing
                throw e
            } catch (e: RenderPurpose.MissingCellPhoto) {
                Phase.Failed(app.tr("Photo %lld couldn't be opened. Replace it or remove it.", e.index + 1))
            } catch (e: Exception) {
                Phase.Failed(app.tr("The export didn't finish. Please try again."))
            } catch (e: OutOfMemoryError) {
                Phase.Failed(app.tr("The export didn't finish. Please try again."))
            }
        }
    }

    /** Puts away what the status line said about the last save. */
    private fun resetPhase() { if (phase != Phase.Exporting) phase = Phase.Editing }

    private suspend fun renderAndSave(snapshot: CollageProject, allowed: ExportDecision.Allowed, startedAt: Instant): Uri {
        val longest = allowed.maxPixelSize ?: MEMBER_LONGEST_SIDE
        val (width, height) = CollageRenderer.canvasSize(snapshot.layout, longest)
        val bitmap = CollageRenderer.render(app, snapshot, width, height, RenderPurpose.export)
        try {
            if (allowed.watermark) {
                painter.drawWatermark(Canvas(bitmap), container.brand.watermarkText, width.toFloat(), height.toFloat())
            }
            val exporter = PhotoExporter(app, container.renderer, painter, container.brand.watermarkText)
            val uri = exporter.saveToLibrary(bitmap)
            container.prints.record(
                PrintRecord(createdAt = startedAt, kind = PrintRecord.COLLAGE, documentID = keeper.id, assetID = uri.toString(), width = width, height = height),
                PhotoExporter.thumbnail(bitmap),
            )
            return uri
        } finally {
            bitmap.recycle()
        }
    }

    companion object {
        /** Longest side of a member export; free exports use the gate's limit. */
        const val MEMBER_LONGEST_SIDE = 4096
        const val THUMBNAIL_SIDE = 600

        /** Background colours offered under the canvas. */
        val backgrounds = listOf("#0B0B0C", "#F4EFE6", "#E9D9BC", "#F2DEDB", "#3A3F44", "#FFFFFF")
    }
}
