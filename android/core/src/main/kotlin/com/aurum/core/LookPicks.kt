package com.aurum.core

import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Chooses the six looks a new photo is first shown in: two in the person's own
 * taste, two for the photo's light, and two surprises. Each candidate is
 * compared as it really renders on this photo, so no two frames look alike.
 *
 * Mirrors `LookPicks.swift`; `LookPicksTest` asserts the same choices.
 */
object LookPicks {
    const val COUNT = 6

    /** Looks nearer than this on the photo read as the same picture. Mean CIE Lab distance. */
    const val DISTINCT = 8.0

    /** A frame must also differ this much from the untouched photo. */
    const val VISIBLE = 6.0

    /** Members' looks in one sheet, so most frames can be kept for free. */
    const val MAX_MEMBER = 2

    /** Candidates compared per frame, which bounds the time the sheet takes to appear. */
    private const val WEIGHED = 9

    enum class Reason { taste, light, surprise }

    data class Pick(val lookID: String, val reason: Reason)

    /** What the photo's light is like, judged from its statistics. */
    enum class Light { mono, night, airy, flat, golden, vivid, day }

    fun light(stats: ImageStats): Light = when {
        stats.saturation < 0.08 -> Light.mono
        stats.luminance < 0.3 -> Light.night
        stats.luminance > 0.68 -> Light.airy
        stats.contrast < 0.15 -> Light.flat
        stats.warmth > 0.1 -> Light.golden
        stats.saturation > 0.42 -> Light.vivid
        else -> Light.day
    }

    /** Looks that suit each light, best first. */
    internal val forLight: Map<Light, List<String>> = mapOf(
        Light.mono to listOf("film-analog.contact-sheet", "noir.graphite", "film-analog.plate-glass", "noir.silver-gelatin", "film-analog.linen", "noir.blue-plate"),
        Light.night to listOf("film-analog.night-bus", "nocturne.velvet-hour-2", "film-analog.gas-station", "glow.candlelight", "nocturne.nocturne", "nocturne.neon-rain"),
        Light.airy to listOf("film-analog.linen", "film-analog.seaside-roll", "haze.chiffon", "film-analog.peel-apart", "film-analog.snowmelt", "haze.velours"),
        Light.flat to listOf("film-analog.slide-night", "film-analog.flash-run", "film-analog.matinee", "cinematic.opening-night", "film-analog.postcard", "film-analog.silver-kept"),
        Light.golden to listOf("film-analog.sunday-roll", "film-analog.slide-night", "glow.gilt", "film-analog.amber-leader", "riviera.limoncello", "film-analog.half-frame"),
        Light.vivid to listOf("film-analog.slide-night", "film-analog.corner-store", "film-analog.postcard", "riviera.riviera", "film-analog.seaside-roll", "riviera.lido"),
        Light.day to listOf("film-analog.corner-store", "film-analog.slide-night", "film-analog.sunday-roll", "film-analog.matinee", "cinematic.last-reel-2", "film-analog.half-frame"),
    )

    /** Looks with a strong character of their own. */
    internal val surprises: List<String> = listOf(
        "film-analog.contact-sheet", "film-analog.red-room", "nocturne.velvet-hour-2", "film-analog.cross-street",
        "glow.candlelight", "film-analog.past-date", "noir.silver-gelatin", "prism.prism",
        "film-analog.keepsake", "seasons.first-snow", "film-analog.darkroom", "retro.rewind",
        "film-analog.box-camera", "prism.spectre-2", "film-analog.silver-kept", "film-analog.plate-glass",
    )

    /** Taste to start from before anything is known about the person. */
    private val defaultTaste = listOf("film-analog", "cinematic")

    /**
     * Picks six looks in sheet order. [taste] is collection ids, favourite
     * first. [seed] varies the surprises between photos. [shown] are looks
     * already offered for this photo ("six more"). [signature] renders a look
     * on a small copy of the photo, at [startingIntensity], and returns
     * [signature] of its pixels; it is only asked for the candidates that are
     * weighed. [original] is the signature of the untouched photo.
     */
    fun pick(
        stats: ImageStats,
        taste: List<String>,
        catalog: LookCatalog,
        original: FloatArray,
        seed: Int = 0,
        shown: Set<String> = emptySet(),
        signature: (String) -> FloatArray,
    ): List<Pick> {
        // The first sheet shows the photo in six lights; a rainbow or a torn tape over it waits for "six more".
        val offered = if (shown.isEmpty()) catalog.looks.filter { it.params.optics?.crossesPicture != true } else catalog.looks
        val unseen = offered.filter { it.id !in shown }.let { if (it.size >= COUNT) it else catalog.looks }
        val available = unseen.associateBy { it.id }
        val known = HashMap<String, FloatArray>()
        fun sig(id: String) = known.getOrPut(id) { signature(id) }
        val chosen = ArrayList<Pick>()

        fun allowed(look: LookRecipe): Boolean =
            chosen.none { it.lookID == look.id } &&
                (look.tier == Tier.free || chosen.count { catalog.look(it.lookID)?.tier == Tier.member } < MAX_MEMBER)

        /** 1 or more when the look stands apart from every chosen frame and from the photo itself. */
        fun separation(id: String): Double {
            val visible = distance(original, sig(id)) / VISIBLE
            return chosen.minOfOrNull { distance(sig(it.lookID), sig(id)) / DISTINCT }?.let { min(it, visible) } ?: visible
        }

        /** The first candidate that stands apart from the frames already chosen, or the one that does so most. */
        fun choose(reason: Reason, candidates: List<LookRecipe>, strongest: Boolean = false) {
            val pool = candidates.filter(::allowed)
            val weighed = pool.take(WEIGHED)
            val pick = (if (strongest) null else weighed.firstOrNull { separation(it.id) >= 1 })
                ?: weighed.maxByOrNull { separation(it.id) }
                ?: unseen.firstOrNull(::allowed)
                ?: unseen.firstOrNull { l -> chosen.none { it.lookID == l.id } }
                ?: return
            chosen.add(Pick(pick.id, reason))
        }

        fun looks(ids: List<String>) = ids.mapNotNull { available[it] }
        /** The collection's free looks, so a taste is offered in frames that can be kept; its members' looks once those are used up. */
        fun collection(id: String) = unseen.filter { it.collection == id }.let { all -> all.filter { it.tier == Tier.free }.ifEmpty { all } }

        val collections = (taste.filter { id -> catalog.collections.any { it.id == id } } + defaultTaste).distinct()
        val rest = unseen.filter { it.tier == Tier.free } + unseen
        choose(Reason.taste, collection(collections[0]))
        choose(Reason.taste, collection(collections.getOrElse(1) { collections[0] }))
        val suited = forLight.getValue(light(stats))
        val alsoSuited = looks(suited) + looks(forLight.getValue(Light.day)) + rest
        choose(Reason.light, alsoSuited)
        choose(Reason.light, alsoSuited)
        val turn = if (surprises.isEmpty()) 0 else Math.floorMod(seed, surprises.size)
        val rotated = looks(surprises.drop(turn) + surprises.take(turn)) + rest
        // One frame in black and white, unless a taste or the photo already is.
        val hasMono = light(stats) == Light.mono || chosen.any { p -> catalog.look(p.lookID)?.let(::isMonochrome) == true }
        choose(Reason.surprise, if (hasMono) rotated else rotated.filter(::isMonochrome) + rotated.filterNot(::isMonochrome), strongest = hasMono)
        choose(Reason.surprise, rotated.filterNot(::isMonochrome), strongest = true)

        // Interleave, so the frames next to each other differ in kind too.
        val order = Reason.entries.map { r -> chosen.filter { it.reason == r } }
        return (0 until 2).flatMap { row -> order.mapNotNull { it.getOrNull(row) } }
    }

    /** Black and white and anything on the lens or the screen is meant whole; colour looks start with room to go further. */
    fun startingIntensity(look: LookRecipe): Double = if (isMonochrome(look) || look.params.optics != null) 1.0 else 0.9

    private fun isMonochrome(look: LookRecipe) = "monochrome" in look.tags

    /** The strength [next] should take over from [current]: a strength the person set stays, a default does not. */
    fun intensity(current: LookApplication?, next: LookRecipe, catalog: LookCatalog): Double {
        val from = current?.let { catalog.look(it.lookID) } ?: return startingIntensity(next)
        return if (current.intensity == startingIntensity(from)) startingIntensity(next) else current.intensity
    }

    // MARK: Comparing pictures

    /** CIE Lab of every pixel, packed L, a, b. [pixels] are ARGB. */
    fun signature(pixels: IntArray): FloatArray {
        val out = FloatArray(pixels.size * 3)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = linear((p shr 16) and 0xff)
            val g = linear((p shr 8) and 0xff)
            val b = linear(p and 0xff)
            val x = labCurve((0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.9505)
            val y = labCurve(0.2126 * r + 0.7152 * g + 0.0722 * b)
            val z = labCurve((0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.089)
            out[i * 3] = (116 * y - 16).toFloat()
            out[i * 3 + 1] = (500 * (x - y)).toFloat()
            out[i * 3 + 2] = (200 * (y - z)).toFloat()
        }
        return out
    }

    /** Mean Lab distance between two renders of the same photo. */
    fun distance(a: FloatArray, b: FloatArray): Double {
        val n = min(a.size, b.size) / 3
        if (n == 0) return 0.0
        var sum = 0.0
        for (i in 0 until n) {
            val dl = (a[i * 3] - b[i * 3]).toDouble()
            val da = (a[i * 3 + 1] - b[i * 3 + 1]).toDouble()
            val db = (a[i * 3 + 2] - b[i * 3 + 2]).toDouble()
            sum += sqrt(dl * dl + da * da + db * db)
        }
        return sum / n
    }

    private fun linear(v: Int): Double {
        val c = v / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun labCurve(t: Double): Double = if (t > 0.008856) cbrt(t) else 7.787 * t + 16.0 / 116

    // MARK: The sheet

    /** How six frames are laid out for a photo's shape. */
    data class Layout(val columns: Int, val rows: Int, val frameWidth: Double, val frameHeight: Double)

    /**
     * The grid that shows the most of the photo: three across for tall
     * photos, two for the rest. A frame may trim the photo by up to
     * [maxTrim] to fill the sheet, never more. [caption] is the height kept
     * under each frame for its name.
     */
    fun layout(aspect: Double, width: Double, height: Double, gapX: Double, gapY: Double, caption: Double, maxTrim: Double = 0.18): Layout {
        val safe = if (aspect.isFinite() && aspect > 0) aspect else 0.8
        return listOf(2 to 3, 3 to 2).map { (columns, rows) ->
            val w = max(1.0, (width - gapX * (columns - 1)) / columns)
            val h = max(1.0, (height - gapY * (rows - 1)) / rows - caption)
            // Fill the cell, then give back height or width wherever that would trim too much.
            val shape = (w / h).coerceIn(safe * (1 - maxTrim), safe / (1 - maxTrim))
            if (w / h > shape) Layout(columns, rows, h * shape, h) else Layout(columns, rows, w, w / shape)
        }.maxBy { l ->
            val shape = l.frameWidth / l.frameHeight
            val visible = min(shape / safe, safe / shape)
            l.frameWidth * l.frameHeight * visible
        }
    }
}
