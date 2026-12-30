package com.aurum.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Bakes HSL shifts, tone curves and split toning into a 3D lookup table.
 * A line-for-line port of the iOS `ColorCube`.
 */
object ColorCube {
    /**
     * RGBA float data, red fastest then green then blue, or null when the
     * adjustments need no cube.
     */
    fun make(adjustments: AdjustmentSet, dimension: Int = 32): FloatArray? {
        val transform = transform(adjustments) ?: return null
        val data = FloatArray(dimension * dimension * dimension * 4)
        var k = 0
        val maxIndex = (dimension - 1).toDouble()
        for (bi in 0 until dimension) for (gi in 0 until dimension) for (ri in 0 until dimension) {
            val out = transform(ri / maxIndex, gi / maxIndex, bi / maxIndex)
            data[k++] = out[0].toFloat()
            data[k++] = out[1].toFloat()
            data[k++] = out[2].toFloat()
            data[k++] = 1f
        }
        return data
    }

    /** What the cube does to one colour, or null if it would leave every colour as it is. */
    fun transform(adjustments: AdjustmentSet): ((Double, Double, Double) -> DoubleArray)? {
        val hsl = adjustments.hsl
        val curves = adjustments.curves
        val split = adjustments.splitToning
        val hasSplit = split.shadowSaturation > 0 || split.highlightSaturation > 0
        if (hsl.shifts.isEmpty() && curves.isIdentity && !hasSplit) return null
        val master = ToneCurveSampler(curves.master)
        val red = ToneCurveSampler(curves.red)
        val green = ToneCurveSampler(curves.green)
        val blue = ToneCurveSampler(curves.blue)
        val shadowRGB = rgb(split.shadowHue, 1.0, 0.5)
        val highlightRGB = rgb(split.highlightHue, 1.0, 0.5)
        val pivot = 0.5 + split.balance * 0.25
        return { r0, g0, b0 ->
            var r = r0
            var g = g0
            var b = b0
            if (hsl.shifts.isNotEmpty()) {
                val o = applyHSL(r, g, b, hsl)
                r = o[0]; g = o[1]; b = o[2]
            }
            if (!curves.isIdentity) {
                r = red.value(master.value(r))
                g = green.value(master.value(g))
                b = blue.value(master.value(b))
            }
            if (hasSplit) {
                val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
                val sw = max(0.0, 1 - luma / max(pivot, 0.01)) * split.shadowSaturation * 0.5
                val hw = max(0.0, (luma - pivot) / max(1 - pivot, 0.01)) * split.highlightSaturation * 0.5
                r += (shadowRGB[0] - 0.5) * sw + (highlightRGB[0] - 0.5) * hw
                g += (shadowRGB[1] - 0.5) * sw + (highlightRGB[1] - 0.5) * hw
                b += (shadowRGB[2] - 0.5) * sw + (highlightRGB[2] - 0.5) * hw
            }
            doubleArrayOf(clamp01(r), clamp01(g), clamp01(b))
        }
    }

    /** Centre hue (degrees) of each band, in order round the wheel. */
    private val bandCentres = doubleArrayOf(0.0, 30.0, 60.0, 120.0, 180.0, 225.0, 270.0, 315.0)

    fun centre(band: HSLAdjustments.Band): Double = bandCentres[band.ordinal]

    /**
     * How much a hue belongs to a band: 1 at its centre, falling smoothly to 0
     * at the next centre on either side. The weights of a hue always add up to
     * 1, so changing one colour leaves its neighbours' own colour alone.
     */
    fun weight(hue: Double, band: HSLAdjustments.Band): Double {
        val n = bandCentres.size
        val i = band.ordinal
        // From the band's centre upwards, 0..<360.
        val up = turn(hue - bandCentres[i])
        val toNext = turn(bandCentres[(i + 1) % n] - bandCentres[i])
        if (up < toNext) return 1 - smooth(up / toNext)
        val toLast = turn(bandCentres[i] - bandCentres[(i + n - 1) % n])
        val down = 360 - up
        return if (down < toLast) 1 - smooth(down / toLast) else 0.0
    }

    private fun turn(degrees: Double): Double = degrees.rem(360.0).let { if (it < 0) it + 360 else it }
    private fun smooth(t: Double): Double = clamp01(t).let { it * it * (3 - 2 * it) }

    /** The colour of the mix that a colour in the photo belongs to; null when it is too grey to tell. */
    fun band(r: Double, g: Double, b: Double): HSLAdjustments.Band? {
        if (max(r, max(g, b)) - min(r, min(g, b)) < 0.05) return null
        val hue = hslFrom(r, g, b)[0]
        return HSLAdjustments.Band.entries.maxBy { weight(hue, it) }
    }

    /** A band's own colour after its shift, for showing it on a control. */
    fun sample(band: HSLAdjustments.Band, hsl: HSLAdjustments = HSLAdjustments()): DoubleArray {
        val c = rgb(centre(band), 0.52, 0.54)
        return applyHSL(c[0], c[1], c[2], hsl)
    }

    /** A pure hue at the strength the tint controls show it. */
    fun swatch(hue: Double, saturation: Double = 0.5, lightness: Double = 0.54): DoubleArray = rgb(hue, saturation, lightness)

    fun applyHSL(r: Double, g: Double, b: Double, hsl: HSLAdjustments): DoubleArray {
        val hslv = hslFrom(r, g, b)
        var h = hslv[0]
        var s = hslv[1]
        var l = hslv[2]
        if (s <= 0.0001) return doubleArrayOf(r, g, b)
        var dh = 0.0
        var ds = 0.0
        var dl = 0.0
        for (band in HSLAdjustments.Band.entries) {
            val shift = hsl.shifts[band.name] ?: continue
            val w = weight(h, band)
            dh += shift.hue * w * 30
            ds += shift.saturation * w
            dl += shift.luminance * w * 0.6
        }
        h = turn(h + dh)
        s = clamp01(s * (1 + ds))
        // Greys and near-whites barely move, or a pale sky would break into patches.
        dl *= smooth((max(r, max(g, b)) - min(r, min(g, b))) / 0.25)
        // Towards white or black by a share of the way there, so nothing is cut off.
        l += dl * (if (dl > 0) 1 - l else l)
        return rgb(h, s, l)
    }

    fun hslFrom(r: Double, g: Double, b: Double): DoubleArray {
        val maxV = max(r, max(g, b))
        val minV = min(r, min(g, b))
        val l = (maxV + minV) / 2
        val d = maxV - minV
        if (d <= 0) return doubleArrayOf(0.0, 0.0, l)
        val s = if (l > 0.5) d / (2 - maxV - minV) else d / (maxV + minV)
        var h = when (maxV) {
            r -> (g - b) / d + (if (g < b) 6 else 0)
            g -> (b - r) / d + 2
            else -> (r - g) / d + 4
        }
        h *= 60
        return doubleArrayOf(h, s, l)
    }

    fun rgb(hue: Double, s: Double, l: Double): DoubleArray {
        if (s <= 0) return doubleArrayOf(l, l, l)
        val q = if (l < 0.5) l * (1 + s) else l + s - l * s
        val p = 2 * l - q
        val h = hue / 360
        fun channel(t0: Double): Double {
            var t = t0
            if (t < 0) t += 1
            if (t > 1) t -= 1
            if (t < 1.0 / 6) return p + (q - p) * 6 * t
            if (t < 0.5) return q
            if (t < 2.0 / 3) return p + (q - p) * (2.0 / 3 - t) * 6
            return p
        }
        return doubleArrayOf(channel(h + 1.0 / 3), channel(h), channel(h - 1.0 / 3))
    }

    fun clamp01(v: Double) = min(max(v, 0.0), 1.0)
}

/**
 * A tone curve drawn smoothly through its points, with implicit (0,0) and
 * (1,1) ends. Between two points it never goes above or below both (Steffen's
 * monotone cubic), so a curve can't overshoot what was drawn.
 */
class ToneCurveSampler(points: List<CurvePoint>) {
    val points: List<CurvePoint>
    private val slopes: DoubleArray
    private val isIdentity: Boolean

    init {
        val pts = points.map { CurvePoint(ColorCube.clamp01(it.x), ColorCube.clamp01(it.y)) }.toMutableList()
        if (pts.none { it.x == 0.0 }) pts.add(CurvePoint(0.0, 0.0))
        if (pts.none { it.x == 1.0 }) pts.add(CurvePoint(1.0, 1.0))
        val p = pts.sortedBy { it.x }.distinctBy { it.x }
        this.points = p
        isIdentity = p.all { it.x == it.y }
        val n = p.size
        val width = DoubleArray(n - 1) { p[it + 1].x - p[it].x }
        val rise = DoubleArray(n - 1) { (p[it + 1].y - p[it].y) / width[it] }
        slopes = DoubleArray(n) { i ->
            if (n == 2) return@DoubleArray rise[0]
            when (i) {
                0 -> end(rise[0], rise[1], width[0], width[1])
                n - 1 -> end(rise[n - 2], rise[n - 3], width[n - 2], width[n - 3])
                else -> {
                    val a = rise[i - 1]
                    val b = rise[i]
                    if (a * b <= 0) return@DoubleArray 0.0
                    val mean = (a * width[i] + b * width[i - 1]) / (width[i - 1] + width[i])
                    val size = min(min(abs(a), abs(b)) * 2, abs(mean))
                    if (a < 0) -size else size
                }
            }
        }
    }

    private fun end(near: Double, far: Double, nearWidth: Double, farWidth: Double): Double {
        val t = nearWidth / (nearWidth + farWidth)
        val slope = near * (1 + t) - far * t
        return if (slope * near <= 0) 0.0 else if (abs(slope) > 2 * abs(near)) 2 * near else slope
    }

    fun value(x: Double): Double {
        if (isIdentity) return x
        if (x <= 0) return points.first().y
        if (x >= 1) return points.last().y
        var i = 0
        while (points[i + 1].x < x) i++
        val a = points[i]
        val b = points[i + 1]
        val h = b.x - a.x
        val t = (x - a.x) / h
        val u = 1 - t
        val y = a.y * (1 + 2 * t) * u * u + slopes[i] * h * t * u * u + b.y * t * t * (3 - 2 * t) - slopes[i + 1] * h * t * t * u
        return ColorCube.clamp01(y)
    }
}
