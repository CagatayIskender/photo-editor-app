package com.aurum.app.imaging

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import com.aurum.core.CropSpec
import com.aurum.app.ondevice.OnDeviceFaces
import com.aurum.core.EditDocument
import com.aurum.core.FaceGeometry
import com.aurum.core.OperationKind
import com.aurum.core.PixelSize
import com.aurum.core.render.CropGeometry
import com.aurum.core.render.PixelRenderer

/**
 * The photo pipeline shared by the Studio preview and the export, in the iOS
 * order: retouch, looks and adjustments on the whole photo, then straighten, crop,
 * flips and quarter turns. Overlays are drawn afterwards by [OverlayPainter].
 */
object EditRendering {

    /**
     * Retouch, looks and adjustments into a new bitmap, then the crop.
     * [faces] are the photo's faces for the retouch operation; when null and
     * the document retouches, they are detected on [source] (blocking, so
     * call this off the main thread).
     */
    fun render(renderer: PixelRenderer, document: EditDocument, source: Bitmap, applyCrop: Boolean = true, faces: List<FaceGeometry>? = null): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val found = faces ?: if (needsFaces(document)) OnDeviceFaces.detect(source) else emptyList()
        renderer.renderInPlace(document, pixels, w, h, faces = found)
        val graded = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        graded.setPixels(pixels, 0, w, 0, 0, w, h)
        if (!applyCrop || document.crop.isIdentity) return graded
        val cropped = crop(graded, document.crop)
        if (cropped !== graded) graded.recycle()
        return cropped
    }

    /** True when the document has an enabled, non-neutral retouch, which needs the photo's faces. */
    fun needsFaces(document: EditDocument): Boolean = document.operations.any { op ->
        val k = op.kind
        op.isEnabled && k is OperationKind.Retouch && !k.retouch.isNeutral
    }

    /** Matches iOS `applyCrop`. Core Image's y axis points up, so its counter-clockwise straighten is negated here. */
    fun crop(input: Bitmap, crop: CropSpec): Bitmap {
        if (crop.isIdentity) return input
        var image = input
        if (crop.straightenDegrees != 0.0) {
            val radians = Math.toRadians(crop.straightenDegrees)
            val scale = CropGeometry.straightenScale(image.width.toDouble(), image.height.toDouble(), radians).toFloat()
            val out = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
            val cx = image.width / 2f
            val cy = image.height / 2f
            val m = Matrix().apply {
                postTranslate(-cx, -cy)
                postScale(scale, scale)
                postRotate(-crop.straightenDegrees.toFloat())
                postTranslate(cx, cy)
            }
            Canvas(out).drawBitmap(image, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            image = out
        }
        val r = CropGeometry.pixelRect(crop, image.width, image.height)
        val m = Matrix()
        if (crop.flipHorizontal) m.postScale(-1f, 1f)
        if (crop.flipVertical) m.postScale(1f, -1f)
        if (crop.quarterTurns != 0) m.postRotate(90f * crop.quarterTurns)
        val out = Bitmap.createBitmap(image, r.left, r.top, maxOf(1, r.width), maxOf(1, r.height), m, true)
        if (image !== input && image !== out) image.recycle()
        return out
    }

    /** A copy with its longest side at most [maxPixelSize]; [bitmap] itself is left alone. */
    fun scaledCopy(bitmap: Bitmap, maxPixelSize: Int): Bitmap {
        val size = PixelSize(bitmap.width, bitmap.height).fitting(maxPixelSize)
        return Bitmap.createScaledBitmap(bitmap, size.width, size.height, true)
    }

    /**
     * How large to render the photo for looking at it closely: all of it up to
     * [DETAIL_SIZE], or as much as fits beside the open preview, at about 24
     * bytes per pixel as in [PhotoExporter].
     */
    fun detailLongEdge(photo: PixelSize): Int {
        val longest = maxOf(photo.width, photo.height)
        val maxPixels = Runtime.getRuntime().maxMemory() * 0.4 / 24
        val shape = longest.toDouble() / minOf(photo.width, photo.height).coerceAtLeast(1)
        return minOf(longest, DETAIL_SIZE, kotlin.math.sqrt(maxPixels * shape).toInt())
    }

    private const val DETAIL_SIZE = 3200

    /** Scales so the longest side is at most [maxPixelSize]. */
    fun fitting(bitmap: Bitmap, maxPixelSize: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxPixelSize) return bitmap
        val scale = maxPixelSize.toDouble() / longest
        val w = maxOf(1, Math.round(bitmap.width * scale).toInt())
        val h = maxOf(1, Math.round(bitmap.height * scale).toInt())
        val out = Bitmap.createScaledBitmap(bitmap, w, h, true)
        if (out !== bitmap) bitmap.recycle()
        return out
    }
}
