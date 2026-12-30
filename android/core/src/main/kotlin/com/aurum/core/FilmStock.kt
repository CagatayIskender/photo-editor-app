package com.aurum.core

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How a photographic film responds to light. A look that carries a stock is
 * rendered by the film pipeline instead of the generic colour steps:
 *
 * light (lens softness, vignette, light leak, halation) → grain → the film's
 * colour response ([FilmResponse]) → dust.
 *
 * Halation, leaks and grain are added to the *exposure*, before the response
 * curve, so the curve compresses them in highlights and deep shadows the way
 * a real negative and print do. Mirrors `FilmStock` in AurumCore (Swift).
 */
@Serializable
data class FilmStock(
    /** Slope of the red, green and blue layers in log exposure, 1.05...2.2. Unequal slopes make colour crossover. */
    val contrast: List<Double> = listOf(1.25, 1.25, 1.25),
    /** Where each layer places mid-grey, as a multiple of 18% grey. */
    val mid: List<Double> = listOf(1.0, 1.0, 1.0),
    /** Linear value each layer gives a white subject: the paper white. */
    val white: List<Double> = listOf(0.94, 0.94, 0.94),
    /** Linear value of each layer's deepest black: the base fog. */
    val black: List<Double> = listOf(0.004, 0.004, 0.004),
    /**
     * Row-major 3x3 matrix in log exposure: how much each layer's exposure
     * affects its neighbours. Rows sum to 1, so greys stay grey. Negative
     * off-diagonals purify colour (developer couplers); positive ones mute it.
     */
    val couplers: List<Double> = listOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0),
    /** Stops by which a fully saturated colour darkens: dye density. */
    val density: Double = 0.0,
    /** Spectral weights of a black-and-white emulsion; null for colour film. */
    val mono: List<Double>? = null,
    /** 0...1, the red-orange glow light makes when it bounces off the film base. */
    val halation: Double = 0.0,
    /** 0.5...2, relative halo size; smaller film formats have larger halos. */
    val halationSize: Double = 1.0,
    /** 0...1, lens and emulsion softness. */
    val softness: Double = 0.0,
    /** 0...1, how much the grain differs between the colour layers. */
    val grainChroma: Double = 0.35,
    /** 0...1, dust, hairs and scratches. */
    val dust: Double = 0.0,
    /** Which light-leak shape to use, an index into [FilmLight.leaks]. */
    val leakStyle: Int = 0,
    /**
     * 0...1, how much the colours of skin are held back from the look: in the
     * shade they get more light, and they keep their own hue. A look that goes
     * dark or cold needs it, or it swallows darker skin. See [SkinTone].
     */
    val skin: Double = 0.0,
)

/** Which colours are skin, from the palest to the deepest, and what [FilmStock.skin] does for them. */
object SkinTone {
    /** Extra light at full strength, in stops, for skin in the shade. */
    const val STOPS = 1.5
    /** Share of the look's colour mixing that skin escapes at full strength. */
    const val OWN = 0.2

    /**
     * How much a linear colour looks like skin, 0...1. Skin of every depth lies
     * between red and yellow; how pure it is varies across one face, so the
     * limits are wide and soft, or a cheek would break into patches.
     */
    fun likeness(r: Double, g: Double, b: Double): Double {
        if (r <= b) return 0.0
        val hue = (g - b) / (r - b)
        return Optics.smooth((r - b) / r / 0.75) * Optics.smooth((hue + 0.35) / 0.4) * (1 - Optics.smooth((hue - 0.40) / 0.55))
    }

    /** Share of [STOPS] a colour of linear luminance [y] gets: all of it in the shade, none when well lit. */
    fun shade(y: Double): Double = 1 - Optics.smooth((ln(max(y, 1e-4) / 0.02) / ln(2.0)) / 5)
}

/** The colour half of the film pipeline: one pure function of a colour. */
class FilmResponse(p: LookParameters, film: FilmStock) {
    private class Curve(slope: Double, mid: Double, val white: Double, val black: Double) {
        val n = max(1.05, slope)
        // y = a·Eⁿ / (Eⁿ + c), solved so 18% grey lands on `mid` and a white
        // subject on `white`. It has a film curve's toe and shoulder.
        private val c: Double
        private val a: Double

        init {
            val m = GREY.pow(n)
            val g = GREY * mid
            c = m * (white - g) / max(g - white * m, 1e-4)
            a = white * (1 + c)
        }

        fun value(log2E: Double): Double {
            val e = exp(log2E * LN2 * n)
            var y = a * e / (e + c)
            // Anything brighter than paper white rolls off instead of clipping.
            if (y > KNEE) y = KNEE + (1 - KNEE) * (1 - exp(-(y - KNEE) / (1 - KNEE)))
            return y * (1 - black) + black
        }
    }

    private val curves = Array(3) { Curve(film.contrast[it], film.mid[it], film.white[it], film.black[it]) }
    private val m = film.couplers.toDoubleArray()
    private val density = film.density
    private val mono = film.mono
    private val skin = film.skin
    private val fade = p.fade * 0.18
    private val fadeTop = 1 - p.fade * 0.04
    // The colour of the light: exposure, warmth and tint act before the film.
    private val gain = 2.0.pow(p.exposure * 1.5).let { ev ->
        doubleArrayOf(
            ev * (1 + 0.30 * p.warmth) * (1 + 0.08 * p.tint),
            ev * (1 - 0.16 * p.tint),
            ev * (1 - 0.34 * p.warmth) * (1 + 0.08 * p.tint),
        )
    }

    /** Maps an sRGB colour (components 0...1) to the finished sRGB colour. */
    fun transform(r: Double, g: Double, b: Double): DoubleArray {
        val lr = toLinear(r)
        val lg = toLinear(g)
        val lb = toLinear(b)
        val e = doubleArrayOf(lr * gain[0], lg * gain[1], lb * gain[2])
        val held = if (skin > 0) skin * SkinTone.likeness(lr, lg, lb) else 0.0
        if (mono != null) {
            val v = e[0] * mono[0] + e[1] * mono[1] + e[2] * mono[2]
            e[0] = v; e[1] = v; e[2] = v
        } else if (density > 0) {
            val mx = max(e[0], max(e[1], e[2]))
            if (mx > 0) {
                val saturation = (mx - min(e[0], min(e[1], e[2]))) / mx
                val k = 2.0.pow(-density * saturation * saturation)
                for (i in 0..2) e[i] *= k
            }
        }
        if (held > 0) {
            val k = 2.0.pow(held * SkinTone.STOPS * SkinTone.shade(0.2126 * lr + 0.7152 * lg + 0.0722 * lb))
            for (i in 0..2) e[i] *= k
        }
        // A little lens flare keeps the logarithm finite in pure colours.
        val l0 = ln(e[0] + FLARE) / LN2
        val l1 = ln(e[1] + FLARE) / LN2
        val l2 = ln(e[2] + FLARE) / LN2
        return DoubleArray(3) { i ->
            var x = m[i * 3] * l0 + m[i * 3 + 1] * l1 + m[i * 3 + 2] * l2
            if (held > 0) x += ((if (i == 0) l0 else if (i == 1) l1 else l2) - x) * held * SkinTone.OWN
            val y = toSrgb(curves[i].value(x).coerceIn(0.0, 1.0))
            fade + y * (fadeTop - fade)
        }
    }

    companion object {
        private const val GREY = 0.18
        private const val FLARE = 0.002
        private const val KNEE = 0.8
        private val LN2 = ln(2.0)

        fun toLinear(v: Double) = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        fun toSrgb(v: Double) = if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - 0.055
    }
}

/** SplitMix64: the same random sequence in Swift and Kotlin for a seed. */
class FilmRandom(seed: Long) {
    private var state = seed

    fun nextLong(): Long {
        state += -0x61c8864680b583ebL
        var z = state
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    /** Uniform in 0..<1. */
    fun next(): Double = (nextLong() ushr 11).toDouble() / (1L shl 53).toDouble()
}

/** Light that reaches the film without coming from the scene, or fails to. */
object FilmLight {
    /** Linear red, green and blue of the halo close to a light and further out. */
    val haloNear = doubleArrayOf(1.0, 0.30, 0.05)
    val haloFar = doubleArrayOf(1.0, 0.10, 0.02)
    /** Gaussian radii of the two halos, in pixels of a 1080 px image. */
    const val HALO_NEAR_SIGMA = 5.0
    const val HALO_FAR_SIGMA = 20.0
    /** Linear luminance where halation starts. */
    const val HALO_THRESHOLD = 0.55
    /** Strengths at halation 1. */
    const val HALO_NEAR_GAIN = 0.85
    const val HALO_FAR_GAIN = 0.55
    /** Gaussian radius at softness 1, in pixels of a 1080 px image. */
    const val SOFT_SIGMA = 1.6

    /** edge: 0 right, 1 left, 2 top, 3 bottom. */
    class Leak(val edge: Int, val centre: Double, val spread: Double, val reach: Double, val phase: Double)

    val leaks = listOf(
        Leak(0, 0.30, 0.34, 0.20, 0.4),
        Leak(1, 0.72, 0.36, 0.17, 2.1),
        Leak(2, 0.80, 0.30, 0.18, 4.0),
        Leak(3, 0.22, 0.60, 0.15, 5.2),
    )

    /** Leak exposure at a point, normalised with a top-left origin: linear RGB to screen over the scene. */
    fun leak(style: Int, amount: Double, u: Double, v: Double): DoubleArray {
        val s = leaks[Math.floorMod(style, leaks.size)]
        val d = when (s.edge) { 0 -> 1 - u; 1 -> u; 2 -> v; else -> 1 - v }
        val t = if (s.edge < 2) v else u
        val wobble = 0.045 * sin(6.2 * t + s.phase) + 0.02 * sin(14 * t + 2 * s.phase)
        val fall = exp(-(max(d + wobble, 0.0) / s.reach).pow(1.4))
        val along = (t - s.centre) / s.spread
        val a = fall * (0.25 + 0.75 * exp(-along * along)) * amount.coerceIn(0.0, 1.0)
        // Red saturates first, then orange, then a yellow-white core.
        return doubleArrayOf(min(1.0, a * 1.1), a * a * 0.62, a * a * a * a * 0.30)
    }

    /** Lens fall-off (a gentle cos⁴ shape): the share of light kept at squared distance [r2], 1 in the corners. */
    fun falloff(amount: Double, r2: Double): Double {
        val k = 1 + 1.1 * amount * r2
        return 1 / (k * k)
    }
}

/**
 * Grain as a tileable texture of clumped crystals, one plane per colour
 * layer, zero mean and unit variance. Built once.
 */
object FilmGrain {
    const val SIZE = 512

    /** Interleaved RGB. */
    val tile: FloatArray by lazy { build() }

    /**
     * Standard deviation of the soft-light layer blended before the film
     * curve. Soft light fades towards black and white, so grain lives in the
     * midtones, as it does on a print.
     */
    fun amplitude(amount: Double, cell: Double): Double =
        // Below one pixel per crystal, averaging hides grain; thumbnails stay clean.
        amount.coerceIn(0.0, 1.0) * 0.12 * min(1.0, cell)

    /** Pixels per grain cell for an image whose longest side is `scale` × 1080. */
    fun cell(scale: Double, size: Double): Double = 0.85 * scale * size.coerceIn(0.5, 2.0)

    /** The two weights (shared, per layer) for a chroma amount, keeping the variance at 1. */
    fun weights(chroma: Double): Pair<Double, Double> {
        val c = chroma.coerceIn(0.0, 1.0)
        val norm = 1 / sqrt((1 - c) * (1 - c) + c * c)
        return (1 - c) * norm to c * norm
    }

    private fun build(): FloatArray {
        val n = SIZE
        val out = FloatArray(n * n * 3)
        for (ch in 0 until 3) {
            val rnd = FilmRandom(0x4155L + ch * 7919L)
            val white = FloatArray(n * n) { (rnd.next() - 0.5).toFloat() }
            val fine = wrapBlur(white, n, 0.6)
            val clump = wrapBlur(white, n, 1.5)
            var sum = 0.0
            var sq = 0.0
            for (i in fine.indices) {
                fine[i] += 0.8f * clump[i]
                sum += fine[i]
                sq += fine[i] * fine[i]
            }
            val mean = sum / fine.size
            val sd = sqrt(sq / fine.size - mean * mean)
            for (i in fine.indices) out[i * 3 + ch] = ((fine[i] - mean) / sd).toFloat().coerceIn(-3f, 3f)
        }
        return out
    }

    private fun wrapBlur(src: FloatArray, n: Int, sigma: Double): FloatArray {
        val r = ceil(sigma * 2.5).toInt()
        val k = FloatArray(2 * r + 1) { exp(-((it - r) * (it - r)) / (2 * sigma * sigma)).toFloat() }
        val total = k.sum()
        for (i in k.indices) k[i] /= total
        val tmp = FloatArray(n * n)
        val out = FloatArray(n * n)
        val mask = n - 1
        for (y in 0 until n) for (x in 0 until n) {
            var acc = 0f
            for (i in -r..r) acc += src[y * n + ((x + i) and mask)] * k[i + r]
            tmp[y * n + x] = acc
        }
        for (y in 0 until n) for (x in 0 until n) {
            var acc = 0f
            for (i in -r..r) acc += tmp[((y + i) and mask) * n + x] * k[i + r]
            out[y * n + x] = acc
        }
        return out
    }
}

/** Dust, hairs and scratches: marks on the negative, so they print light. */
object FilmDust {
    /** Opacity of a mark at its core. */
    const val OPACITY = 0.8

    /** A coverage plane (0...255, top row first) whose longest side is at most 1080. */
    class Plane(val width: Int, val height: Int, val data: ByteArray)

    fun plane(imageWidth: Int, imageHeight: Int, amount: Double, seed: Long): Plane {
        val longest = max(imageWidth, imageHeight)
        val k = min(1.0, 1080.0 / longest)
        val w = max(1, floor(imageWidth * k).toInt())
        val h = max(1, floor(imageHeight * k).toInt())
        val data = ByteArray(w * h)
        val s = max(w, h) / 1080.0
        val a = amount.coerceIn(0.0, 1.0)
        val rnd = FilmRandom(seed xor 0x44757374L)

        fun dot(cx: Double, cy: Double, radius: Double, strength: Double) {
            // Marks thinner than a pixel fade instead of growing.
            val r = max(radius, 0.5)
            val v = strength * min(1.0, radius / 0.5)
            for (y in max(0, floor(cy - r - 1).toInt())..min(h - 1, ceil(cy + r + 1).toInt())) {
                for (x in max(0, floor(cx - r - 1).toInt())..min(w - 1, ceil(cx + r + 1).toInt())) {
                    val dx = x + 0.5 - cx
                    val dy = y + 0.5 - cy
                    val cover = (r + 0.5 - sqrt(dx * dx + dy * dy)).coerceIn(0.0, 1.0) * v
                    val q = (cover * 255 + 0.5).toInt()
                    val i = y * w + x
                    if (q > (data[i].toInt() and 0xff)) data[i] = q.toByte()
                }
            }
        }

        repeat((a * 70 + 0.5).toInt()) {
            val x = rnd.next() * w
            val y = rnd.next() * h
            val size = rnd.next()
            dot(x, y, (0.5 + 1.7 * size * size * size) * s, 0.35 + 0.65 * rnd.next())
        }
        repeat((a * 7 + 0.5).toInt()) {
            // A hair: a short curve that bends as it goes.
            var x = rnd.next() * w
            var y = rnd.next() * h
            var angle = rnd.next() * 2 * PI
            val bend = (rnd.next() - 0.5) * 0.09
            val steps = 25 + (rnd.next() * 60).toInt()
            val strength = 0.3 + 0.4 * rnd.next()
            for (i in 0 until steps) {
                dot(x, y, 0.55 * s, strength)
                x += kotlin.math.cos(angle) * s
                y += sin(angle) * s
                angle += bend
            }
        }
        repeat((a * 2.4).toInt()) {
            // A scratch from the film transport: long, thin and nearly vertical.
            val x0 = rnd.next() * w
            val lean = (rnd.next() - 0.5) * 0.01
            val top = rnd.next() * 0.4 * h
            val bottom = h - rnd.next() * 0.4 * h
            val strength = 0.18 + 0.22 * rnd.next()
            var y = top
            while (y < bottom) {
                dot(x0 + (y - top) * lean, y, 0.4 * s, strength * (0.6 + 0.4 * abs(sin(y * 0.021 / s))))
                y += max(0.5, s)
            }
        }
        return Plane(w, h, data)
    }
}
