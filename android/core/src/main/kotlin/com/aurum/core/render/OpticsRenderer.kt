package com.aurum.core.render

import com.aurum.core.LookOptics
import com.aurum.core.Optics
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Draws [LookOptics]: [bend] moves the picture, [Air] adds light during the film pass, [Screen] covers the result. */
internal object OpticsRenderer {
    /** Longest side of the blurred light planes. */
    private const val SIDE = 540
    private const val GRID = 96

    // MARK: Geometry

    fun bend(img: ArgbImage, o: LookOptics) {
        if (o.facets > 0 || o.ghost > 0 || o.split > 0) glass(img, o)
        if (o.smear > 0 || o.ringing > 0 || o.echo > 0 || o.tear > 0) tape(img, o)
    }

    private fun glass(img: ArgbImage, o: LookOptics) {
        val w = img.width
        val h = img.height
        val src = img.px.copyOf(img.size)
        val cx = w / 2.0
        val cy = h / 2.0
        // Each colour is magnified a little more than the last, so no edge runs dry.
        val red = 1 / (1 + 2 * o.split * Optics.SPLIT)
        val green = 1 / (1 + o.split * Optics.SPLIT)
        val gx = Optics.GHOST_X * max(w, h)
        val gy = Optics.GHOST_Y * max(w, h)
        val normals = Array(Optics.FACETS) { Optics.facetNormal(it) }
        inBands(h) { from, to ->
            fun colour(x: Double, y: Double, ch: Int): Float {
                val k = when (ch) { 0 -> red; 1 -> green; else -> 1.0 }
                return sample(src, w, h, cx + x * k, cy + y * k, 16 - 8 * ch)
            }
            fun seen(x: Double, y: Double, ch: Int): Float {
                val c = colour(x, y, ch)
                if (o.ghost <= 0) return c
                val a = colour(x - gx, y - gy, ch)
                val b = colour(x + gx, y + gy, ch)
                // Half a double exposure (the lighter wins), half two pale prints over each other.
                val both = 0.5f * max(c, max(a, b)) + 0.25f * (a + b)
                return c + (both - c) * Optics.ghost(o.ghost, x / cx, y / cy).toFloat()
            }
            for (y in from until to) for (x in 0 until w) {
                val dx = x + 0.5 - cx
                val dy = y + 0.5 - cy
                var part = 0.0
                var shiftX = 0.0
                var shiftY = 0.0
                if (o.facets > 0) {
                    val (k, share) = Optics.facet(dx / cx, dy / cy)
                    part = share * o.facets
                    shiftX = normals[k].first * Optics.FACET_SHIFT * cx
                    shiftY = normals[k].second * Optics.FACET_SHIFT * cy
                }
                var out = 0
                for (ch in 0..2) {
                    var c = if (part < 1) seen(dx, dy, ch) else 0f
                    if (part > 0) c += (seen(dx - shiftX, dy - shiftY, ch) - c) * part.toFloat()
                    out = out or (ArgbImage.q(c) shl (16 - 8 * ch))
                }
                val i = y * w + x
                img.px[i] = (src[i] and -0x1000000) or out
            }
        }
    }

    /** One channel, bilinear; [x] and [y] are pixel positions with centres at .5. */
    private fun sample(px: IntArray, w: Int, h: Int, x: Double, y: Double, shift: Int): Float {
        val fx = (x - 0.5).coerceIn(0.0, w - 1.0)
        val fy = (y - 0.5).coerceIn(0.0, h - 1.0)
        val x0 = fx.toInt()
        val y0 = fy.toInt()
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val dx = (fx - x0).toFloat()
        val dy = (fy - y0).toFloat()
        val a = (px[y0 * w + x0] shr shift) and 0xff
        val b = (px[y0 * w + x1] shr shift) and 0xff
        val c = (px[y1 * w + x0] shr shift) and 0xff
        val d = (px[y1 * w + x1] shr shift) and 0xff
        val t = a + (b - a) * dx
        val e = c + (d - c) * dx
        return (t + (e - t) * dy) / 255f
    }

    /** The picture as a tape signal: every row on its own, brightness and colour apart. */
    private fun tape(img: ArgbImage, o: LookOptics) {
        val w = img.width
        val h = img.height
        val s = PixelRenderer.scaleOf(img)
        val slips = Optics.slips(o.tear)
        val smear = Optics.SMEAR_RADIUS * o.smear * s
        val run = Optics.SMEAR_SHIFT * o.smear * s
        val ring = Optics.RING_RADIUS * s
        val echo = Optics.ECHO_SHIFT * s
        inBands(h) { from, to ->
            val luma = FloatArray(w)
            val red = FloatArray(w)
            val blue = FloatArray(w)
            val soft = FloatArray(w)
            val tmp = FloatArray(w)
            val out = FloatArray(w)
            for (y in from until to) {
                val v = (y + 0.5) / h
                val slip = slips.firstOrNull { v >= it.top && v < it.bottom }?.shift ?: 0.0
                val move = (slip * w).roundToInt()
                for (x in 0 until w) {
                    // The torn strip wraps round, as the line sync does.
                    val i = y * w + Math.floorMod(x - move, w)
                    val l = 0.299f * img.r(i) + 0.587f * img.g(i) + 0.114f * img.b(i)
                    luma[x] = l
                    red[x] = img.r(i) - l
                    blue[x] = img.b(i) - l
                }
                if (smear >= 0.5) {
                    line(red, tmp, smear)
                    line(blue, tmp, smear)
                }
                System.arraycopy(luma, 0, out, 0, w)
                if (o.echo > 0) {
                    val k = (o.echo * 0.45).toFloat()
                    for (x in 0 until w) out[x] = luma[x] * (1 - k) + at(luma, x - echo) * k
                }
                if (o.ringing > 0) {
                    System.arraycopy(out, 0, soft, 0, w)
                    line(soft, tmp, ring)
                    val k = (o.ringing * Optics.RING_GAIN).toFloat()
                    for (x in 0 until w) out[x] += (out[x] - soft[x]) * k
                }
                for (x in 0 until w) {
                    val cr = at(red, x - run)
                    val cb = at(blue, x - run)
                    val l = out[x]
                    img.set(y * w + x, l + cr, l - (0.299f * cr + 0.114f * cb) / 0.587f, l + cb)
                }
            }
        }
    }

    private fun at(row: FloatArray, x: Double): Float {
        val f = x.coerceIn(0.0, row.size - 1.0)
        val i = f.toInt()
        val j = min(i + 1, row.size - 1)
        return row[i] + (row[j] - row[i]) * (f - i).toFloat()
    }

    /** Two box passes along a row; [sigma] in pixels. */
    private fun line(a: FloatArray, tmp: FloatArray, sigma: Double) {
        val r = max(1, ((sqrt(6 * sigma * sigma + 1) - 1) / 2).roundToInt())
        val n = a.size
        val norm = 1f / (2 * r + 1)
        repeat(2) {
            var acc = 0f
            for (k in -r..r) acc += a[k.coerceIn(0, n - 1)]
            for (x in 0 until n) {
                tmp[x] = acc * norm
                acc += a[min(x + r + 1, n - 1)] - a[max(x - r, 0)]
            }
            System.arraycopy(tmp, 0, a, 0, n)
        }
    }

    // MARK: Light

    /** Everything that changes the light before it reaches the film, in linear light. */
    class Air private constructor(
        private val o: LookOptics,
        private val soft: FilmRenderer.Field?,
        private val glow: FilmRenderer.Field?,
        private val veil: FilmRenderer.Field?,
        private val gel: FilmRenderer.Field?,
        private val stars: Plane?,
        private val band: FilmRenderer.Field?,
    ) {
        /** Changes the linear colour [c] at a point; [t] is scratch. */
        fun light(u: Float, v: Float, c: FloatArray, t: FloatArray) {
            if (soft != null) {
                val k = Optics.mist(o, u.toDouble(), v.toDouble()).toFloat()
                soft.sample(u, v, t)
                for (ch in 0..2) c[ch] += (t[ch] - c[ch]) * k
            }
            if (gel != null) {
                // Coloured light on a scene: half its own colours, half only its brightness.
                val l = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]
                val k = o.gel.toFloat()
                gel.sample(u, v, t)
                for (ch in 0..2) c[ch] += ((c[ch] + l) * 0.5f * t[ch] - c[ch]) * k
            }
            if (glow != null) {
                glow.sample(u, v, t)
                for (ch in 0..2) c[ch] = 1 - (1 - min(c[ch], 1f)) * (1 - min(t[ch], 1f))
            }
            if (stars != null) {
                val k = stars.at(u, v)
                if (k > 0) for (ch in 0..2) c[ch] = 1 - (1 - min(c[ch], 1f)) * (1 - k * (0.7f + 0.3f * o.bloomTint[ch].toFloat()))
            }
            if (veil != null) {
                veil.sample(u, v, t)
                val k = t[0]
                for (ch in 0..2) c[ch] += (o.veilTint[ch].toFloat() - c[ch]) * k
            }
            if (band != null) {
                band.sample(u, v, t)
                for (ch in 0..2) c[ch] = 1 - (1 - min(c[ch], 1f)) * (1 - min(t[ch], 1f))
            }
        }

        companion object {
            fun of(o: LookOptics, img: ArgbImage, linear: FloatArray): Air? {
                val blurred = o.mist > 0 || o.edgeBlur > 0
                val lit = o.bloom > 0
                if (!blurred && !lit && o.veil <= 0 && o.gel <= 0 && o.star <= 0 && o.spectrum <= 0) return null
                val k = min(1.0, SIDE / max(img.width, img.height).toDouble())
                val w = max(1, (img.width * k).roundToInt())
                val h = max(1, (img.height * k).roundToInt())
                val scale = PixelRenderer.scaleOf(img) * k
                val small = if (blurred || lit) shrink(img, w, h, linear) else emptyArray()
                val soft = if (!blurred) null else pack(w, h) { ch -> Blur.gaussian(small[ch], w, h, Optics.MIST_SIGMA * o.mistSize.coerceIn(0.3, 3.0) * scale) }
                val glow = if (lit) glow(o, small, w, h, scale) else null
                return Air(
                    o, soft, glow,
                    if (o.veil > 0) grid { u, v -> Optics.veil(o.veilShape, o.veil, u, v).let { doubleArrayOf(it, it, it) } } else null,
                    if (o.gel > 0) grid { u, v ->
                        val t = Optics.gelMix(u, v)
                        DoubleArray(3) { o.gelLeft[it] + (o.gelRight[it] - o.gelLeft[it]) * t }
                    } else null,
                    if (o.star > 0) stars(o, img, linear) else null,
                    if (o.spectrum > 0) grid { u, v -> Optics.spectrum(o.spectrum, u, v) } else null,
                )
            }

            /** Bloom, near and far. */
            private fun glow(o: LookOptics, small: Array<FloatArray>, w: Int, h: Int, scale: Double): FilmRenderer.Field {
                val n = w * h
                val luma = FloatArray(n) { 0.2126f * small[0][it] + 0.7152f * small[1][it] + 0.0722f * small[2][it] }
                val sum = Array(3) { FloatArray(n) }
                if (o.bloom > 0) {
                    val t = o.bloomThreshold.toFloat()
                    val size = o.bloomSize.coerceIn(0.3, 3.0) * scale
                    for (ch in 0..2) {
                        val bright = FloatArray(n) { small[ch][it] * ((luma[it] - t) / (1 - t)).coerceIn(0f, 1f) }
                        val near = Blur.gaussian(bright, w, h, Optics.BLOOM_NEAR_SIGMA * size)
                        val far = Blur.gaussian(bright, w, h, Optics.BLOOM_FAR_SIGMA * size)
                        val a = (o.bloom * o.bloomTint[ch] * Optics.BLOOM_NEAR_GAIN).toFloat()
                        val b = (o.bloom * o.bloomTint[ch] * Optics.BLOOM_FAR_GAIN).toFloat()
                        for (i in 0 until n) sum[ch][i] = near[i] * a + far[i] * b
                    }
                }
                return pack(w, h) { sum[it] }
            }

            private fun stars(o: LookOptics, img: ArgbImage, linear: FloatArray): Plane {
                val k = min(1.0, Optics.STAR_SIDE / max(img.width, img.height).toDouble())
                val w = max(1, (img.width * k).roundToInt())
                val h = max(1, (img.height * k).roundToInt())
                val small = shrink(img, w, h, linear)
                val luma = FloatArray(w * h) { 0.2126f * small[0][it] + 0.7152f * small[1][it] + 0.0722f * small[2][it] }
                val big = min(1.0, Optics.STAR_PLANE / max(img.width, img.height).toDouble())
                val bw = max(1, (img.width * big).roundToInt())
                val bh = max(1, (img.height * big).roundToInt())
                return Plane(bw, bh, Optics.starPlane(Optics.stars(luma, w, h), o.star, bw, bh))
            }

            private inline fun pack(w: Int, h: Int, plane: (Int) -> FloatArray): FilmRenderer.Field {
                val data = FloatArray(w * h * 3)
                for (ch in 0..2) {
                    val p = plane(ch)
                    for (i in p.indices) data[i * 3 + ch] = p[i]
                }
                return FilmRenderer.Field(w, h, data)
            }

            private inline fun grid(value: (Double, Double) -> DoubleArray): FilmRenderer.Field {
                val data = FloatArray(GRID * GRID * 3)
                for (y in 0 until GRID) for (x in 0 until GRID) {
                    val c = value((x + 0.5) / GRID, (y + 0.5) / GRID)
                    for (ch in 0..2) data[(y * GRID + x) * 3 + ch] = c[ch].toFloat()
                }
                return FilmRenderer.Field(GRID, GRID, data)
            }

            /** Average linear light on a small plane per channel. */
            private fun shrink(img: ArgbImage, w: Int, h: Int, linear: FloatArray): Array<FloatArray> {
                val out = Array(3) { FloatArray(w * h) }
                inBands(h) { from, to ->
                    for (y in from until to) {
                        val y0 = (y.toLong() * img.height / h).toInt()
                        val y1 = max(y0 + 1, ((y + 1).toLong() * img.height / h).toInt())
                        for (x in 0 until w) {
                            val x0 = (x.toLong() * img.width / w).toInt()
                            val x1 = max(x0 + 1, ((x + 1).toLong() * img.width / w).toInt())
                            var r = 0f
                            var g = 0f
                            var b = 0f
                            for (sy in y0 until y1) for (sx in x0 until x1) {
                                val p = img.px[sy * img.width + sx]
                                r += linear[(p shr 16) and 0xff]
                                g += linear[(p shr 8) and 0xff]
                                b += linear[p and 0xff]
                            }
                            val k = 1f / ((y1 - y0) * (x1 - x0))
                            val i = y * w + x
                            out[0][i] = r * k
                            out[1][i] = g * k
                            out[2][i] = b * k
                        }
                    }
                }
                return out
            }
        }
    }

    /** One value per point, sampled bilinearly. */
    class Plane(private val w: Int, private val h: Int, private val data: FloatArray) {
        fun at(u: Float, v: Float): Float {
            val fx = (u * w - 0.5f).coerceIn(0f, w - 1f)
            val fy = (v * h - 0.5f).coerceIn(0f, h - 1f)
            val x0 = fx.toInt()
            val y0 = fy.toInt()
            val x1 = min(x0 + 1, w - 1)
            val y1 = min(y0 + 1, h - 1)
            val t = data[y0 * w + x0] + (data[y0 * w + x1] - data[y0 * w + x0]) * (fx - x0)
            val e = data[y1 * w + x0] + (data[y1 * w + x1] - data[y1 * w + x0]) * (fx - x0)
            return t + (e - t) * (fy - y0)
        }
    }

    // MARK: Screen

    /** Black outside the picture. Drawn last and always whole: a weaker look has no see-through frame. */
    fun frame(img: ArgbImage, style: Int) {
        val w = img.width
        val h = img.height
        inBands(h) { from, to ->
            for (y in from until to) for (x in 0 until w) {
                val k = Optics.frame(style, (x + 0.5) / w, (y + 0.5) / h, w, h).toFloat()
                val i = y * w + x
                if (k < 1) img.set(i, img.r(i) * k, img.g(i) * k, img.b(i) * k)
            }
        }
    }

    /** Lines and stripes, multiplied over the finished picture. */
    class Screen(o: LookOptics, w: Int, h: Int) {
        private val rows = FloatArray(h) { Optics.row(o.lines, (it + 0.5) / h, h).toFloat() }
        private val stripes = FloatArray(w * 3) { Optics.stripe(o.phosphor, (it / 3 + 0.5) / w, it % 3, w, h).toFloat() }

        fun show(x: Int, y: Int, c: FloatArray) {
            val k = rows[y]
            for (ch in 0..2) c[ch] *= k * stripes[x * 3 + ch]
        }
    }
}
