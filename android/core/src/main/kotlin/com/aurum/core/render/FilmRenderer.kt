package com.aurum.core.render

import com.aurum.core.FilmDust
import com.aurum.core.FilmGrain
import com.aurum.core.FilmLight
import com.aurum.core.FilmResponse
import com.aurum.core.FilmStock
import com.aurum.core.FilmRandom
import com.aurum.core.LookParameters
import com.aurum.core.Optics
import java.util.stream.IntStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Renders a film look in place. Light is added in linear light and everything
 * up to the film's response stays in floating point, so one pass over the
 * pixels does vignette, light leak, halation, grain, colour and dust.
 *
 * Halos and leaks are smooth, so they are computed on small planes and
 * interpolated: memory stays far below one copy of the photo.
 */
internal object FilmRenderer {
    private const val FIELD = 96
    /** Longest side of the halo plane. */
    private const val HALO_SIDE = 540

    private val linear = FloatArray(256) { FilmResponse.toLinear(it / 255.0).toFloat() }

    /** sRGB encoding indexed by the square root of the linear value, which spreads the shadows. */
    private const val ENCODE = 4096
    private val encoded = FloatArray(ENCODE + 1) { i ->
        val s = i / ENCODE.toDouble()
        FilmResponse.toSrgb(s * s).toFloat()
    }

    private fun encode(v: Float): Float = encoded[(sqrt(v.coerceIn(0f, 1f)) * ENCODE + 0.5f).toInt()]

    fun apply(p: LookParameters, film: FilmStock, img: ArgbImage, seed: Long) {
        val w = img.width
        val h = img.height
        val scale = PixelRenderer.scaleOf(img)
        if (film.softness > 0) SoftBlur.apply(img, FilmLight.SOFT_SIGMA * film.softness * scale)

        val lut = Lut3D.build(f = FilmResponse(p, film)::transform)
        val halo = if (film.halation > 0) Halo(img, film, scale) else null
        val leak = if (p.lightLeak > 0) leakField(film.leakStyle, p.lightLeak) else null
        val dust = if (film.dust > 0) FilmDust.plane(w, h, film.dust, seed) else null
        val air = p.optics?.let { OpticsRenderer.Air.of(it, img, linear) }
        val screen = p.optics?.takeIf { it.hasScreen }?.let { OpticsRenderer.Screen(it, w, h) }
        val noise = p.optics?.takeIf { it.tapeNoise > 0 }?.let { Optics.noise(w, h, it.tapeNoise, seed) }

        val grainOn = p.grain > 0
        val cell = FilmGrain.cell(scale, p.grainSize)
        val step = (1 / max(cell, 0.8)).toFloat()
        val amp = FilmGrain.amplitude(p.grain, cell).toFloat()
        val (shared, own) = FilmGrain.weights(film.grainChroma)
        val ws = shared.toFloat() * amp
        val wo = own.toFloat() * amp
        val tile = if (grainOn) FilmGrain.tile else FloatArray(0)
        val rnd = FilmRandom(seed)
        val ox = (rnd.next() * FilmGrain.SIZE).toFloat()
        val oy = (rnd.next() * FilmGrain.SIZE).toFloat()

        val cx = w / 2f
        val cy = h / 2f
        val invHalfDiagonal2 = 1f / (cx * cx + cy * cy)
        val vignette = p.vignette
        val px = img.px

        // Rows are independent, so every core takes a band of them.
        inBands(h) { from, to ->
            val c = FloatArray(3)
            val add = FloatArray(3)
            val n = FloatArray(3)
            for (y in from until to) {
                val v = (y + 0.5f) / h
                val dy2 = (y + 0.5f - cy) * (y + 0.5f - cy)
                for (x in 0 until w) {
                    val i = y * w + x
                    val s = px[i]
                    var r = linear[(s shr 16) and 0xff]
                    var g = linear[(s shr 8) and 0xff]
                    var b = linear[s and 0xff]
                    val u = (x + 0.5f) / w

                    if (vignette > 0) {
                        val dx = x + 0.5f - cx
                        val f = FilmLight.falloff(vignette, ((dx * dx + dy2) * invHalfDiagonal2).toDouble()).toFloat()
                        r *= f; g *= f; b *= f
                    }
                    if (leak != null) {
                        leak.sample(u, v, add)
                        r = 1 - (1 - r) * (1 - add[0]); g = 1 - (1 - g) * (1 - add[1]); b = 1 - (1 - b) * (1 - add[2])
                    }
                    if (air != null) {
                        c[0] = r; c[1] = g; c[2] = b
                        air.light(u, v, c, add)
                        r = c[0]; g = c[1]; b = c[2]
                    }
                    if (halo != null) {
                        halo.sample(u, v, r, g, b, add)
                        r = 1 - (1 - r) * (1 - add[0]); g = 1 - (1 - g) * (1 - add[1]); b = 1 - (1 - b) * (1 - add[2])
                    }
                    r = encode(r); g = encode(g); b = encode(b)
                    if (grainOn) {
                        grain(tile, x * step + ox, y * step + oy, n)
                        val m = n[1] * ws
                        r = PixelRenderer.softLight(r, (0.5f + m + n[0] * wo).coerceIn(0f, 1f))
                        g = PixelRenderer.softLight(g, (0.5f + m + n[1] * wo).coerceIn(0f, 1f))
                        b = PixelRenderer.softLight(b, (0.5f + m + n[2] * wo).coerceIn(0f, 1f))
                    }
                    lut.sample(r, g, b, c)
                    if (dust != null) {
                        val a = dust.at(u, v) * FilmDust.OPACITY.toFloat()
                        if (a > 0) for (ch in 0..2) c[ch] += (DUST[ch] - c[ch]) * a
                    }
                    screen?.show(x, y, c)
                    if (noise != null) {
                        val a = noise.at(u, v)
                        if (a > 0) for (ch in 0..2) c[ch] += (0.96f - c[ch]) * a
                    }
                    img.set(i, c[0], c[1], c[2])
                }
            }
        }
    }

    private val DUST = floatArrayOf(0.97f, 0.95f, 0.90f)

    /** Bilinear, wrapping sample of the grain tile. */
    private fun grain(tile: FloatArray, fx: Float, fy: Float, out: FloatArray) {
        val size = FilmGrain.SIZE
        val mask = size - 1
        val x0 = fx.toInt()
        val y0 = fy.toInt()
        val dx = fx - x0
        val dy = fy - y0
        val r0 = (y0 and mask) * size
        val r1 = ((y0 + 1) and mask) * size
        val a = (r0 + (x0 and mask)) * 3
        val b = (r0 + ((x0 + 1) and mask)) * 3
        val c = (r1 + (x0 and mask)) * 3
        val d = (r1 + ((x0 + 1) and mask)) * 3
        for (ch in 0..2) {
            val t = tile[a + ch] + (tile[b + ch] - tile[a + ch]) * dx
            val e = tile[c + ch] + (tile[d + ch] - tile[c + ch]) * dx
            out[ch] = t + (e - t) * dy
        }
    }

    private fun FilmDust.Plane.at(u: Float, v: Float): Float {
        val fx = (u * width - 0.5f).coerceIn(0f, width - 1f)
        val fy = (v * height - 0.5f).coerceIn(0f, height - 1f)
        val x0 = fx.toInt()
        val y0 = fy.toInt()
        val x1 = min(x0 + 1, width - 1)
        val y1 = min(y0 + 1, height - 1)
        val a = data[y0 * width + x0].toInt() and 0xff
        val b = data[y0 * width + x1].toInt() and 0xff
        val c = data[y1 * width + x0].toInt() and 0xff
        val d = data[y1 * width + x1].toInt() and 0xff
        if (a or b or c or d == 0) return 0f
        val t = a + (b - a) * (fx - x0)
        val e = c + (d - c) * (fx - x0)
        return (t + (e - t) * (fy - y0)) / 255f
    }

    private fun leakField(style: Int, amount: Double): Field {
        val data = FloatArray(FIELD * FIELD * 3)
        for (y in 0 until FIELD) for (x in 0 until FIELD) {
            val c = FilmLight.leak(style, amount, (x + 0.5) / FIELD, (y + 0.5) / FIELD)
            for (ch in 0..2) data[(y * FIELD + x) * 3 + ch] = c[ch].toFloat()
        }
        return Field(FIELD, FIELD, data)
    }

    /** A small RGB plane sampled bilinearly. */
    internal class Field(val w: Int, val h: Int, val data: FloatArray) {
        fun sample(u: Float, v: Float, out: FloatArray) {
            val fx = (u * w - 0.5f).coerceIn(0f, w - 1f)
            val fy = (v * h - 0.5f).coerceIn(0f, h - 1f)
            val x0 = fx.toInt()
            val y0 = fy.toInt()
            val x1 = min(x0 + 1, w - 1)
            val y1 = min(y0 + 1, h - 1)
            for (ch in 0..2) {
                val a = data[(y0 * w + x0) * 3 + ch]
                val b = data[(y0 * w + x1) * 3 + ch]
                val c = data[(y1 * w + x0) * 3 + ch]
                val d = data[(y1 * w + x1) * 3 + ch]
                val t = a + (b - a) * (fx - x0)
                val e = c + (d - c) * (fx - x0)
                out[ch] = t + (e - t) * (fy - y0)
            }
        }
    }

    /** Light from bright areas, spread twice: a tight orange ring and a wide red one. */
    private class Halo(img: ArgbImage, film: FilmStock, scale: Double) {
        private val field: Field

        init {
            val longest = max(img.width, img.height)
            val k = min(1.0, HALO_SIDE / longest.toDouble())
            val w = max(1, (img.width * k).roundToInt())
            val h = max(1, (img.height * k).roundToInt())
            val sums = FloatArray(w * h)
            val counts = FloatArray(w * h)
            for (y in 0 until img.height) {
                val row = min(h - 1, y * h / img.height) * w
                for (x in 0 until img.width) {
                    val s = img.px[y * img.width + x]
                    val j = row + min(w - 1, x * w / img.width)
                    sums[j] += mask(linear[(s shr 16) and 0xff], linear[(s shr 8) and 0xff], linear[s and 0xff])
                    counts[j] += 1f
                }
            }
            for (i in sums.indices) sums[i] /= max(1f, counts[i])
            val size = film.halationSize.coerceIn(0.5, 2.0) * scale * k
            val near = Blur.gaussian(sums, w, h, FilmLight.HALO_NEAR_SIGMA * size)
            val far = Blur.gaussian(sums, w, h, FilmLight.HALO_FAR_SIGMA * size)
            val a = (film.halation * FilmLight.HALO_NEAR_GAIN).toFloat()
            val b = (film.halation * FilmLight.HALO_FAR_GAIN).toFloat()
            val data = FloatArray(w * h * 3)
            for (i in 0 until w * h) for (ch in 0..2) {
                data[i * 3 + ch] = near[i] * a * FilmLight.haloNear[ch].toFloat() + far[i] * b * FilmLight.haloFar[ch].toFloat()
            }
            field = Field(w, h, data)
        }

        /** The halo at a point whose own linear colour is given: light sources stay clean. */
        fun sample(u: Float, v: Float, r: Float, g: Float, b: Float, out: FloatArray) {
            field.sample(u, v, out)
            val k = 1 - mask(r, g, b)
            for (ch in 0..2) out[ch] = (out[ch] * k).coerceIn(0f, 1f)
        }

        private fun mask(r: Float, g: Float, b: Float): Float {
            val t = FilmLight.HALO_THRESHOLD.toFloat()
            return ((0.2126f * r + 0.7152f * g + 0.0722f * b - t) / (1 - t)).coerceIn(0f, 1f)
        }
    }
}

/** Splits 0 until [count] into bands and runs them on the available cores. */
internal fun inBands(count: Int, body: (from: Int, to: Int) -> Unit) {
    val bands = min(count, Runtime.getRuntime().availableProcessors() * 2)
    IntStream.range(0, bands).parallel().forEach { b ->
        body((count.toLong() * b / bands).toInt(), (count.toLong() * (b + 1) / bands).toInt())
    }
}

/** A small Gaussian-like blur on packed pixels that needs only a few rows of memory. */
internal object SoftBlur {
    fun apply(img: ArgbImage, sigma: Double) {
        if (sigma < 0.3) return
        val r = kotlin.math.ceil(sigma * 2).toInt()
        val k = IntArray(r + 1)
        val f = DoubleArray(r + 1) { kotlin.math.exp(-(it * it) / (2 * sigma * sigma)) }
        val total = f[0] + 2 * f.drop(1).sum()
        for (i in 1..r) k[i] = (f[i] / total * 4096).roundToInt()
        k[0] = 4096 - 2 * k.drop(1).sum()
        val w = img.width
        val h = img.height
        val px = img.px
        inBands(h) { from, to ->
            val line = IntArray(w)
            for (y in from until to) {
                System.arraycopy(px, y * w, line, 0, w)
                for (x in 0 until w) px[y * w + x] = convolve(k, r) { line[(x + it).coerceIn(0, w - 1)] }
            }
        }
        // Down the columns, a strip at a time: copy the strip, then filter it back.
        inBands(w) { from, to ->
            val n = 2 * r + 1
            val strip = to - from
            // Unblurred rows the next output rows still need, oldest first.
            val rows = Array(n) { IntArray(strip) }
            fun load(y: Int, into: IntArray) = System.arraycopy(px, y.coerceIn(0, h - 1) * w + from, into, 0, strip)
            for (i in 1 until n) load(i - 1 - r, rows[i])
            for (y in 0 until h) {
                val recycled = rows[0]
                System.arraycopy(rows, 1, rows, 0, n - 1)
                rows[n - 1] = recycled
                // Rows past the end repeat the last one, which is still untouched until y = h - 1.
                load(y + r, recycled)
                for (x in 0 until strip) px[y * w + from + x] = convolve(k, r) { rows[it + r][x] }
            }
        }
    }

    private inline fun convolve(k: IntArray, r: Int, at: (Int) -> Int): Int {
        var cr = 2048
        var cg = 2048
        var cb = 2048
        var alpha = 0
        for (i in -r..r) {
            val p = at(i)
            val c = k[if (i < 0) -i else i]
            cr += ((p shr 16) and 0xff) * c
            cg += ((p shr 8) and 0xff) * c
            cb += (p and 0xff) * c
            if (i == 0) alpha = p and -0x1000000
        }
        return alpha or ((cr shr 12) shl 16) or ((cg shr 12) shl 8) or (cb shr 12)
    }
}
