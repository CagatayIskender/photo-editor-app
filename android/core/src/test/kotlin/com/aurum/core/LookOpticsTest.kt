package com.aurum.core

import com.aurum.core.render.PixelRenderer
import com.aurum.core.render.VideoGrade
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The same numbers are asserted in iOS's LookOpticsTests.swift: both apps
 * must draw the same glass, air and tape. Change them only together.
 */
class LookOpticsTest {
    private val catalog = TestSupport.shippedCatalog()
    private val lights = FloatArray(120 * 90) { 0.02f }.also {
        for ((x, y, v) in listOf(Triple(20, 30, 0.9f), Triple(21, 30, 0.8f), Triple(70, 20, 0.6f), Triple(100, 70, 1f))) it[y * 120 + x] = v
    }

    @Test fun starsMatchIos() {
        val stars = Optics.stars(lights, 120, 90)
        assertEquals(3, stars.size)
        assertEquals(0.8375, stars[0].u, 1e-9)
        assertEquals(0.920042, stars[1].strength, 1e-5)
        assertEquals(81.6891346, Optics.starPlane(stars, 0.8, 160, 120).sumOf { it.toDouble() }, 0.01)
        // A bright wall is no star.
        assertTrue(Optics.stars(FloatArray(1200) { 0.95f }, 40, 30).isEmpty())
    }

    @Test fun shapesMatchIos() {
        assertEquals(0 to 1.0, Optics.facet(0.9, 0.2))
        assertEquals(5 to 0.0, Optics.facet(0.55, -0.45))
        assertEquals(0.433971, Optics.ghost(0.8, 0.5, 0.4), 1e-5)
        assertEquals(0.565304, Optics.mist(LookOptics(mist = 0.2, edgeBlur = 0.9), 0.1, 0.3), 1e-5)
        listOf(0.4, 0.355556, 0.371868, 0.229076).forEachIndexed { shape, expected ->
            assertEquals(expected, Optics.veil(shape, 0.4, 0.2, 0.35), 1e-5)
        }
        assertArrayEquals(doubleArrayOf(0.336379, 0.393505, 0.107801), Optics.spectrum(0.7, 0.4, 0.9), 1e-5)
        assertEquals(0.509375, Optics.gelMix(0.45, 0.8), 1e-5)
        assertEquals(0.716705, Optics.row(0.7, 0.333, 1350), 1e-5)
        assertEquals(1.064499, Optics.stripe(0.7, 0.2513, 1, 1080, 1350), 1e-5)
        assertEquals(0.683594, Optics.frame(1, 0.0225, 0.5, 1080, 1350), 1e-5)
        assertEquals(0.623842, Optics.frame(2, 0.0065, 0.5, 1080, 1350), 1e-5)
    }

    @Test fun theFastFacetIsTheSameFacet() {
        for (i in -20..20) for (j in -20..20) {
            val x = i / 20.0
            val y = j / 20.0
            val (k, share) = Optics.facet(x, y)
            val edge = Optics.facetEdge(x.toFloat(), y.toFloat())
            assertEquals(share, Optics.smooth((edge - Optics.FACET_INNER) / Optics.FACET_FEATHER + 0.5), 1e-4)
            // On the line between two facets either is right.
            val normal = Optics.facetNormal(Optics.facetIndex(x.toFloat(), y.toFloat()))
            val best = Optics.facetNormal(k)
            assertEquals(x * best.first + y * best.second, x * normal.first + y * normal.second, 1e-6)
        }
    }

    @Test fun tapeMatchesIos() {
        val slips = Optics.slips(0.6)
        assertEquals(14, slips.size)
        assertEquals(0.345139, slips.sumOf { abs(it.shift) }, 1e-5)
        val noise = Optics.noise(1600, 1200, 0.5, 42L)
        assertEquals(1080, noise.width)
        assertEquals(810, noise.height)
        assertEquals(538209.0, noise.data.sumOf { it.toInt() and 0xff }.toDouble(), 50.0)
    }

    @Test fun aWeakLookBendsThePictureLess() {
        val o = LookOptics(facets = 0.8, bloom = 0.4, frame = 2)
        assertEquals(o.copy(facets = 0.4), o.bent(0.5))
        assertEquals(o.copy(facets = 0.4, bloom = 0.2), o.faded(0.5))
        assertFalse(LookOptics().bendsPicture)
    }

    /** No size may crash a look, and a frame stays black at any strength. */
    @Test fun everyLookDrawsAnySize() {
        val renderer = PixelRenderer(catalog)
        for ((w, h) in listOf(1 to 1, 3 to 90, 90 to 3, 37 to 61)) {
            val px = IntArray(w * h) { -0x1000000 or (it * 7919 and 0xffffff) }
            for (look in catalog.looks) assertEquals(look.id, w * h, renderer.renderLook(LookApplication(look.id, 0.5), px, w, h).size)
        }
        val white = IntArray(200 * 250) { -1 }
        val out = renderer.renderLook(LookApplication("retro.arcade-2", 0.3), white, 200, 250)
        assertEquals(-0x1000000, out[0])
    }

    @Test fun videoCarriesTheOptics() {
        fun grade(id: String, k: Double) = VideoGrade.of(TestSupport.document().applyLook(id, k).operations, catalog)
        val look = catalog.look("prism.double-take")!!.params.optics!!
        assertEquals(look.faded(0.5), grade("prism.double-take", 0.5).optics)
        assertNull(grade("film-analog.linen", 1.0).optics)
    }
}
