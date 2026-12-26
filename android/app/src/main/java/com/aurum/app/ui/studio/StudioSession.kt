package com.aurum.app.ui.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.aurum.app.AppContainer
import com.aurum.app.data.DraftStore
import com.aurum.app.imaging.EditRendering
import com.aurum.app.ondevice.FaceCache
import com.aurum.app.imaging.ImageLoader
import com.aurum.app.imaging.OverlayPainter
import com.aurum.app.imaging.PhotoExporter
import com.aurum.core.EditDocument
import com.aurum.core.EditHistory
import com.aurum.core.ExportGate
import com.aurum.core.LookApplication
import com.aurum.core.LookPicks
import com.aurum.core.LookRecipe
import com.aurum.core.Overlay
import com.aurum.core.Preset
import com.aurum.core.PrintRecord
import com.aurum.core.render.PixelRenderer
import com.aurum.core.wholeSeconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

enum class StudioTool(val titleKey: String) { looks("Looks"), adjust("Adjust"), retouch("Retouch"), crop("Crop"), text("Text"), stickers("Stickers") }

/**
 * One photo open in the Studio: the document and its undo history, the
 * preview rendered off the main thread, and the look thumbnails.
 *
 * Sliders and gestures edit inside a history transaction (begin, update...,
 * end), so one drag is one undo step, as on iOS.
 */
class StudioSession(
    private val context: Context,
    val container: AppContainer,
    val sourceUri: Uri,
    initial: EditDocument,
    private val scope: CoroutineScope,
) {
    private val history = EditHistory(initial)
    internal val appContext: Context = context.applicationContext
    val painter = OverlayPainter(context)
    private val renderer: PixelRenderer get() = container.renderer
    val catalog get() = container.catalog

    var document by mutableStateOf(initial)
        private set
    private var historyVersion by mutableIntStateOf(0)
    val canUndo: Boolean get() { historyVersion; return history.canUndo }
    val canRedo: Boolean get() { historyVersion; return history.canRedo }

    var tool by mutableStateOf(StudioTool.looks)
    var selectedOverlayID by mutableStateOf<UUID?>(null)

    /** Graded and cropped preview, about 1280 px on the long side. */
    var preview by mutableStateOf<ImageBitmap?>(null)
        private set
    /** The cropped photo without looks, for press-and-hold compare. */
    var original by mutableStateOf<ImageBitmap?>(null)
        private set
    var isLoading by mutableStateOf(true)
        private set
    var loadFailed by mutableStateOf(false)
        private set

    /** Look id -> the photo in that look, small, for the Looks strip. */
    val thumbnails = mutableStateMapOf<String, ImageBitmap>()

    private var base: Bitmap? = null
    /** The document as opened; closing without changes saves no draft. */
    private var baseline: EditDocument = initial
    private val renderRequests = MutableStateFlow<EditDocument?>(null)
    private var renderJob: Job? = null

    // ---------------------------------------------------------------- the six frames

    /** True while the photo is shown as six frames instead of on the canvas. */
    var isChoosingLook by mutableStateOf(false)
        private set
    /** The six frames; null until the photo is open. */
    var lookSheet by mutableStateOf<LookSheetState?>(null)
        private set
    private var lookSheetCrop = initial.crop
    /** True when the photo opened on the six frames and nothing is on the canvas yet, so leaving them leaves the Studio. */
    val isLookSheetFirst: Boolean get() = isChoosingLook && preview == null

    private fun dealLookSheet(photo: Bitmap): Job {
        lookSheet?.stop()
        lookSheetCrop = document.crop
        val sheet = LookSheetState(
            EditRendering.crop(photo, document.crop), catalog, renderer,
            taste = container.prefs.vibes, seed = sourceUri.toString().hashCode(), scope = scope,
        )
        lookSheet = sheet
        return sheet.deal()
    }

    /** Back to the six frames from the Looks panel. */
    fun showLookSheet() {
        val photo = base ?: return
        if (lookSheet == null || lookSheetCrop != document.crop) dealLookSheet(photo)
        isChoosingLook = true
    }

    /** The person's choice on the six frames. Undo takes it off again. */
    fun keepLook(look: LookRecipe) {
        lookSheet?.finishedPrint(look.id)?.let { if (document.operations.isEmpty()) preview = it }
        commit(document.applyLook(look.id, LookPicks.startingIntensity(look)))
        container.prefs.learnTaste(look.collection)
        closeLookSheet()
    }

    /** Leaves the six frames for the canvas and the whole catalogue. */
    fun closeLookSheet() {
        isChoosingLook = false
        tool = StudioTool.looks
        startRendering()
    }

    // ---------------------------------------------------------------- loading

    /** Opens the photo: on the six frames when [chooseLook], in the look picked beforehand, or as it was left. */
    fun load(chooseLook: Boolean, queuedLookID: String?) {
        val queued = queuedLookID?.let(catalog::look)
        isChoosingLook = chooseLook && queued == null
        scope.launch {
            val bitmap = withContext(Dispatchers.IO) { ImageLoader.decode(context, sourceUri, PREVIEW_SIZE) }
            if (bitmap == null) {
                loadFailed = true
                isLoading = false
                return@launch
            }
            base = bitmap
            if (queued != null) commit(document.applyLook(queued.id))
            if (isChoosingLook) dealLookSheet(bitmap).join() else startRendering()
            renderThumbnails(bitmap)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun startRendering() {
        if (renderJob?.isActive == true || base == null) return
        renderRequests.value = document
        renderJob = scope.launch {
            // Overlays are drawn live by the canvas, so only photo changes re-render.
            renderRequests.filterNotNull()
                .map { it.copy(overlays = emptyList(), modifiedAt = Instant.EPOCH) }
                .distinctUntilChanged()
                .collectLatest { doc ->
                    val source = base ?: return@collectLatest
                    val (graded, plain) = withContext(Dispatchers.Default) {
                        // Retouching needs the photo's faces: detected once per photo, then cached.
                        val faces = if (EditRendering.needsFaces(doc)) FaceCache.faces(sourceUri.toString(), source) else emptyList()
                        EditRendering.render(renderer, doc, source, faces = faces).asImageBitmap() to
                            EditRendering.crop(source, doc.crop).asImageBitmap()
                    }
                    preview = graded
                    original = plain
                    isLoading = false
                }
        }
    }

    private fun renderThumbnails(bitmap: Bitmap) {
        scope.launch(Dispatchers.Default) {
            val side = THUMB_SIZE
            val shortest = minOf(bitmap.width, bitmap.height)
            val square = Bitmap.createBitmap(bitmap, (bitmap.width - shortest) / 2, (bitmap.height - shortest) / 2, shortest, shortest)
            val small = Bitmap.createScaledBitmap(square, side, side, true)
            val px = IntArray(side * side).also { small.getPixels(it, 0, side, 0, 0, side, side) }
            for (look in catalog.looks) {
                val out = renderer.renderLook(LookApplication.of(look.id, LookPicks.startingIntensity(look)), px, side, side)
                val bmp = Bitmap.createBitmap(out, side, side, Bitmap.Config.ARGB_8888)
                withContext(Dispatchers.Main) { thumbnails[look.id] = bmp.asImageBitmap() }
            }
        }
    }

    // ---------------------------------------------------------------- editing

    private fun publish(doc: EditDocument) {
        document = doc
        historyVersion++
        renderRequests.value = doc
    }

    /** A single, undoable change. */
    fun commit(doc: EditDocument) {
        history.commit(doc)
        publish(history.current)
    }

    /** Starts a continuous edit (a slider drag or a gesture). */
    fun begin() {
        if (!history.isInTransaction) history.beginTransaction()
    }

    fun update(doc: EditDocument) {
        if (!history.isInTransaction) history.beginTransaction()
        history.update(doc)
        publish(doc)
    }

    /** Ends a continuous edit as one undo step. */
    fun end() {
        if (!history.isInTransaction) return
        history.commit(document)
        publish(history.current)
    }

    fun undo() { history.undo()?.let(::publish) }
    fun redo() { history.redo()?.let(::publish) }

    fun updateOverlay(overlay: Overlay, live: Boolean) {
        val doc = document.updateOverlay(overlay)
        if (live) update(doc) else commit(doc)
    }

    val selectedOverlay: Overlay? get() = document.overlays.firstOrNull { it.id == selectedOverlayID }

    /** Puts the photo in [look], at the strength in use when the person has set one. */
    fun selectLook(look: LookRecipe) =
        commit(document.applyLook(look.id, LookPicks.intensity(document.lookApplications.lastOrNull(), look, catalog)))

    /** Changes the look by [offset] within its collection (swipe on the photo). */
    fun cycleLook(offset: Int) {
        val active = document.activeLookIndex?.let { document.lookApplications.lastOrNull() } ?: return
        val next = catalog.neighbour(active.lookID, offset) ?: return
        selectLook(next)
    }

    // ---------------------------------------------------------------- favourites and presets

    var favouriteLookIDs by mutableStateOf(container.prefs.favouriteLookIDs)
        private set

    fun toggleFavourite(lookID: String) {
        val next = if (lookID in favouriteLookIDs) favouriteLookIDs - lookID else favouriteLookIDs + lookID
        favouriteLookIDs = next
        container.prefs.favouriteLookIDs = next
    }

    fun saveAsPreset(name: String): Preset {
        val preset = Preset.from(name, document)
        scope.launch { container.presets.add(preset) }
        return preset
    }

    // ---------------------------------------------------------------- export

    /** The visit to Export that is on screen, if any. */
    var export by mutableStateOf<ExportSession?>(null)
        private set

    fun openExport() {
        if (export == null) export = ExportSession(this, scope)
    }

    fun closeExport() {
        export = null
    }

    /** [document] as it would be saved, small: overlays included, with the mark for a free save. */
    suspend fun picture(document: EditDocument, marked: Boolean): Bitmap? {
        val source = base ?: return null
        return withContext(Dispatchers.Default) {
            val faces = if (EditRendering.needsFaces(document)) FaceCache.faces(sourceUri.toString(), source) else emptyList()
            val scale = PICTURE_SIZE.toFloat() / maxOf(source.width, source.height)
            val small = if (scale >= 1f) source else {
                Bitmap.createScaledBitmap(source, maxOf(1, (source.width * scale).toInt()), maxOf(1, (source.height * scale).toInt()), true)
            }
            val out = EditRendering.render(renderer, document, small, faces = faces)
            val picture = if (out.isMutable) out else out.copy(Bitmap.Config.ARGB_8888, true)
            painter.draw(
                Canvas(picture), document.overlays, picture.width.toFloat(), picture.height.toFloat(),
                if (marked) container.brand.watermarkText else null,
            )
            picture
        }
    }

    /** The edit as it was when last saved to the library, and when that was. */
    private var printed: Pair<EditDocument, Instant>? = null

    /** Records a finished save, so the Salon knows this edit is not waiting to be finished. */
    suspend fun didPrint(print: PhotoExporter.FinishedPrint, saved: EditDocument) {
        val record = PrintRecord(
            documentID = document.id, lookID = saved.lookApplications.lastOrNull()?.lookID,
            assetID = print.uri.toString(), width = print.width, height = print.height,
        )
        printed = document to record.createdAt
        container.prints.record(record, print.thumbnail)
    }

    /** Saves a draft if anything was changed or saved to the library; called when the Studio closes. */
    suspend fun close() {
        renderJob?.cancel()
        lookSheet?.stop()
        val finished = printed
        if ((document == baseline && finished == null) || loadFailed) return
        // Unchanged since the last save to the library: that is when it was last modified, not now.
        val modifiedAt = finished?.takeIf { it.first == document }?.second ?: Instant.now().wholeSeconds
        val doc = document.copy(modifiedAt = modifiedAt)
        if (!doc.isPristine) {
            val thumb = preview?.let { img ->
                withContext(Dispatchers.Default) {
                    EditRendering.fitting(img.asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false), DraftStore.THUMBNAIL_SIZE)
                }
            }
            container.drafts.save(doc, thumb)
        }
    }

    companion object {
        const val PREVIEW_SIZE = 1280
        const val THUMB_SIZE = 112
        private const val PICTURE_SIZE = 900
    }
}
