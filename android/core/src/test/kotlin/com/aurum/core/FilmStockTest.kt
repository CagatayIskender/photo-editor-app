package com.aurum.core

import com.aurum.core.render.PixelRenderer
import com.aurum.core.render.VideoGrade
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class FilmStockTest {
    private val catalog = TestSupport.shippedCatalog()
    private val films = catalog.looks("film-analog")

    /**
     * The same numbers are asserted in iOS's FilmStockTests.swift: both apps
     * must develop the same film. Change them only together.
     */
    private val reference = listOf(
        Triple("linen", doubleArrayOf(0.5, 0.5, 0.5), doubleArrayOf(0.555498, 0.534306, 0.515074)),
        Triple("linen", doubleArrayOf(0.9, 0.6, 0.45), doubleArrayOf(0.916656, 0.61492, 0.429198)),
        Triple("linen", doubleArrayOf(0.1, 0.3, 0.8), doubleArrayOf(0.141378, 0.287075, 0.803806)),
        Triple("night-bus", doubleArrayOf(0.5, 0.5, 0.5), doubleArrayOf(0.499458, 0.552765, 0.588094)),
        Triple("night-bus", doubleArrayOf(0.9, 0.6, 0.45), doubleArrayOf(0.918096, 0.615205, 0.47897)),
        Triple("contact-sheet", doubleArrayOf(0.9, 0.6, 0.45), doubleArrayOf(0.752062, 0.748618, 0.740016)),
        Triple("contact-sheet", doubleArrayOf(0.1, 0.3, 0.8), doubleArrayOf(0.43264, 0.430659, 0.426738)),
        Triple("red-room", doubleArrayOf(0.5, 0.5, 0.5), doubleArrayOf(0.699314, 0.41416, 0.211156)),
        Triple("red-room", doubleArrayOf(0.1, 0.3, 0.8), doubleArrayOf(0.279087, 0.179773, 0.21682)),
    )

    private fun response(id: String) = catalog.look("film-analog.$id")!!.params.let { FilmResponse(it, it.film!!) }

    @Test fun responseMatchesIos() {
        for ((id, input, output) in reference) {
            assertArrayEquals(id, output, response(id).transform(input[0], input[1], input[2]), 1e-5)
        }
    }

    /** Deep skin in the shade, lit skin and a blue wall, as the three darkest looks develop them. */
    private val skinReference = listOf(
        Triple("nocturne.nocturne", doubleArrayOf(0.30, 0.18, 0.13), doubleArrayOf(0.278653, 0.208304, 0.203214)),
        Triple("nocturne.nocturne", doubleArrayOf(0.78, 0.58, 0.48), doubleArrayOf(0.662282, 0.570385, 0.539500)),
        Triple("nocturne.velvet-hour-2", doubleArrayOf(0.30, 0.18, 0.13), doubleArrayOf(0.396178, 0.109345, 0.072148)),
        Triple("cinematic.last-reel-2", doubleArrayOf(0.30, 0.18, 0.13), doubleArrayOf(0.365468, 0.234242, 0.192986)),
        Triple("cinematic.last-reel-2", doubleArrayOf(0.13, 0.18, 0.30), doubleArrayOf(0.066310, 0.104169, 0.181790)),
    )

    @Test fun skinMatchesIos() {
        val out = skinReference.map { (id, c, _) -> catalog.look(id)!!.params.let { FilmResponse(it, it.film!!) }.transform(c[0], c[1], c[2]) }
        for ((row, got) in skinReference.zip(out)) assertArrayEquals(row.first, row.third, got, 1e-5)
    }

    @Test fun onlySkinIsHeldBack() {
        val p = catalog.look("nocturne.nocturne")!!.params
        val held = FilmResponse(p, p.film!!)
        val plain = FilmResponse(p, p.film!!.copy(skin = 0.0))
        for ((r, g, b) in listOf(Triple(0.2, 0.2, 0.2), Triple(0.1, 0.2, 0.4), Triple(0.15, 0.3, 0.1))) {
            assertArrayEquals(plain.transform(r, g, b), held.transform(r, g, b), 1e-9)
        }
        // Skin in the shade is lifted; it stays darker than the same skin in the light.
        assertTrue(held.transform(0.30, 0.18, 0.13)[0] > plain.transform(0.30, 0.18, 0.13)[0] * 1.3)
        var last = 0.0
        for (i in 1..20) {
            val y = held.transform(0.05 * i, 0.032 * i, 0.024 * i).average()
            assertTrue(y > last)
            last = y
        }
    }

    @Test fun grainDustAndLeaksMatchIos() {
        val tile = FilmGrain.tile
        for ((i, v) in listOf(0 to -1.4880f, 1 to 1.0932f, 2 to -0.3984f, 70_001 to -1.8016f, 786_431 to 0.6090f)) {
            assertEquals(v, tile[i], 0.002f)
        }
        val dust = FilmDust.plane(1600, 1200, 0.6, 42L)
        assertEquals(1080, dust.width)
        assertEquals(810, dust.height)
        assertEquals(67137.0, dust.data.sumOf { it.toInt() and 0xff }.toDouble(), 20.0)
        assertArrayEquals(doubleArrayOf(0.460684, 0.108746, 0.009229), FilmLight.leak(0, 0.8, 0.9, 0.2), 1e-5)
    }

    @Test fun refineReachesTheStock() {
        val p = catalog.look("film-analog.linen")!!.params.applying(RefineOverrides(halation = 2.0, dust = 0.5))
        assertEquals(1.0, p.film!!.halation, 0.0)
        assertEquals(0.5, p.film!!.dust, 0.0)
        assertNull(LookParameters().applying(RefineOverrides(halation = 1.0)).film)
    }

    /** Renders a look built from [params] at full intensity. */
    private fun render(params: LookParameters, px: IntArray, w: Int, h: Int, seed: Long = 1): IntArray {
        val look = LookRecipe("t.t", "T", "t", Tier.free, params = params)
        val renderer = PixelRenderer(LookCatalog(1, listOf(LookCollection("t", "T", "")), listOf(look)))
        return renderer.renderLook(LookApplication.of("t.t", 1.0), px, w, h, seed)
    }

    private fun r(p: Int) = (p shr 16) and 0xff
    private fun g(p: Int) = (p shr 8) and 0xff
    private fun b(p: Int) = p and 0xff

    @Test fun halationGlowsRedAroundLightsOnly() {
        val w = 200
        val h = 120
        val px = IntArray(w * h) { i -> if (i % w in 90..110 && i / w in 50..70) 0xFFFFFFFF.toInt() else 0xFF101010.toInt() }
        val off = render(LookParameters(film = FilmStock()), px, w, h)
        val on = render(LookParameters(film = FilmStock(halation = 1.0, halationSize = 2.0)), px, w, h)
        val beside = 60 * w + 112
        assertTrue(r(on[beside]) > r(off[beside]) + 20)
        assertTrue(r(on[beside]) > g(on[beside]) && g(on[beside]) >= b(on[beside]))
        assertEquals("the light itself stays clean", off[60 * w + 100], on[60 * w + 100])
        assertEquals("far away nothing changes", off[5 * w + 5], on[5 * w + 5])
    }

    @Test fun grainLivesInTheMidtones() {
        fun deviation(level: Int): Double {
            val v = (0xFF shl 24) or (level shl 16) or (level shl 8) or level
            val out = render(LookParameters(grain = 0.5, film = FilmStock()), IntArray(1080 * 200) { v }, 1080, 200)
            val mean = out.sumOf { g(it) } / out.size.toDouble()
            return sqrt(out.sumOf { (g(it) - mean) * (g(it) - mean) } / out.size)
        }
        val mid = deviation(118)
        assertTrue("$mid", mid in 3.0..14.0)
        assertTrue(deviation(4) < mid / 2)
        assertTrue(deviation(250) < mid / 2)
    }

    @Test fun dustIsSeededAndSparse() {
        val px = IntArray(540 * 400) { 0xFF202020.toInt() }
        val p = LookParameters(film = FilmStock(dust = 1.0))
        val a = render(p, px, 540, 400, 1)
        assertArrayEquals(a, render(p, px, 540, 400, 1))
        val changed = a.count { abs(g(it) - g(a[0])) > 8 }
        assertTrue("$changed", changed in 50..(px.size / 50))
        assertTrue(!a.contentEquals(render(p, px, 540, 400, 2)))
    }

    @Test fun softnessKeepsFlatAreasAndTheEdgeRows() {
        val px = IntArray(300 * 1080) { 0xFF808080.toInt() }
        assertArrayEquals(render(LookParameters(film = FilmStock()), px, 300, 1080), render(LookParameters(film = FilmStock(softness = 1.0)), px, 300, 1080))
    }

    @Test fun videoGradeCarriesTheStockScaledByIntensity() {
        val look = films.first { it.params.film!!.halation > 0.5 }
        val grade = VideoGrade.of(listOf(EditOperation(kind = OperationKind.Look(LookApplication.of(look.id, 0.5)))), catalog)
        assertNotNull(grade.lut)
        assertEquals(look.params.film!!.halation * 0.5, grade.film!!.halation, 1e-9)
    }
}
