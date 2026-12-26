package com.aurum.app.ondevice

import android.graphics.Bitmap
import com.aurum.core.SceneAnalysis
import com.aurum.core.SceneLabel
import com.aurum.core.render.OnDevicePixels
import com.aurum.core.render.PixelRenderer

/** A photo as packed ARGB pixels, the form the on-device tools work on. */
class PixelImage(val pixels: IntArray, val width: Int, val height: Int) {
    fun toBitmap(): Bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)

    companion object {
        fun of(bitmap: Bitmap): PixelImage {
            val px = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(px, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return PixelImage(px, bitmap.width, bitmap.height)
        }
    }
}

/**
 * Looks at a photo once, on the device, to suggest one-tap fixes: faces and
 * their brightness, how much of the frame people fill, the horizon's tilt, a
 * colour cast and red eyes. Counterpart of the iOS `SceneAnalyzer`; the scene
 * labels come from pixel statistics (open sky, people) since Android has no
 * bundled scene classifier here.
 */
object SceneAnalyzer {
    class Result(val analysis: SceneAnalysis, val personMatte: FloatArray?)

    fun analyze(bitmap: Bitmap, image: PixelImage): Result {
        val px = image.pixels
        val w = image.width
        val h = image.height
        // A detector that cannot run costs its own suggestions, not the horizon's or the light's.
        val faces = runCatching { OnDeviceFaces.detect(bitmap) }.getOrDefault(emptyList())
        var faceLuminance: Double? = null
        var redEye = false
        if (faces.isNotEmpty()) {
            val values = faces.mapNotNull { OnDevicePixels.averageLuminance(px, w, h, it.bounds) }
            if (values.isNotEmpty()) faceLuminance = values.average()
            redEye = OnDevicePixels.hasRedEye(px, w, h, faces)
        }
        val matte = runCatching { PersonSegmentation.matte(bitmap) }.getOrNull()
        val coverage = matte?.let(OnDevicePixels::coverage) ?: 0.0
        val stats = PixelRenderer.stats(px, w, h)
        val labels = mutableListOf<SceneLabel>()
        val sky = OnDevicePixels.skyConfidence(px, w, h)
        if (sky >= 0.1) labels.add(SceneLabel("sky", sky))
        if (coverage >= 0.06 || faces.isNotEmpty()) labels.add(SceneLabel("people", if (faces.isNotEmpty()) 0.9 else 0.5))
        val analysis = SceneAnalysis(
            faces = faces,
            faceLuminance = faceLuminance,
            luminance = stats.luminance,
            warmth = stats.warmth,
            contrast = stats.contrast,
            personCoverage = coverage,
            horizonDegrees = OnDevicePixels.horizonDegrees(px, w, h),
            redEyeLikely = redEye,
            labels = labels.sortedByDescending { it.confidence },
        )
        return Result(analysis, matte)
    }
}
