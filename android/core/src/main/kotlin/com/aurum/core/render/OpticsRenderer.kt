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

    /**
     * Glass only ever stretches and slides the picture, so where a column or a
     * row is read from is worked out once per line, not once per pixel.
     */
    private fun glass(img: ArgbImage, o: LookOptics) {
        val w = img.width
        val h = img.height
        val src = img.px.copyOf(img.size)
        // Each colour is magnified a little more than the last, so no edge runs dry.
        val zoom = doubleArrayOf(1 / (1 + 2 * o.split * Optics.SPLIT), 1 / (1 + o.split * Optics.SPLIT), 1.0)
        // The picture itself, then the picture as each facet shows it.
        val views = if (o.facets > 0) 1 + Optics.FACETS else 1
        // Every view is also seen through the two pale copies.
        val ghosts = if (o.ghost > 0) 3 else 1
        val gx = Optics.GHOST_X * max(w, h)
        val gy = Optics.GHOST_Y * max(w, h)
        fun lines(count: Int, facetShift: (Int) -> Double, ghost: Double) = Array(views * ghosts * 3) { i ->
            val slide = -(if (i / (ghosts * 3) > 0) facetShift(i / (ghosts * 3) - 1) else 0.0) + when (i / 3 % ghosts) { 1 -> -ghost; 2 -> ghost; else -> 0.0 }
            Line(count, zoom[i % 3], slide)
        }
        val columns = lines(w, { Optics.facetNormal(it).first * Optics.FACET_SHIFT * w / 2 }, gx)
        val rows = lines(h, { Optics.facetNormal(it).second * Optics.FACET_SHIFT * h / 2 }, gy)
        val facets = o.facets.toFloat()
        // Without facets or drift the picture itself stays put, and its copies are read a pixel at a time.
        val whole = o.split <= 0 && views == 1 && ghosts > 1

        inBands(h) { from, to ->
            fun at(line: Int, x: Int, y: Int, shift: Int): Float {
                val column = columns[line]
                val row = rows[line]
                val i = row.first[y] * w + column.first[x]
                val right = column.step[x]
                val down = row.step[y] * w
                val dx = column.part[x]
                val a = (src[i] shr shift) and 0xff
                val b = (src[i + right] shr shift) and 0xff
                val c = (src[i + down] shr shift) and 0xff
                val d = (src[i + down + right] shr shift) and 0xff
                val t = a + (b - a) * dx
                val e = c + (d - c) * dx
                return (t + (e - t) * row.part[y]) * (1f / 255f)
            }
            if (whole) {
                val mix = IntArray(3)
                for (y in from until to) {
                    val v = (2 * y + 1.0) / h - 1
                    for (x in 0 until w) {
                        val i = y * w + x
                        val pale = Optics.ghost(o.ghost, (2 * x + 1.0) / w - 1, v).toFloat()
                        read(src, w, columns[3], rows[3], x, y, mix)
                        val ar = mix[0]
                        val ag = mix[1]
                        val ab = mix[2]
                        read(src, w, columns[6], rows[6], x, y, mix)
                        val c = src[i]
                        img.px[i] = (c and -0x1000000) or
                            (double((c shr 16) and 0xff, ar, mix[0], pale) shl 16) or
                            (double((c shr 8) and 0xff, ag, mix[1], pale) shl 8) or
                            double(c and 0xff, ab, mix[2], pale)
                    }
                }
                return@inBands
            }
            for (y in from until to) {
                val v = (2 * y + 1f) / h - 1
                for (x in 0 until w) {
                    val u = (2 * x + 1f) / w - 1
                    var view = 0
                    var part = 0f
                    if (facets > 0) {
                        val edge = Optics.facetEdge(u, v)
                        if (edge > Optics.FACET_INNER - Optics.FACET_FEATHER) {
                            view = Optics.facetIndex(u, v) + 1
                            part = Optics.smooth((edge - Optics.FACET_INNER) / Optics.FACET_FEATHER + 0.5).toFloat() * facets
                        }
                    }
                    // Half a double exposure (the lighter wins), half two pale prints over each other.
                    val pale = if (ghosts > 1) Optics.ghost(o.ghost, u.toDouble(), v.toDouble()).toFloat() else 0f
                    var out = 0
                    for (ch in 0..2) {
                        val shift = 16 - 8 * ch
                        fun seen(view: Int): Float {
                            val first = view * ghosts * 3 + ch
                            val c = at(first, x, y, shift)
                            if (ghosts == 1) return c
                            val a = at(first + 3, x, y, shift)
                            val b = at(first + 6, x, y, shift)
                            return c + (0.5f * max(c, max(a, b)) + 0.25f * (a + b) - c) * pale
                        }
                        var c = if (part < 1) seen(0) else 0f
                        if (part > 0) c += (seen(view) - c) * part
                        out = out or (ArgbImage.q(c) shl shift)
                    }
                    val i = y * w + x
                    img.px[i] = (src[i] and -0x1000000) or out
                }
            }
        }
    }

    /** One pixel of [src] through [column] and [row]: red, green and blue in 1/256 of a level. */
    private fun read(src: IntArray, w: Int, column: Line, row: Line, x: Int, y: Int, out: IntArray) {
        val i = row.first[y] * w + column.first[x]
        val right = column.step[x]
        val down = row.step[y] * w
        val dx = (column.part[x] * 256).toInt()
        val dy = (row.part[y] * 256).toInt()
        val a = src[i]
        val b = src[i + right]
        val c = src[i + down]
        val d = src[i + down + right]
        for (k in 0..2) {
            val shift = 16 - 8 * k
            val t = ((a shr shift) and 0xff) * (256 - dx) + ((b shr shift) and 0xff) * dx
            val e = ((c shr shift) and 0xff) * (256 - dx) + ((d shr shift) and 0xff) * dx
            out[k] = (t * (256 - dy) + e * dy) shr 8
        }
    }

    /** Half a double exposure (the lighter wins), half two pale prints over each other. [c] in levels, [a] and [b] in 1/256. */
    private fun double(c: Int, a: Int, b: Int, pale: Float): Int {
        val own = c * 256
        val both = 0.5f * max(own, max(a, b)) + 0.25f * (a + b)
        return ((own + (both - own) * pale) * (1f / 256f) + 0.5f).toInt().coerceIn(0, 255)
    }

    /** Where each of [count] pixels along one side is read from: magnified by 1/[zoom] around the middle and moved by [slide]. */
    private class Line(count: Int, zoom: Double, slide: Double) {
        val first = IntArray(count)
        /** 1, or 0 on the last pixel, which has no neighbour. */
        val step = IntArray(count)
        val part = FloatArray(count)

        init {
            val middle = count / 2.0
            for (i in 0 until count) {
                val f = (middle + (i + 0.5 - middle + slide) * zoom - 0.5).coerceIn(0.0, count - 1.0)
                first[i] = f.toInt()
                step[i] = if (first[i] < count - 1) 1 else 0
                part[i] = (f - first[i]).toFloat()
            }
        }
    }

    /** The picture as a tape signal: every row on its own, brightness and colour apart. */
    private fun tape(img: ArgbImage, o: LookOptics) {
        val w = img.width
        val h = img.height
        val s = PixelRenderer.scaleOf(img)
        val slips = Optics.slips(o.tear)
        val smear = Optics.SMEAR_RADIUS * o.smear * s
        val run = Optics.SMEAR_SHIFT * o.smear * s
        val dull = Optics.LUMA_RADIUS * o.smear * s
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
                if (dull >= 0.5) line(luma, tmp, dull)
                System.arraycopy(luma, 0, out, 0, w)
                if (o.echo > 0) {
                    val k = (o.echo * 0.45).toFloat()
                    shifted(luma, echo, soft)
                    for (x in 0 until w) out[x] = luma[x] * (1 - k) + soft[x] * k
                }
                if (o.ringing > 0) {
                    System.arraycopy(out, 0, soft, 0, w)
                    line(soft, tmp, ring)
                    val k = (o.ringing * Optics.RING_GAIN).toFloat()
                    for (x in 0 until w) out[x] += (out[x] - soft[x]) * k
                }
                shifted(red, run, tmp)
                shifted(blue, run, soft)
                for (x in 0 until w) {
                    val cr = tmp[x]
                    val cb = soft[x]
                    val l = out[x]
                    img.set(y * w + x, l + cr, l - (0.299f * cr + 0.114f * cb) / 0.587f, l + cb)
                }
            }
        }
    }

    /** [row] moved to the right by [by] pixels, its first value repeated. */
    private fun shifted(row: FloatArray, by: Double, out: FloatArray) {
        val whole = kotlin.math.ceil(by).toInt()
        val part = (whole - by).toFloat()
        val n = row.size
        for (x in 0 until min(whole, n)) out[x] = row[0]
        for (x in whole until n) {
            val a = row[x - whole]
            out[x] = a + (row[min(x - whole + 1, n - 1)] - a) * part
        }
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
