package com.aurum.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Mirrors LookPicksTests.swift: the same stand-in pictures must give the same six looks. */
class LookPicksTest {
    private val catalog = TestSupport.shippedCatalog()
    private val day = ImageStats(0.5, 0.25, 0.02, 0.2)
    private val original = floatArrayOf(50f, 0f, 0f)

    /** A one-pixel "render" that depends only on the look's id. */
    private fun fake(id: String): FloatArray {
        var h = 7L
        for (b in id.toByteArray()) h = (h * 31 + b) % 1_000_003
        return floatArrayOf((20 + h % 60).toFloat(), (h / 60 % 60 - 30).toFloat(), (h / 3600 % 60 - 30).toFloat())
    }

    private fun pick(stats: ImageStats = day, taste: List<String> = listOf("riviera"), seed: Int = 3, shown: Set<String> = emptySet()) =
        LookPicks.pick(stats, taste, catalog, original, seed, shown, ::fake)

    @Test fun everyNamedLookIsInTheCatalogue() {
        val named = LookPicks.forLight.values.flatten() + LookPicks.surprises
        assertEquals(emptyList<String>(), named.filter { catalog.look(it) == null })
    }

    @Test fun twoOfEachKindInterleaved() {
        val picks = pick()
        assertEquals(LookPicks.COUNT, picks.map { it.lookID }.toSet().size)
        val kinds = listOf(LookPicks.Reason.taste, LookPicks.Reason.light, LookPicks.Reason.surprise)
        assertEquals(kinds + kinds, picks.map { it.reason })
        assertEquals("riviera", catalog.look(picks[0].lookID)?.collection)
    }

    @Test fun sameChoicesOnBothPlatforms() = assertEquals(EXPECTED, pick().map { it.lookID })

    @Test fun mostFramesAreFreeAndOneIsBlackAndWhite() {
        for (seed in 0..15) for (taste in listOf(emptyList(), listOf("glow", "retro"), listOf("noir"))) {
            val looks = pick(taste = taste, seed = seed).mapNotNull { catalog.look(it.lookID) }
            assertTrue(looks.count { it.tier == Tier.member } <= LookPicks.MAX_MEMBER)
            assertTrue(looks.any { "monochrome" in it.tags })
        }
    }

    @Test fun looksThatRenderAlikeAreNotOfferedTogether() {
        // Everything looks the same except the free Sunday Roll and Corner Store.
        val odd = mapOf("film-analog.sunday-roll" to 30f, "film-analog.corner-store" to -30f)
        val picks = LookPicks.pick(day, listOf("film-analog"), catalog, original) { floatArrayOf(60f, odd[it] ?: 0f, 0f) }.map { it.lookID }
        assertTrue(picks.containsAll(odd.keys))
    }

    @Test fun nothingLiesAcrossTheFirstSixFrames() {
        val across = catalog.looks.filter { it.params.optics?.crossesPicture == true }.map { it.id }
        assertTrue("prism.spectre-2" in across)
        for (seed in 0..15) for (taste in listOf("prism", "retro", "glow")) {
            assertEquals(emptyList<String>(), pick(taste = listOf(taste), seed = seed).map { it.lookID }.filter { it in across })
        }
    }

    @Test fun sixMoreBringsNewLooksUntilAllAreShown() {
        val seen = HashSet<String>()
        repeat(catalog.looks.size / 6) {
            val next = pick(shown = seen).map { it.lookID }
            assertEquals(6, next.size)
            assertTrue(next.none { it in seen })
            seen += next
        }
    }

    @Test fun lightIsReadFromThePhoto() {
        assertEquals(LookPicks.Light.mono, LookPicks.light(ImageStats(0.5, 0.02, 0.0)))
        assertEquals(LookPicks.Light.night, LookPicks.light(ImageStats(0.2, 0.4, 0.0)))
        assertEquals(LookPicks.Light.airy, LookPicks.light(ImageStats(0.75, 0.2, 0.0)))
        assertEquals(LookPicks.Light.flat, LookPicks.light(ImageStats(0.5, 0.3, 0.0, 0.08)))
        assertEquals(LookPicks.Light.golden, LookPicks.light(ImageStats(0.5, 0.3, 0.2)))
        assertEquals(LookPicks.Light.vivid, LookPicks.light(ImageStats(0.5, 0.5, 0.0)))
    }

    @Test fun aStrengthThePersonSetCarriesOver() {
        val linen = catalog.look("film-analog.linen")!!
        val sheet = catalog.look("film-analog.contact-sheet")!!
        assertEquals(1.0, LookPicks.intensity(LookApplication(linen.id, 0.9), sheet, catalog), 0.0)
        assertEquals(0.4, LookPicks.intensity(LookApplication(linen.id, 0.4), sheet, catalog), 0.0)
        assertEquals(0.9, LookPicks.intensity(null, linen, catalog), 0.0)
    }

    @Test fun signatureIsLab() {
        val white = LookPicks.signature(intArrayOf(-1))
        assertEquals(100f, white[0], 0.1f)
        assertTrue(abs(white[1]) < 0.5f && abs(white[2]) < 0.5f)
        assertEquals(100.0, LookPicks.distance(white, LookPicks.signature(intArrayOf(0xFF shl 24))), 0.5)
    }

    @Test fun layoutFollowsThePhoto() {
        val portrait = LookPicks.layout(9.0 / 16, 361.0, 600.0, 10.0, 6.0, 30.0)
        val landscape = LookPicks.layout(1.5, 361.0, 600.0, 10.0, 6.0, 30.0)
        assertEquals(3, portrait.columns)
        assertEquals(2, landscape.columns)
        for (aspect in listOf(0.4, 0.56, 0.75, 0.8, 1.0, 1.33, 1.78, 3.0)) {
            val l = LookPicks.layout(aspect, 361.0, 600.0, 10.0, 6.0, 30.0)
            assertTrue(l.frameWidth * l.columns + 10 * (l.columns - 1) <= 361.01)
            assertTrue((l.frameHeight + 30) * l.rows + 6 * (l.rows - 1) <= 600.01)
            val shape = l.frameWidth / l.frameHeight / aspect
            assertTrue(shape in 0.81..1.23)
        }
    }

    private companion object {
        val EXPECTED = listOf(
            "riviera.riviera", "film-analog.corner-store", "film-analog.darkroom",
            "film-analog.linen", "film-analog.slide-night", "retro.rewind",
        )
    }
}
