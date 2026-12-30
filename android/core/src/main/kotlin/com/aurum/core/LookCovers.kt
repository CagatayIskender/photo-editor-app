package com.aurum.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The covers the collections are chosen by: which look the person's photo
 * wears on each, and which part of the photo it shows.
 *
 * Mirrors `LookCovers.swift`; the tests assert the same numbers.
 */
object LookCovers {
    /** Width over height of a cover: a film poster's. */
    const val ASPECT = 2.0 / 3

    /** The look that says most about its collection on any photo. Seasons shows one for each season. */
    private val chosen: Map<String, List<String>> = mapOf(
        "film-analog" to listOf("film-analog.amber-leader"),
        "cinematic" to listOf("cinematic.opening-night"),
        "noir" to listOf("noir.graphite"),
        "haze" to listOf("haze.low-cloud"),
        "glow" to listOf("glow.candlelight"),
        "retro" to listOf("retro.tracking-2"),
        "riviera" to listOf("riviera.limoncello"),
        "nocturne" to listOf("nocturne.neon-rain"),
        "prism" to listOf("prism.electric-rose-2"),
        "seasons" to listOf("seasons.frost", "seasons.valentine", "seasons.evergreen", "seasons.harvest"),
    )

    /** The six frames' cover before six have been chosen for the photo. */
    private val six = listOf(
        "film-analog.sunday-roll", "nocturne.neon-rain", "noir.graphite", "riviera.lido", "glow.candlelight", "seasons.valentine",
    )

    /** The looks on a collection's cover, left to right. A collection without a choice of its own is shown in its first look. */
    fun looks(collectionID: String, catalog: LookCatalog): List<LookRecipe> =
        chosen[collectionID].orEmpty().mapNotNull(catalog::look).ifEmpty { catalog.looks(collectionID).take(1) }

    /** The looks on the six frames' cover. */
    fun sixLooks(catalog: LookCatalog): List<LookRecipe> = six.mapNotNull(catalog::look)

    /** Skin counts as this much detail, so a face on a plain wall wins over the busy wall beside it. */
    private const val SKIN = 14.0

    /**
     * Where on the photo a window of [aspect] (width over height) shows its
     * subject: the left and top edges, 0...1 of the photo, of the largest such
     * window. [lab] is [LookPicks.signature] of a small copy, [width] x [height].
     */
    fun window(lab: FloatArray, width: Int, height: Int, aspect: Double): NormalizedPoint {
        if (width < 3 || height < 3 || lab.size < width * height * 3) return NormalizedPoint(0.0, 0.0)
        val isWide = width.toDouble() / height > aspect
        val length = if (isWide) width else height
        val span = (if (isWide) height * aspect else width / aspect).roundToInt().coerceIn(1, length)
        if (span == length) return NormalizedPoint(0.0, 0.0)
        // How much there is to see in each column (or row) of the photo.
        val weight = DoubleArray(length)
        for (y in 1 until height - 1) for (x in 1 until width - 1) {
            val i = (y * width + x) * 3
            val edge = abs(lab[i + 3] - lab[i - 3]) + abs(lab[i + width * 3] - lab[i - width * 3])
            val l = lab[i]
            val a = lab[i + 1]
            val b = lab[i + 2]
            val isSkin = l > 20 && l < 92 && a > 6 && a < 34 && b > 6 && b < 42 && b > a * 0.5
            weight[if (isWide) x else y] += min(edge.toDouble(), 40.0) + if (isSkin) SKIN else 0.0
        }
        var sum = 0.0
        for (i in 0 until span) sum += weight[i]
        val total = max(weight.sum(), 1e-6)
        val slack = length - span
        // Everything being equal: the middle of a wide photo, a little above the middle of a tall one.
        val rest = slack * if (isWide) 0.5 else 0.35
        var best = 0
        var bestScore = Double.NEGATIVE_INFINITY
        for (start in 0..slack) {
            if (start > 0) sum += weight[start + span - 1] - weight[start - 1]
            val score = sum / total - 0.12 * abs(start - rest) / slack
            if (score > bestScore) {
                bestScore = score
                best = start
            }
        }
        val at = best.toDouble() / length
        return if (isWide) NormalizedPoint(at, 0.0) else NormalizedPoint(0.0, at)
    }
}
