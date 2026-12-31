package com.aurum.app.ui.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.aurum.app.AppContainer
import com.aurum.app.imaging.EditRendering
import com.aurum.app.imaging.ImageLoader
import com.aurum.app.imaging.OverlayPainter
import com.aurum.app.imaging.PhotoExporter
import com.aurum.app.imaging.PhotoTouching
import com.aurum.app.ondevice.FaceCache
import com.aurum.app.ondevice.PixelImage
import com.aurum.app.video.MediaKeeper
import com.aurum.core.AutoFix
import com.aurum.core.AutoSuggestion
import com.aurum.core.AutoSuggestions
import com.aurum.core.BrushMask
import com.aurum.core.ColorCube
import com.aurum.core.ColourTool
import com.aurum.core.CropFrame
import com.aurum.core.CropSpec
import com.aurum.core.DraftWriteState
import com.aurum.core.EditDocument
import com.aurum.core.EditHistory
import com.aurum.core.EditOperation
import com.aurum.core.FaceGeometry
import com.aurum.core.LookApplication
import com.aurum.core.LookCovers
import com.aurum.core.LookPicks
import com.aurum.core.LookRecipe
import com.aurum.core.NormalizedPoint
import com.aurum.core.OperationKind
import com.aurum.core.Overlay
import com.aurum.core.OverlayContent
import com.aurum.core.PhotoTouch
import com.aurum.core.Preset
import com.aurum.core.PrintRecord
import com.aurum.core.RetouchSettings
import com.aurum.core.SceneAnalysis
import com.aurum.core.TextOverlay
import com.aurum.core.photoTouches
import com.aurum.core.studioImageOrNull
import com.aurum.core.withTouch
import com.aurum.core.render.PixelRenderer
import com.aurum.core.wholeSeconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

enum class StudioTool(val titleKey: String) {
    fixes("Fixes"), looks("Looks"), adjust("Adjust"), retouch("Retouch"), crop("Crop"), text("Text"), stickers("Stickers")
}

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
    /** False when a draft is opened again. */
    private val isNew: Boolean,
    private val owner: CoroutineScope,
    private val isOnlyCopy: Boolean = false,
) {
    /** Rendering ends with this visit. Accepted saves and exports belong to the app. */
    private val scope = CoroutineScope(owner.coroutineContext + SupervisorJob(owner.coroutineContext[Job]))
    private val history = EditHistory(initial)
    internal val appContext: Context = context.applicationContext
    val painter = OverlayPainter(context)
    private val renderer: PixelRenderer get() = container.renderer
    val catalog get() = container.catalog

    var document by mutableStateOf(initial)
        private set
    private var historyVersion by mutableIntStateOf(0)
    val canUndo: Boolean get() { historyVersion; return history.canUndo || pendingText != null }
    val canRedo: Boolean get() { historyVersion; return history.canRedo }

    private var openTool by mutableStateOf(StudioTool.looks)
    var tool: StudioTool
        get() = openTool
        set(value) {
            openTool = value
            if (value != StudioTool.text) dropPendingText()
        }
    /** False while the Looks are shown as covers, true while one collection is open. */
    var isCollectionOpen by mutableStateOf(false)
        private set

    fun openCollection(id: String) {
        collectionID = id
        isCollectionOpen = true
    }

    /** Back to the covers. */
    fun closeCollection() {
        isCollectionOpen = false
        if (collectionID == SAVED_LOOKS) {
            collectionID = document.lookApplications.lastOrNull()?.let { catalog.look(it.lookID)?.collection } ?: catalog.collections.firstOrNull()?.id ?: ""
        }
    }

    /** The collection in the Looks strip, or the one whose cover is at the front. */
    var collectionID by mutableStateOf(
        initial.lookApplications.lastOrNull()?.let { container.catalog.look(it.lookID)?.collection } ?: container.catalog.collections.firstOrNull()?.id ?: "",
    )
    /** Where the person is in Adjust. */
    val fine = FineColour()
    /** Adjust has one of its fine controls open. */
    val openColourTool: ColourTool? get() = fine.tool.takeIf { tool == StudioTool.adjust }
    /** True while the straighten control is moving; the crop stage lays a finer grid over the photo. */
    var isStraightening by mutableStateOf(false)
    private var chosenOverlayID by mutableStateOf<UUID?>(null)
    var selectedOverlayID: UUID?
        get() = chosenOverlayID
        set(value) {
            if (value != pendingText?.id) pendingText = null
            chosenOverlayID = value
        }

    /** Graded and cropped preview, about 1280 px on the long side; smaller while a control is being dragged. */
    var preview by mutableStateOf<ImageBitmap?>(null)
        private set
    /** Width over height of [preview], exact where a small draft's rounded pixels are not. */
    var previewRatio by mutableFloatStateOf(1f)
        private set
    /** The graded photo before the crop, for the crop tool to frame. */
    var graded by mutableStateOf<ImageBitmap?>(null)
        private set
    /** [preview] again with more pixels, rendered while the photo is zoomed in. */
    var detail by mutableStateOf<ImageBitmap?>(null)
        private set
    /** The cropped photo without looks, for press-and-hold compare. */
    var original by mutableStateOf<ImageBitmap?>(null)
        private set
    var isLoading by mutableStateOf(true)
        private set
    var loadFailed by mutableStateOf(false)
        private set

    /** Look id -> the photo in that look, small, for the Looks strip; as it was taken under [NO_LOOK]. */
    val thumbnails = mutableStateMapOf<String, ImageBitmap>()

    /** Look id -> the photo in that look, for the covers of the collections. */
    val covers = mutableStateMapOf<String, ImageBitmap>()
    /** The crop and touches [covers] were made with. */
    private var coversMadeFrom: Pair<CropSpec, List<PhotoTouch>>? = null
    private var coverJob: Job? = null

    /**
     * Puts the photo, as it is now cropped, on the covers. The ones at the
     * front come first. Does nothing while the photo is as it was.
     */
    fun developCovers() {
        val photo = touched?.second ?: base ?: return
        val from = document.crop to touched?.first.orEmpty()
        if (coversMadeFrom == from) return
        coversMadeFrom = from
        coverJob?.cancel()
        coverJob = scope.launch(Dispatchers.Default) {
            val picture = EditRendering.scaledCopy(EditRendering.crop(photo, from.first), COVER_WORK_SIZE)
            val tiny = EditRendering.scaledCopy(picture, 64)
            val lab = LookPicks.signature(IntArray(tiny.width * tiny.height).also { tiny.getPixels(it, 0, tiny.width, 0, 0, tiny.width, tiny.height) })
            val at = LookCovers.window(lab, tiny.width, tiny.height, LookCovers.ASPECT)
            val w = minOf(picture.width.toDouble(), picture.height * LookCovers.ASPECT).toInt().coerceAtLeast(1)
            val h = minOf(picture.height.toDouble(), picture.width / LookCovers.ASPECT).toInt().coerceAtLeast(1)
            val subject = Bitmap.createBitmap(
                picture, (at.x * picture.width).toInt().coerceIn(0, picture.width - w), (at.y * picture.height).toInt().coerceIn(0, picture.height - h), w, h,
            )
            val full = Bitmap.createScaledBitmap(subject, COVER_WIDTH, COVER_HEIGHT, true)
            // A cover that shows several looks shows each of them small.
            val part = Bitmap.createScaledBitmap(subject, COVER_WIDTH / 2, COVER_HEIGHT / 2, true)
            val fullPixels = IntArray(COVER_WIDTH * COVER_HEIGHT).also { full.getPixels(it, 0, full.width, 0, 0, full.width, full.height) }
            val partPixels = IntArray(part.width * part.height).also { part.getPixels(it, 0, part.width, 0, 0, part.width, part.height) }
            val developed = mutableSetOf<String>()
            suspend fun develop(look: LookRecipe, isPart: Boolean) {
                ensureActive()
                if (!developed.add(look.id)) return
                val size = if (isPart) part else full
                val out = renderer.renderLook(LookApplication.of(look.id, LookPicks.startingIntensity(look)), if (isPart) partPixels else fullPixels, size.width, size.height)
                val done = Bitmap.createBitmap(out, size.width, size.height, Bitmap.Config.ARGB_8888).asImageBitmap()
                withContext(Dispatchers.Main) { covers[look.id] = done }
            }
            val front = catalog.collections.indexOfFirst { it.id == collectionID }.coerceAtLeast(0)
            val nearest = catalog.collections.withIndex().sortedBy { (i, _) -> kotlin.math.abs(i - front) }.map { LookCovers.looks(it.value.id, catalog) }
            for (looks in nearest) for (look in looks) develop(look, isPart = looks.size > 1)
            for (look in LookCovers.sixLooks(catalog)) develop(look, isPart = true)
        }
    }

    /** The photo as it was opened, and with the touches made to it (see [PhotoTouching]). */
    private var base: Bitmap? = null
    private var touched: Pair<List<PhotoTouch>, Bitmap>? = null
    private val touching = PhotoTouching(context.applicationContext, sourceUri)
    /** The document as opened, before any changes to undo. */
    private val baseline: EditDocument = initial
    /** What to render. A live request comes from a finger still moving, so speed matters more than pixels. */
    private data class RenderRequest(val document: EditDocument, val isLive: Boolean)
    private val renderRequests = MutableStateFlow<RenderRequest?>(null)
    private val isZoomed = MutableStateFlow(false)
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
        val photo = touched?.second ?: base ?: return
        if (lookSheet == null || lookSheetCrop != document.crop) dealLookSheet(photo)
        isChoosingLook = true
    }

    /** The person's choice on the six frames. Undo takes it off again. */
    fun keepLook(look: LookRecipe) {
        lookSheet?.finishedPrint(look.id)?.let {
            if (document.operations.isEmpty()) {
                preview = it
                previewRatio = document.crop.outputSize(document.source.pixelSize).aspectRatio.toFloat()
            }
        }
        commit(document.applyLook(look.id, LookPicks.startingIntensity(look)))
        container.prefs.learnTaste(look.collection)
        collectionID = look.collection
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
            ensureActive()
            if (bitmap == null) {
                loadFailed = true
                isLoading = false
                return@launch
            }
            base = bitmap
            if (queued != null) commit(document.applyLook(queued.id))
            if (isChoosingLook) dealLookSheet(bitmap).join() else startRendering()
            developCovers()
            coverJob?.join()
            renderThumbnails(bitmap).join()
            analyse()
        }
    }

    /** The document as far as the photo's pixels are concerned: overlays are drawn live by the canvas. */
    private fun request(doc: EditDocument) =
        RenderRequest(doc.copy(overlays = emptyList(), modifiedAt = Instant.EPOCH), history.isInTransaction)

    private suspend fun grade(doc: EditDocument, photo: Bitmap): Bitmap = withContext(Dispatchers.Default) {
        // Retouching needs the photo's faces: detected once per photo, then cached.
        val faces = if (EditRendering.needsFaces(doc)) FaceCache.faces(sourceUri.toString(), base ?: photo) else emptyList()
        EditRendering.render(renderer, doc, photo, applyCrop = false, faces = faces)
    }

    private fun startRendering() {
        if (!scope.isActive || renderJob?.isActive == true || base == null) return
        renderRequests.value = request(document)
        renderJob = scope.launch {
            launch { renderDetail() }
            var full: Pair<List<EditOperation>, Bitmap>? = null
            var plain: Pair<CropSpec, ImageBitmap>? = null
            var small: Bitmap? = null
            // What [graded] was made from; null while it is only a draft.
            var shown: List<EditOperation>? = null
            // The photo under a touch that is being changed, small and without that touch.
            var beneath: Pair<List<PhotoTouch>, PixelImage>? = null
            // Each picture is finished and shown before the newest request is taken up, so the
            // photo follows a finger that never pauses instead of waiting for it to stop.
            renderRequests.filterNotNull().collect { (doc, isLive) ->
                val photo = base ?: return@collect
                val touches = doc.photoTouches
                if (touches != touched?.first.orEmpty()) {
                    if (isLive && touches.isNotEmpty()) {
                        val before = touched?.first.orEmpty()
                        val under = touches.zip(before).takeWhile { (now, then) -> now == then }.map { it.first }
                        val ground = beneath?.takeIf { it.first == under }?.second
                            ?: PixelImage.of(touching.picture(under, DRAFT_SIZE)).also { beneath = under to it }
                        val picture = grade(doc, touching.draft(ground, touches.drop(under.size)))
                        show(picture, withContext(Dispatchers.Default) { EditRendering.crop(picture, doc.crop) }, doc)
                        shown = null
                        return@collect
                    }
                    touched = touch(photo, touches) ?: return@collect
                    full = null
                    small = null
                    shown = null
                    beneath = null
                }
                val source = touched?.second ?: photo
                val cached = full?.takeIf { it.first == doc.operations }?.second
                // The crop tool frames the graded photo itself, so a moving frame needs no pictures.
                if (isLive && shown == doc.operations) return@collect
                val picture = when {
                    cached != null -> cached
                    isLive && !isZoomed.value -> {
                        val draft = small ?: withContext(Dispatchers.Default) { EditRendering.scaledCopy(source, DRAFT_SIZE) }.also { small = it }
                        grade(doc, draft)
                    }
                    else -> grade(doc, source).also { full = doc.operations to it }
                }
                val cropped = withContext(Dispatchers.Default) { EditRendering.crop(picture, doc.crop) }
                val plainPicture = plain?.takeIf { it.first == doc.crop }
                    ?: (doc.crop to withContext(Dispatchers.Default) { EditRendering.crop(photo, doc.crop).asImageBitmap() }).also { plain = it }
                shown = doc.operations.takeIf { full?.second === picture }
                original = plainPicture.second
                show(picture, cropped, doc)
                previewed = doc.takeIf { shown != null }
            }
        }
    }

    private fun show(picture: Bitmap, cropped: Bitmap, doc: EditDocument) {
        detail = null
        previewed = null
        graded = picture.asImageBitmap()
        preview = cropped.asImageBitmap()
        previewRatio = doc.crop.outputSize(doc.source.pixelSize).aspectRatio.toFloat()
        isLoading = false
        touchesShown = doc.photoTouches
    }

    // ---------------------------------------------------------------- the photo itself

    /** The touches in the picture on the canvas; behind the document's while they are being made. */
    var touchesShown by mutableStateOf(initial.photoTouches)
        private set
    /** True while a touch is being made. */
    var isTouching by mutableStateOf(false)
        private set
    /** True when the last touch could not be made and was taken off again. */
    var didTouchFail by mutableStateOf(false)
        private set
    /** What was found in the photo; null until it has been looked at. */
    var analysis by mutableStateOf<SceneAnalysis?>(null)
        private set
    var hasPerson by mutableStateOf(false)
        private set
    /** The photo in miniature with each suggestion made. */
    val fixPictures = mutableStateMapOf<AutoSuggestion.Kind, ImageBitmap>()
    private var analysisJob: Job? = null

    /** Retouch is out with its eraser in hand, so a finger on the photo brushes instead of moving it. */
    val isErasing: Boolean get() = tool == StudioTool.retouch && isEraserOut
    var isEraserOut by mutableStateOf(false)
    /** Whether there is a face to retouch; null until the photo has been looked at. */
    val hasFace: Boolean? get() = analysis?.faces?.isNotEmpty()
    /** The eraser's size, 0...1. */
    var eraserSize by mutableStateOf(0.35)

    private suspend fun touch(photo: Bitmap, touches: List<PhotoTouch>): Pair<List<PhotoTouch>, Bitmap>? {
        if (touches.isEmpty()) return touches to photo
        isTouching = true
        try {
            return touches to touching.picture(touches, PREVIEW_SIZE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Also when memory runs out: the photo stays as it was before this touch.
            didTouchFail = true
            commit(document.copy(touches = touched?.first?.ifEmpty { null }))
            return null
        } finally {
            isTouching = false
        }
    }

    /** Looks at the photo once, for the suggestions. */
    fun analyse() {
        if (analysisJob != null) return
        analysisJob = scope.launch {
            val found = studioImageOrNull { touching.analysis() } ?: SceneAnalysis()
            ensureActive()
            val person = studioImageOrNull { touching.hasPerson() } ?: false
            ensureActive()
            hasPerson = person
            analysis = found
            val kinds = AutoSuggestions.rank(found).map { it.kind } + listOfNotNull(
                AutoSuggestion.Kind.brightenFaces.takeIf { found.faces.isNotEmpty() },
                AutoSuggestion.Kind.blurBackground.takeIf { hasPerson },
            )
            for (kind in kinds.distinct()) {
                ensureActive()
                val picture = studioImageOrNull { touching.miniature(kind, document, renderer, FIX_SIZE) } ?: continue
                ensureActive()
                fixPictures[kind] = picture.asImageBitmap()
            }
        }
    }

    /** Something in particular was found, and nothing has been done about it yet. */
    val hasNotableFix: Boolean
        get() = analysis?.let { found ->
            AutoSuggestions.rank(found).any { it.score >= 0.55 && it.kind != AutoSuggestion.Kind.blurBackground && !AutoFix.isOn(it.kind, document, found) }
        } ?: false

    /** Makes a suggestion, or takes it off again. */
    fun turn(kind: AutoSuggestion.Kind, on: Boolean) {
        didTouchFail = false
        commit(AutoFix.turn(kind, on, document, analysis ?: return))
    }

    /** Puts a photo of the person's own behind whoever is in this one. */
    fun putBehind(photo: Uri) {
        scope.launch {
            // Kept readable, so the edit can be opened after the app was closed.
            val kept = withContext(Dispatchers.IO) { MediaKeeper.keep(appContext, photo, MediaKeeper.PHOTOS) }
            commit(document.withTouch(PhotoTouch(PhotoTouch.Kind.background, background = PhotoTouch.PHOTO, photo = kept.toString())))
        }
    }

    /** Fills what was brushed over from its surroundings. [points] are normalised to the cropped photo, [radius] to its width. */
    fun erase(points: List<NormalizedPoint>, radius: Double) {
        didTouchFail = false
        val crop = document.crop
        val size = document.source.pixelSize
        val stroke = BrushMask.Stroke.of(points.map { CropFrame.sourcePoint(it, crop, size) }, CropFrame.sourceLength(radius, crop, size))
        commit(document.withTouch(PhotoTouch(PhotoTouch.Kind.remove, mask = BrushMask(strokes = listOf(stroke)))))
    }

    /** The photo as the colour mix finds it: with the look and the plain adjustments, before the fine ones. */
    private var mixGround: MixGround? = null
    private class MixGround(val photo: Bitmap, val operations: List<EditOperation>, val crop: CropSpec, val picture: Bitmap)

    /** The colour at [point] of the cropped photo, as the colour mix finds it. */
    suspend fun colourAt(point: NormalizedPoint): Triple<Double, Double, Double>? {
        val photo = touched?.second ?: base ?: return null
        val plain = document.withAdjustments(ColourTool.entries.fold(document.adjustments) { a, tool -> tool.reset(a) })
        val ground = mixGround?.takeIf { it.photo === photo && it.operations == plain.operations && it.crop == plain.crop }?.picture ?: run {
            val small = withContext(Dispatchers.Default) { EditRendering.scaledCopy(photo, MIX_SIZE) }
            val picture = grade(plain, small)
            withContext(Dispatchers.Default) { EditRendering.crop(picture, plain.crop) }.also { mixGround = MixGround(photo, plain.operations, plain.crop, it) }
        }
        // An average of the few pixels under a fingertip, so that grain has no say.
        val cx = (point.x * (ground.width - 1)).toInt()
        val cy = (point.y * (ground.height - 1)).toInt()
        val sum = LongArray(3)
        var count = 0
        for (y in cy - 3..cy + 3) for (x in cx - 3..cx + 3) {
            if (x !in 0 until ground.width || y !in 0 until ground.height) continue
            val c = ground.getPixel(x, y)
            sum[0] += ((c shr 16) and 0xff).toLong()
            sum[1] += ((c shr 8) and 0xff).toLong()
            sum[2] += (c and 0xff).toLong()
            count++
        }
        if (count == 0) return null
        return Triple(sum[0] / 255.0 / count, sum[1] / 255.0 / count, sum[2] / 255.0 / count)
    }

    /** Chooses the colour under a finger on the photo for the colour mix. */
    fun pickColour(point: NormalizedPoint) {
        scope.launch {
            val (r, g, b) = colourAt(point) ?: return@launch
            fine.picked(point, ColorCube.band(r, g, b))
        }
    }

    /** Told by the canvas when the photo is close enough for the preview's pixels to show. */
    fun setZoomed(zoomed: Boolean) {
        isZoomed.value = zoomed
        if (!zoomed) detail = null
    }

    /** While zoomed in, and once the edit has rested a moment, renders the photo again with the pixels it really has. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun renderDetail() {
        var photo: Bitmap? = null
        combine(isZoomed, renderRequests.filterNotNull()) { zoomed, request -> request.takeIf { zoomed && !it.isLive } }
            .distinctUntilChanged()
            .collectLatest { request ->
                if (request == null) {
                    if (!isZoomed.value) photo = null
                    return@collectLatest
                }
                delay(DETAIL_REST_MILLIS)
                val sharp = try {
                    val limit = EditRendering.detailLongEdge(document.source.pixelSize)
                    if (limit <= PREVIEW_SIZE) return@collectLatest
                    val large = photo ?: withContext(Dispatchers.IO) { ImageLoader.decode(context, sourceUri, limit) }?.also { photo = it }
                        ?: return@collectLatest
                    val touches = request.document.photoTouches
                    val picture = grade(request.document, if (touches.isEmpty()) large else touching.touching(large, touches))
                    withContext(Dispatchers.Default) { EditRendering.crop(picture, request.document.crop).asImageBitmap() }
                } catch (e: OutOfMemoryError) {
                    // The preview stays up; only the extra sharpness is missing.
                    photo = null
                    return@collectLatest
                }
                detail = sharp
            }
    }

    private fun renderThumbnails(bitmap: Bitmap): Job =
        scope.launch(Dispatchers.Default) {
            val width = THUMB_WIDTH
            val height = THUMB_HEIGHT
            // The middle of the photo, in the shape of a film frame held upright.
            val fit = minOf(bitmap.width / width.toFloat(), bitmap.height / height.toFloat())
            val w = (width * fit).toInt().coerceIn(1, bitmap.width)
            val h = (height * fit).toInt().coerceIn(1, bitmap.height)
            val middle = Bitmap.createBitmap(bitmap, (bitmap.width - w) / 2, (bitmap.height - h) / 2, w, h)
            val small = Bitmap.createScaledBitmap(middle, width, height, true)
            withContext(Dispatchers.Main) { thumbnails[NO_LOOK] = small.asImageBitmap() }
            val px = IntArray(width * height).also { small.getPixels(it, 0, width, 0, 0, width, height) }
            // Those on screen first, also when another collection is opened meanwhile.
            val waiting = catalog.looks.toMutableList()
            while (waiting.isNotEmpty()) {
                ensureActive()
                val open = collectionID
                val look = waiting.removeAt(waiting.indexOfFirst { it.collection == open }.coerceAtLeast(0))
                val out = renderer.renderLook(LookApplication.of(look.id, LookPicks.startingIntensity(look)), px, width, height)
                val bmp = Bitmap.createBitmap(out, width, height, Bitmap.Config.ARGB_8888)
                withContext(Dispatchers.Main) { thumbnails[look.id] = bmp.asImageBitmap() }
            }
        }

    // ---------------------------------------------------------------- editing

    private fun publish(doc: EditDocument) {
        if (doc != document) changedAt = Instant.now().wholeSeconds
        document = doc
        historyVersion++
        if (history.isInTransaction) keepAtRest() else keep()
        renderRequests.value = request(doc)
    }

    /** A single, undoable change. */
    fun commit(doc: EditDocument) {
        history.commit(doc)
        publish(history.current)
    }

    /** True from the first movement of a finger until it is done. */
    val isInteracting: Boolean get() = history.isInTransaction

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

    fun undo() {
        if (pendingText != null) {
            // Takes back the empty text, and with it any words just erased.
            val wasErased = isPendingErased
            dropPendingText()
            if (history.isInTransaction) {
                history.cancelTransaction()
                publish(history.current)
                return
            }
            if (!wasErased) return
        }
        history.undo()?.let(::publish)
    }
    fun redo() {
        dropPendingText()
        history.redo()?.let(::publish)
    }

    fun updateOverlay(overlay: Overlay, live: Boolean) {
        val index = document.overlays.indexOfFirst { it.id == overlay.id }
        val doc = when {
            overlay.isBlank -> {
                if (index >= 0) {
                    pendingIndex = index
                    isPendingErased = true
                }
                pendingText = overlay
                document.removeOverlay(overlay.id)
            }
            index >= 0 -> document.updateOverlay(overlay)
            else -> {
                pendingText = null
                document.copy(overlays = document.overlays.toMutableList().apply { add(pendingIndex.coerceIn(0, size), overlay) })
            }
        }
        if (doc == document) return
        if (live) update(doc) else commit(doc)
    }

    val selectedOverlay: Overlay? get() = overlays.firstOrNull { it.id == selectedOverlayID }

    /**
     * The selected text while it has no words. It is shown on the photo as a
     * hint and can be placed and styled, but joins the document only with its
     * first letter, so an empty text is never undone, kept or exported.
     */
    var pendingText by mutableStateOf<Overlay?>(null)
        private set
    /** Where in the stack [pendingText] belongs, and whether its words were in the document before. */
    private var pendingIndex = 0
    private var isPendingErased = false

    /** What lies on the photo while it is edited: the document's overlays and [pendingText]. */
    val overlays: List<Overlay>
        get() {
            val pending = pendingText ?: return document.overlays
            return document.overlays.toMutableList().apply { add(pendingIndex.coerceIn(0, size), pending) }
        }

    fun addText() {
        end()
        val new = Overlay(content = OverlayContent.Text(TextOverlay(text = "")))
        pendingIndex = document.overlays.size
        isPendingErased = false
        pendingText = new
        selectedOverlayID = new.id
    }

    private fun dropPendingText() {
        if (pendingText != null) selectedOverlayID = null
    }

    /** Puts the photo in [look], at the strength in use when the person has set one. */
    fun selectLook(look: LookRecipe) =
        commit(document.applyLook(look.id, LookPicks.intensity(document.lookApplications.lastOrNull(), look, catalog)))

    /** The photo without a look; adjustments and everything else stay. */
    fun removeLook() =
        commit(document.copy(operations = document.operations.filterNot { it.kind is OperationKind.Look }))

    /** The looks in the strip for [collectionID]. */
    val collectionLooks: List<LookRecipe>
        get() = if (collectionID == SAVED_LOOKS) catalog.looks.filter { it.id in favouriteLookIDs } else catalog.looks(collectionID)

    /** Changes the look by [offset] within its collection (swipe on the photo). From no look, to the first or last in the strip. */
    fun cycleLook(offset: Int) {
        val active = document.lookApplications.lastOrNull()
        val next = when {
            active != null -> catalog.neighbour(active.lookID, offset)
            offset >= 0 -> collectionLooks.firstOrNull()
            else -> collectionLooks.lastOrNull()
        }
        selectLook(next ?: return)
    }

    // ---------------------------------------------------------------- favourites and presets

    var favouriteLookIDs by mutableStateOf(container.prefs.favouriteLookIDs.mapTo(mutableSetOf(), container.catalog::currentID).toSet())
        private set

    fun toggleFavourite(lookID: String) {
        val next = if (lookID in favouriteLookIDs) favouriteLookIDs - lookID else favouriteLookIDs + lookID
        favouriteLookIDs = next
        container.prefs.favouriteLookIDs = next
    }

    fun saveAsPreset(name: String, onSaved: (Boolean) -> Unit) {
        val preset = Preset.from(name, document)
        owner.launch { onSaved(container.presets.add(preset)) }
    }

    // ---------------------------------------------------------------- export

    /** The visit to Export that is on screen, if any. */
    var export by mutableStateOf<ExportSession?>(null)
        private set

    fun openExport() {
        if (isClosed || closing || export != null || opening?.isActive == true) return
        dropPendingText()
        val photo = base
        val key = sourceUri.toString()
        if (photo == null || !EditRendering.needsFaces(document)) {
            export = ExportSession(this, document, owner)
            return
        }
        // A retouch counts, and asks for membership, only where there is a face for it.
        fun open(faces: List<FaceGeometry>) {
            export = ExportSession(this, if (faces.isEmpty()) document.withRetouch(RetouchSettings()) else document, owner)
        }
        FaceCache.known(key)?.let { return open(it) }
        opening = scope.launch { open(withContext(Dispatchers.Default) { FaceCache.faces(key, photo) }) }
    }
    private var opening: Job? = null

    fun closeExport() {
        export = null
    }

    /** [document] as it would be saved, small: overlays included, with the mark for a free save. */
    suspend fun picture(document: EditDocument, marked: Boolean): Bitmap? {
        val photo = base ?: return null
        val touches = document.photoTouches
        val source = when (touches) {
            touched?.first.orEmpty() -> touched?.second ?: photo
            else -> touching.picture(touches, PREVIEW_SIZE)
        }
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
            assetID = print.uri.toString(), width = print.width, height = print.height, window = print.window,
        )
        printed = document to record.createdAt
        keep()
        withContext(NonCancellable) {
            writing?.join()
            container.prints.record(record, print.thumbnail)
        }
    }

    // ---------------------------------------------------------------- draft

    /** When the edit last changed. Undo brings back an older document, but is itself a change. */
    private var changedAt: Instant = initial.modifiedAt
    private val drafts = DraftWriteState(initial.takeUnless { isNew })
    private var writing: Job? = null
    var saveFailed by mutableStateOf(false)
        private set
    var confirmExit by mutableStateOf(false)
        private set
    private var closing = false
    private var restJob: Job? = null
    private var movedAt = 0L
    private var isClosed = false
    /** What [preview] shows in full, null while it is a draft. */
    private var previewed: EditDocument? = null

    /**
     * Only copies and printed photos stay even after undo. A picture is
     * optional and never determines whether the edit is safe to leave.
     */
    fun keep(withPicture: Boolean = false) {
        restJob?.cancel()
        restJob = null
        if (isClosed) return
        val document = document
        val finished = printed
        val modifiedAt = when {
            // Unchanged since the last save to the library: that is when it was last modified, not now.
            finished?.first == document -> finished.second
            document == baseline -> baseline.modifiedAt
            else -> changedAt
        }
        val draft = if (document.needsDraft(baseline, isNew, isOnlyCopy, hasPrint = finished != null)) {
            document.copy(modifiedAt = modifiedAt)
        } else null
        drafts.request(draft)?.let { revision ->
            saveFailed = false
            confirmExit = false
            val result = container.drafts.save(document.id, revision)
            writing = owner.launch {
                drafts.complete(revision, result.await())
                if (revision === drafts.requested) saveFailed = drafts.failed
            }
        }
        if (!withPicture || draft == null) return
        val picture = preview?.asAndroidBitmap() ?: return
        val isCurrent = previewed == request(document).document
        container.drafts.setPicture(draft, picture, isCurrent)
    }

    /** Also keeps a change still in progress, such as words being typed, once it pauses. One job waits however often it moves. */
    private fun keepAtRest() {
        movedAt = SystemClock.uptimeMillis()
        if (restJob?.isActive == true) return
        restJob = scope.launch {
            while (true) {
                val left = movedAt + DRAFT_REST_MILLIS - SystemClock.uptimeMillis()
                if (left <= 0) break
                delay(left)
            }
            keep()
        }
    }

    /** Flush a live gesture too. A newer edit can arrive while a write suspends. */
    fun requestClose(onSaved: () -> Unit, retry: Boolean = false) {
        if (isClosed || closing || export != null) return
        if (saveFailed && !retry && restJob == null) {
            confirmExit = true
            return
        }
        closing = true
        opening?.cancel()
        scope.launch {
            keep(withPicture = true)
            val saved = drafts.canLeaveAfter {
                writing?.join()
                if (restJob != null) keep(withPicture = true)
            }
            closing = false
            if (saved) onSaved() else confirmExit = true
        }
    }

    fun cancelExit() { confirmExit = false }

    /** Navigation has committed, either after saving or by explicit choice. */
    fun close() {
        if (isClosed) return
        isClosed = true
        confirmExit = false
        scope.cancel()
        container.drafts.relist()
    }

    companion object {
        const val PREVIEW_SIZE = 1280
        /** The long side while a control is moving: about a third of the preview's work. */
        const val DRAFT_SIZE = 720
        private const val DETAIL_REST_MILLIS = 250L
        private const val DRAFT_REST_MILLIS = 600L
        private const val COVER_WIDTH = 360
        private const val COVER_HEIGHT = 540
        private const val COVER_WORK_SIZE = 1080
        const val THUMB_WIDTH = 168
        const val THUMB_HEIGHT = 224
        const val NO_LOOK = ""
        /** Stands for the person's own favourites among the collections. */
        const val SAVED_LOOKS = "__saved"
        private const val PICTURE_SIZE = 900
        private const val FIX_SIZE = 240
        private const val MIX_SIZE = 480
    }
}
