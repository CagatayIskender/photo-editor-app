package com.aurum.core.render

import com.aurum.core.FaceGeometry
import com.aurum.core.ObjectRemover
import com.aurum.core.PhotoTouch

/**
 * Carries out [PhotoTouch]es. The thinking (what fills a hole, how soft the
 * background is) is always done on the same working copy of the photo, and
 * the result is laid over the photo at whatever size is wanted, so a saved
 * photo shows what the screen showed while untouched parts keep every pixel.
 */
object TouchRenderer {
    /** Longest side of the working copy. */
    const val WORKING_SIZE = 2048

    /** Something laid over the photo: [colour] where [opacity] is 1, the photo where it is 0. */
    class Layer(val colour: IntArray, val opacity: FloatArray, val width: Int, val height: Int)

    /**
     * The layer for [touch] on [px], or null when there is nothing for it to
     * do here, such as softening the background of a photo without a person.
     * [person] is 1 on people, the size of the photo.
     */
    fun layer(
        touch: PhotoTouch, px: IntArray, w: Int, h: Int,
        faces: List<FaceGeometry>, person: FloatArray?, behind: OnDevicePixels.Background? = null,
    ): Layer? = when (touch.kind) {
        PhotoTouch.Kind.redEye -> if (faces.isEmpty()) null else changed(px, OnDevicePixels.fixRedEye(px, w, h, faces), w, h)
        PhotoTouch.Kind.remove -> touch.mask?.takeUnless { it.isEmpty }?.let { mask ->
            // A little wider than the remover's own soft edge, which it has already blended.
            val opacity = Blur.gaussian(mask.coverage(w, h, grow = 5.0), w, h, 1.0)
            Layer(ObjectRemover.remove(mask, px, w, h), opacity, w, h)
        }
        PhotoTouch.Kind.light -> OnDevicePixels.keyLight(px, w, h, faces, direction(touch), touch.amount, person)
            .let { (lit, opacity) -> Layer(lit, opacity, w, h) }
        PhotoTouch.Kind.blur -> person?.let {
            val sigma = touch.amount.coerceIn(0.0, 1.0) * minOf(w, h) * 0.025
            Layer(OnDevicePixels.backgroundBlur(px, w, h, it, sigma), around(it), w, h)
        }
        PhotoTouch.Kind.background -> if (person == null || behind == null) null else
            Layer(OnDevicePixels.behind(px, w, h, behind, person), around(person), w, h)
    }

    /** Lays [layer] over [px] in place, scaled to cover it. */
    fun lay(layer: Layer, px: IntArray, w: Int, h: Int) {
        val same = w == layer.width && h == layer.height
        val sx = layer.width.toDouble() / w
        val sy = layer.height.toDouble() / h
        for (y in 0 until h) {
            val fy = (y + 0.5) * sy - 0.5
            for (x in 0 until w) {
                val i = y * w + x
                if (same) {
                    val o = layer.opacity[i]
                    if (o > 0.002f) px[i] = ObjectRemover.mix(px[i], layer.colour[i], minOf(o, 1f))
                    continue
                }
                val fx = (x + 0.5) * sx - 0.5
                val o = ObjectRemover.bilinearPlane(layer.opacity, layer.width, layer.height, fx, fy)
                if (o > 0.002f) px[i] = ObjectRemover.mix(px[i], ObjectRemover.bilinear(layer.colour, layer.width, layer.height, fx, fy), minOf(o, 1f))
            }
        }
    }

    private fun direction(touch: PhotoTouch) =
        OnDevicePixels.LightDirection.entries.firstOrNull { it.name == touch.direction } ?: OnDevicePixels.LightDirection.front

    private fun around(person: FloatArray) = FloatArray(person.size) { 1f - person[it].coerceIn(0f, 1f) }

    /** Only the pixels that differ, with a soft edge. */
    private fun changed(before: IntArray, after: IntArray, w: Int, h: Int): Layer {
        val opacity = FloatArray(w * h) { if (before[it] != after[it]) 1f else 0f }
        return Layer(after, Blur.gaussian(opacity, w, h, 0.8), w, h)
    }
}
