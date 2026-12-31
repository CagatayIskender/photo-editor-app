package com.aurum.app.imaging

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.aurum.app.ondevice.FaceCache
import com.aurum.app.ondevice.PixelImage
import com.aurum.app.ondevice.SceneAnalyzer
import com.aurum.core.AutoSuggestion
import com.aurum.core.AutoFix
import com.aurum.core.EditDocument
import com.aurum.core.FaceGeometry
import com.aurum.core.PhotoTouch
import com.aurum.core.SceneAnalysis
import com.aurum.core.photoTouches
import com.aurum.core.render.OnDevicePixels
import com.aurum.core.render.PixelRenderer
import com.aurum.core.render.RenderPurpose
import com.aurum.core.render.TouchRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One photo and the touches made to it (see [PhotoTouch]). Finds the faces
 * and people once, and keeps the last few results, so taking the newest
 * touch off again or adding one more does not start from the beginning.
 */
class PhotoTouching(private val context: Context, private val uri: Uri, private val purpose: RenderPurpose = RenderPurpose.preview) {
    private val lock = Mutex()
    private var working: PixelImage? = null
    private var scene: SceneAnalyzer.Result? = null
    private var behind: Pair<String, OnDevicePixels.Background>? = null
    private val done = LinkedHashMap<List<PhotoTouch>, PixelImage>()

    /** What was found in the photo, for the suggestions. */
    suspend fun analysis(): SceneAnalysis = withContext(Dispatchers.Default) { lock.withLock { scene().analysis } }

    /** Whether a person was found, so there is a background to change. */
    suspend fun hasPerson(): Boolean = withContext(Dispatchers.Default) { lock.withLock { person() != null } }

    /** The photo with [touches], at most [maxPixelSize] on its longest side. */
    suspend fun picture(touches: List<PhotoTouch>, maxPixelSize: Int): Bitmap = withContext(Dispatchers.Default) {
        val image = lock.withLock { touched(touches) }
        val whole = image.toBitmap()
        EditRendering.scaledCopy(whole, maxPixelSize).also { if (it !== whole) whole.recycle() }
    }

    /** Lays [touches] over [photo], the same photo at another size, and returns the result as a new bitmap. */
    suspend fun touching(photo: Bitmap, touches: List<PhotoTouch>): Bitmap = withContext(Dispatchers.Default) {
        val out = PixelImage.of(photo)
        lock.withLock {
            touches.forEachIndexed { i, touch ->
                layer(touch, touched(touches.take(i)))?.let { TouchRenderer.lay(it, out.pixels, out.width, out.height) }
            }
        }
        out.toBitmap()
    }

    /** Quickly, on [draft], a small copy that has every touch before [touches]: for a control that is still moving. */
    suspend fun draft(draft: PixelImage, touches: List<PhotoTouch>): Bitmap = withContext(Dispatchers.Default) {
        val (faces, person) = lock.withLock { scene().analysis.faces to person() }
        val base = lock.withLock { working() }
        val small = person?.let { OnDevicePixels.resizeMatte(it, base.width, base.height, draft.width, draft.height) }
        touches.fold(draft) { image, touch -> draw(touch, image, faces, small) }.toBitmap()
    }

    /** The photo in miniature with each suggestion made, as large as its square is on screen. */
    suspend fun miniature(kind: AutoSuggestion.Kind, document: EditDocument, renderer: PixelRenderer, side: Int): Bitmap = withContext(Dispatchers.Default) {
        val analysis = analysis()
        val plain = EditDocument(source = document.source)
        val fixed = AutoFix.turn(kind, true, plain, analysis)
        // Sized so that the shorter side fills the square.
        val image = lock.withLock { working() }
        val longest = side * maxOf(image.width, image.height) / minOf(image.width, image.height)
        var small = EditRendering.scaledCopy(image.toBitmap(), longest)
        if (fixed.photoTouches.isNotEmpty()) small = draft(PixelImage.of(small), fixed.photoTouches)
        val out = EditRendering.render(renderer, fixed, small, faces = analysis.faces)
        val shortest = minOf(out.width, out.height)
        Bitmap.createBitmap(out, (out.width - shortest) / 2, (out.height - shortest) / 2, shortest, shortest)
    }

    // ---------------------------------------------------------------- under the lock

    private fun working(): PixelImage = working ?: run {
        val bitmap = ImageLoader.decode(context, uri, TouchRenderer.WORKING_SIZE, purpose) ?: error("unreadable photo")
        try { PixelImage.of(bitmap).also { working = it } } finally { bitmap.recycle() }
    }

    private fun scene(): SceneAnalyzer.Result = scene ?: working().let { image ->
        val bitmap = image.toBitmap()
        try {
            SceneAnalyzer.analyze(bitmap, image, FaceCache.faces(uri.toString(), bitmap)).also { scene = it }
        } finally {
            bitmap.recycle()
        }
    }

    /** The matte only counts when it shows somebody: a landscape's is all but empty. */
    private fun person(): FloatArray? = scene().personMatte?.takeIf { scene().analysis.personCoverage >= 0.02 }

    private fun touched(touches: List<PhotoTouch>): PixelImage {
        if (touches.isEmpty()) return working()
        done.remove(touches)?.let {
            done[touches] = it
            return it
        }
        val before = touched(touches.dropLast(1))
        val after = draw(touches.last(), before)
        done[touches] = after
        while (done.size > KEPT) done.remove(done.keys.first())
        return after
    }

    private fun layer(touch: PhotoTouch, image: PixelImage, faces: List<FaceGeometry>? = null, person: FloatArray? = null): TouchRenderer.Layer? {
        val matte = person ?: if (needsScene(touch)) person() else null
        val background = background(touch)
        purpose.checkBackground(touch, available = background != null, hasPerson = matte != null)
        return TouchRenderer.layer(
            touch, image.pixels, image.width, image.height,
            faces ?: if (needsScene(touch)) scene().analysis.faces else emptyList(),
            matte, background,
        )
    }

    private fun draw(touch: PhotoTouch, image: PixelImage, faces: List<FaceGeometry>? = null, person: FloatArray? = null): PixelImage {
        val layer = layer(touch, image, faces, person) ?: return image
        val out = image.pixels.copyOf()
        TouchRenderer.lay(layer, out, image.width, image.height)
        return PixelImage(out, image.width, image.height)
    }

    private fun needsScene(touch: PhotoTouch) = touch.kind != PhotoTouch.Kind.remove

    private fun background(touch: PhotoTouch): OnDevicePixels.Background? {
        if (touch.kind != PhotoTouch.Kind.background) return null
        val id = touch.photo
        if (!touch.requiresBackgroundPhoto) return Backdrop.entries.firstOrNull { it.name == touch.background }?.background
        if (id.isNullOrEmpty()) return null
        behind?.takeIf { it.first == id }?.let { return it.second }
        val bitmap = ImageLoader.decode(context, Uri.parse(id), TouchRenderer.WORKING_SIZE, purpose) ?: return null
        val image = try { PixelImage.of(bitmap) } finally { bitmap.recycle() }
        return OnDevicePixels.Background.Image(image.pixels, image.width, image.height).also { behind = id to it }
    }

    private companion object {
        /** Results kept, each up to 12 MB. */
        const val KEPT = 3
    }
}

/** What can go behind a person besides a photo of one's own. The names are saved in documents. */
enum class Backdrop(val titleKey: String, val swatch: List<String>) {
    ivory("Ivory", listOf("#F4EFE6", "#E6DDCF")),
    onyx("Onyx", listOf("#1A1A1C", "#0B0B0C")),
    champagne("Champagne", listOf("#E9D9BC", "#B89A6A")),
    blush("Blush", listOf("#F2DEDB", "#C9A6A4"));

    val background: OnDevicePixels.Background get() = OnDevicePixels.Background.Gradient(argb(swatch[0]), argb(swatch[1]))

    private fun argb(hex: String): Int = 0xFF000000.toInt() or hex.removePrefix("#").toInt(16)
}
