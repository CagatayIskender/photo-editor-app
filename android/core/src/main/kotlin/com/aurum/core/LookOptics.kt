package com.aurum.core

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What stands between the scene and the picture besides film: glass on the
 * lens, light in the air, a tape signal, a screen. A look that carries optics
 * also carries a [FilmStock], which gives it its colour.
 *
 * Order: geometry (facets, ghost, split, tape signal) → light (mist, gel,
 * bloom, star, veil, spectrum) → the film's response → screen (lines,
 * phosphor) and tape noise → frame. Every size is relative to the picture.
 * All amounts are 0...1. Mirrors `LookOptics` in AurumCore (Swift).
 */
@Serializable
data class LookOptics(
    /** Red, green and blue drift apart towards the edges, as through a cheap prism. */
    val split: Double = 0.0,
    /** Opacity of two pale copies, one to each side. */
    val ghost: Double = 0.0,
    /** Opacity of six facets around the centre that repeat the subject. */
    val facets: Double = 0.0,

    /** A video signal keeps brightness sharper than colour: how far colour runs sideways. */
    val smear: Double = 0.0,
    /** The bright and dark outline a sharpening circuit draws around edges. */
    val ringing: Double = 0.0,
    /** A second, fainter picture to the right, as on a copied tape. */
    val echo: Double = 0.0,
    /** Bands that slip sideways where the tape is not tracked. */
    val tear: Double = 0.0,
    /** White dashes in the slipped bands and along the bottom edge. */
    val tapeNoise: Double = 0.0,

    /** Share of a blurred copy mixed into the light: diffusion. */
    val mist: Double = 0.0,
    /** The same towards the edges only. */
    val edgeBlur: Double = 0.0,
    /** 0.3...3, relative radius of the blurred copy. */
    val mistSize: Double = 1.0,
    /** Light spilling from everything brighter than [bloomThreshold]. */
    val bloom: Double = 0.0,
    val bloomSize: Double = 1.0,
    /** Linear luminance where bloom starts. */
    val bloomThreshold: Double = 0.35,
    val bloomTint: List<Double> = listOf(1.0, 1.0, 1.0),
    /** Four-point crosses on small bright lights. */
    val star: Double = 0.0,
    /** Lit air: hides contrast and adds its own colour. */
    val veil: Double = 0.0,
    val veilTint: List<Double> = listOf(1.0, 1.0, 1.0),
    /** Where the air is thickest: 0 even, 1 top, 2 left side, 3 edges. */
    val veilShape: Int = 0,
    /** A rainbow band across the lower corner. */
    val spectrum: Double = 0.0,
    /** Two coloured lights, one from each side. */
    val gel: Double = 0.0,
    val gelLeft: List<Double> = listOf(1.0, 1.0, 1.0),
    val gelRight: List<Double> = listOf(1.0, 1.0, 1.0),

    /** Dark lines between the picture's rows. */
    val lines: Double = 0.0,
    /** Red, green and blue stripes of a picture tube. */
    val phosphor: Double = 0.0,
    /** 0 none, 1 thin black bars at the sides, 2 rounded corners. */
    val frame: Int = 0,
) {
    /** Something of its own lies across the picture, whatever the picture shows. */
    val crossesPicture: Boolean get() = spectrum > 0 || tear > 0
    val bendsPicture: Boolean get() = split > 0 || ghost > 0 || facets > 0 || smear > 0 || ringing > 0 || echo > 0 || tear > 0
    val hasScreen: Boolean get() = lines > 0 || phosphor > 0

    /** The geometry follows the look's strength, so a weak look is not two pictures over each other. */
    fun bent(by: Double): LookOptics = copy(
        split = split * by, ghost = ghost * by, facets = facets * by,
        smear = smear * by, ringing = ringing * by, echo = echo * by, tear = tear * by,
    )

    /** Every amount scaled, for drawing a weaker look in one pass. The frame stays whole. */
    fun faded(by: Double): LookOptics = bent(by).copy(
        tapeNoise = tapeNoise * by, mist = mist * by, edgeBlur = edgeBlur * by, bloom = bloom * by, star = star * by,
        veil = veil * by, spectrum = spectrum * by, gel = gel * by, lines = lines * by, phosphor = phosphor * by,
    )
}

/** The numbers and shapes of [LookOptics], shared by both apps. Coordinates are 0...1 with a top-left origin. */
object Optics {
    /** Gaussian radii in pixels of a 1080 px image, at size 1. */
    const val MIST_SIGMA = 14.0
    const val BLOOM_NEAR_SIGMA = 9.0
    const val BLOOM_FAR_SIGMA = 38.0
    const val BLOOM_NEAR_GAIN = 0.55
    const val BLOOM_FAR_GAIN = 0.65

    /** At most this many lights become stars, so the picture is not covered in crosses. */
    const val STARS = 12
    /** Longest side of the plane the lights are looked for on. */
    const val STAR_SIDE = 270
    /** Longest side of the plane the stars are drawn on. */
    const val STAR_PLANE = 1080
    /** Direction of the first arm; the other is square to it. */
    const val STAR_ANGLE = 0.35

    /** Colour drift at the corner for split 1, as a share of the half diagonal. */
    const val SPLIT = 0.022
    /** Offset of the pale copies as a share of the longest side: right and slightly down. */
    const val GHOST_X = 0.050
    const val GHOST_Y = 0.012

    const val FACETS = 6
    /** Distance from the centre to a facet's edge and how far it moves the picture, in half sides. */
    const val FACET_INNER = 0.76
    const val FACET_SHIFT = 0.60
    const val FACET_FEATHER = 0.035

    /** Tape sizes in pixels of a 1080 px image. */
    const val SMEAR_RADIUS = 17.0
    const val SMEAR_SHIFT = 10.0
    /** Tape keeps brightness sharper than colour, but not sharp. */
    const val LUMA_RADIUS = 1.5
    const val RING_RADIUS = 3.0
    const val RING_GAIN = 1.9
    const val ECHO_SHIFT = 17.0

    /** Rows of the screen over the picture's height. */
    const val ROWS = 150.0

    /** Unit vector of facet [k]. */
    fun facetNormal(k: Int): Pair<Double, Double> {
        val a = (k + 0.5) * 2 * PI / FACETS
        return cos(a) to sin(a)
    }

    /** The facet a point lies in and how much of it shows there. [x], [y] run from -1 to 1. */
    fun facet(x: Double, y: Double): Pair<Int, Double> {
        var best = 0
        var d = -1e9
        for (k in 0 until FACETS) {
            val (nx, ny) = facetNormal(k)
            val v = x * nx + y * ny
            if (v > d) { d = v; best = k }
        }
        return best to smooth((d - FACET_INNER) / FACET_FEATHER + 0.5)
    }

    /** [facet] without its trigonometry, for every pixel of a photo: how far out a point lies on the six-sided ring, */
    fun facetEdge(x: Float, y: Float): Float = max(abs(x) * 0.8660254f + abs(y) * 0.5f, abs(y))
    /** and which facet that is. */
    fun facetIndex(x: Float, y: Float): Int = when {
        abs(y) > abs(x) * 0.8660254f + abs(y) * 0.5f -> if (y > 0) 1 else 4
        x > 0 -> if (y > 0) 0 else 5
        else -> if (y > 0) 2 else 3
    }

    /** How strongly the pale copies show at [x], [y] (-1...1): least in the middle, where the subject is. */
    fun ghost(amount: Double, x: Double, y: Double): Double = amount * (0.22 + 0.38 * smooth((hypot(x, y) - 0.15) / 0.65))

    /** Share of the blurred copy at a point. */
    fun mist(o: LookOptics, u: Double, v: Double): Double {
        val edge = smooth((hypot(2 * u - 1, 2 * v - 1) / sqrt(2.0) - 0.38) / 0.5) * o.edgeBlur
        return 1 - (1 - o.mist) * (1 - edge)
    }

    /** A small light that gets a cross: its place and its strength, 0...1. */
    data class Star(val u: Double, val v: Double, val strength: Double)

    /**
     * The brightest small lights of a picture, given its linear luminance on a
     * plane of at most [STAR_SIDE]. Broad bright areas (sky, windows) are no
     * stars, and two stars never sit on top of each other.
     */
    fun stars(luma: FloatArray, w: Int, h: Int): List<Star> {
        val bright = DoubleArray(w * h) { smooth((luma[it] - 0.30) / 0.55) }
        // Summed areas give the brightness around a pixel in constant time.
        val sums = DoubleArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0.0
            for (x in 0 until w) {
                row += bright[y * w + x]
                sums[(y + 1) * (w + 1) + x + 1] = sums[y * (w + 1) + x + 1] + row
            }
        }
        val longest = max(w, h)
        val r = max(2, (longest * 0.035 + 0.5).toInt())
        val score = DoubleArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val x0 = max(0, x - r); val x1 = min(w, x + r + 1)
            val y0 = max(0, y - r); val y1 = min(h, y + r + 1)
            val area = sums[y1 * (w + 1) + x1] - sums[y0 * (w + 1) + x1] - sums[y1 * (w + 1) + x0] + sums[y0 * (w + 1) + x0]
            score[y * w + x] = bright[y * w + x] - 1.5 * area / ((x1 - x0) * (y1 - y0))
        }
        val out = ArrayList<Star>()
        val apart = longest * 0.11
        while (out.size < STARS) {
            var best = -1
            var top = 0.25
            for (i in score.indices) if (score[i] > top) { top = score[i]; best = i }
            if (best < 0) break
            val cx = best % w
            val cy = best / w
            out.add(Star((cx + 0.5) / w, (cy + 0.5) / h, min(1.0, top) * (1 - 0.045 * out.size)))
            for (y in max(0, (cy - apart).toInt())..min(h - 1, (cy + apart).toInt())) for (x in max(0, (cx - apart).toInt())..min(w - 1, (cx + apart).toInt())) {
                if (hypot((x - cx).toDouble(), (y - cy).toDouble()) <= apart) score[y * w + x] = 0.0
            }
        }
        return out
    }

    /** Light of the stars, 0...1, on a [w] by [h] plane: four tapering arms and a round core each. */
    fun starPlane(stars: List<Star>, amount: Double, w: Int, h: Int): FloatArray {
        val out = FloatArray(w * h)
        val s = max(w, h) / 1080.0
        val ca = cos(STAR_ANGLE)
        val sa = sin(STAR_ANGLE)
        for (star in stars) {
            val cx = star.u * w
            val cy = star.v * h
            val reach = (26 + 62 * star.strength * star.strength) * s
            val thin = 1.15 * max(s, 0.6)
            val far = reach * 3.2
            for (y in max(0, (cy - far).toInt())..min(h - 1, (cy + far).toInt())) for (x in max(0, (cx - far).toInt())..min(w - 1, (cx + far).toInt())) {
                val dx = x + 0.5 - cx
                val dy = y + 0.5 - cy
                val a = abs(dx * ca + dy * sa)
                val b = abs(dy * ca - dx * sa)
                fun arm(along: Double, across: Double): Double {
                    if (along > far) return 0.0
                    // The arm narrows to its tip.
                    val width = thin * (1.6 - 1.1 * along / far)
                    val q = across / width
                    return if (q > 3) 0.0 else exp(-along / (reach * 0.62) - q * q) * (1 - along / far)
                }
                val core = 0.55 * exp(-(dx * dx + dy * dy) / (2 * (4.5 * s) * (4.5 * s))) + 0.10 * exp(-(dx * dx + dy * dy) / (2 * (18 * s) * (18 * s)))
                val v = (arm(a, b) + arm(b, a) + core) * star.strength * amount
                if (v < 0.002) continue
                val i = y * w + x
                out[i] = (1 - (1 - out[i]) * (1 - min(v, 1.0))).toFloat()
            }
        }
        return out
    }

    /** A band of the picture, top and bottom as shares of its height, shifted by a share of its width. */
    data class Slip(val top: Double, val bottom: Double, val shift: Double)

    /** Slipped bands of a badly tracked tape: a torn strip in the lower quarter and a nudge near the bottom. */
    fun slips(amount: Double): List<Slip> = if (amount <= 0) emptyList() else buildList {
        val n = 9
        for (i in 0 until n) {
            val t = (i + 0.5) / n
            val bump = sin(PI * t)
            val jitter = 0.35 * sin(i * 2.4 + 0.7)
            add(Slip(0.80 + 0.07 * i / n, 0.80 + 0.07 * (i + 1) / n, amount * 0.075 * bump * (0.8 + jitter)))
        }
        for (i in 0 until 4) add(Slip(0.968 + 0.008 * i, 0.968 + 0.008 * (i + 1), -amount * (0.02 + 0.022 * i)))
        add(Slip(0.22, 0.228, amount * 0.018))
    }

    /** White dashes of a tape signal, a coverage plane like [FilmDust.plane]. */
    fun noise(imageWidth: Int, imageHeight: Int, amount: Double, seed: Long): FilmDust.Plane {
        val k = min(1.0, 1080.0 / max(imageWidth, imageHeight))
        val w = max(1, (imageWidth * k).toInt())
        val h = max(1, (imageHeight * k).toInt())
        val data = ByteArray(w * h)
        val s = max(w, h) / 1080.0
        val rnd = FilmRandom(seed xor 0x54617065L)
        val a = amount.coerceIn(0.0, 1.0)
        // Three in five in the torn strip, the rest along the bottom edge and scattered.
        repeat((a * 210 + 0.5).toInt()) {
            val place = rnd.next()
            val v = when {
                place < 0.60 -> 0.79 + 0.09 * rnd.next()
                place < 0.93 -> 0.965 + 0.035 * rnd.next()
                else -> rnd.next()
            }
            val x = rnd.next() * w
            val long = rnd.next()
            val length = (5 + 75 * long * long) * s
            val strength = 0.25 + 0.65 * rnd.next()
            val thick = max(1, (1.6 * s + 0.5).toInt())
            val y0 = (v * h).toInt()
            for (y in y0 until min(h, y0 + thick)) for (px in x.toInt() until min(w, (x + length).toInt() + 1)) {
                // A dash starts hard and fades out, as a lost signal does.
                val q = (strength * (1 - (px - x) / (length + 1)).coerceIn(0.0, 1.0) * 255 + 0.5).toInt()
                val i = y * w + px
                if (q > (data[i].toInt() and 0xff)) data[i] = q.toByte()
            }
        }
        return FilmDust.Plane(w, h, data)
    }

    /** Share of the light the air replaces at a point. */
    fun veil(shape: Int, amount: Double, u: Double, v: Double): Double {
        val k = when (shape) {
            1 -> 0.30 + 0.85 * (1 - smooth(v / 0.95))
            2 -> 0.22 + 1.0 * exp(-((u + 0.12) / 0.55).pow(2) - ((v - 0.30) / 0.75).pow(2))
            3 -> 0.45 + 0.75 * smooth((hypot(u - 0.5, v - 0.5) - 0.22) / 0.45)
            else -> 1.0
        }
        return (amount * k).coerceIn(0.0, 1.0)
    }

    /** Light of the rainbow band, linear RGB. */
    fun spectrum(amount: Double, u: Double, v: Double): DoubleArray {
        // Across the band (0 in its middle) and along it, from the lower left to the right edge.
        val nx = 0.52
        val ny = 0.854
        val across = ((u - 0.5) * nx + (v - 0.86) * ny) + 0.10 * (u - 0.5) * (u - 0.5)
        val along = (u - 0.5) * ny - (v - 0.86) * nx
        val fade = 0.35 + 0.65 * exp(-((along + 0.25) / 0.42).pow(2))
        fun line(centre: Double, width: Double) = exp(-((across - centre) / width).pow(2))
        val a = amount * fade
        val violet = line(0.092, 0.032)
        // A wide pale flare carries the band, or it would look drawn on.
        val flare = 0.12 * exp(-(across / 0.26).pow(2))
        return doubleArrayOf(
            a * (0.95 * line(-0.056, 0.042) + 0.30 * violet + flare),
            a * (0.62 * line(0.000, 0.036) + flare * 0.9),
            a * (0.95 * line(0.056, 0.040) + 0.35 * violet + flare * 1.1),
        )
    }

    /** 0 where only the left light falls, 1 where only the right one does. */
    fun gelMix(u: Double, v: Double): Double = smooth((u + 0.18 * (v - 0.5) - 0.18) / 0.64)

    /** Brightness of a screen row at [v]; the lines fade out when a row has too few pixels. */
    fun row(lines: Double, v: Double, height: Int): Double =
        grille(lines * 0.60 * visible(height), 0.5 + 0.5 * cos(2 * PI * v * ROWS))

    /** Brightness of one colour's stripes at [u]. Three stripes are as wide as a row is high. */
    fun stripe(phosphor: Double, u: Double, channel: Int, width: Int, height: Int): Double {
        val count = ROWS * width / height
        return grille(phosphor * 0.55 * visible(height), 0.5 + 0.5 * cos(2 * PI * (u * count - channel / 3.0) + PI))
    }

    /** Darkens by [depth] where [dark] is 1 and lifts the rest, as a set is turned up to make up for its mask. */
    private fun grille(depth: Double, dark: Double): Double = (1 - depth * dark) / (1 - depth * 0.42)

    /** How far the lines and stripes show at this many rows of pixels. */
    fun visible(height: Int): Double = ((height / ROWS - 1.6) / 1.6).coerceIn(0.0, 1.0)

    /** 1 inside the frame, 0 outside. [w] and [h] are the picture's size in pixels. */
    fun frame(style: Int, u: Double, v: Double, w: Int, h: Int): Double = when (style) {
        1 -> {
            val bar = 0.022 * w
            val d = min(u, 1 - u) * w - bar
            smooth(d / max(1.0, 0.004 * w) + 0.5)
        }
        2 -> {
            // The bulge of a picture tube: sides bow slightly, corners are round.
            val x = abs(u - 0.5) * 2
            val y = abs(v - 0.5) * 2
            val side = min(w, h) / 2.0
            val r = 0.16 * side
            val hx = w / 2.0 * (1 - 0.012 * y * y) - 0.012 * side
            val hy = h / 2.0 * (1 - 0.012 * x * x) - 0.012 * side
            val qx = x * w / 2 - (hx - r)
            val qy = y * h / 2 - (hy - r)
            val d = hypot(max(qx, 0.0), max(qy, 0.0)) + min(max(qx, qy), 0.0) - r
            smooth(0.5 - d / max(1.0, 0.012 * side))
        }
        else -> 1.0
    }

    fun smooth(t: Double): Double {
        val x = t.coerceIn(0.0, 1.0)
        return x * x * (3 - 2 * x)
    }

    private fun hypot(x: Double, y: Double) = sqrt(x * x + y * y)
}
