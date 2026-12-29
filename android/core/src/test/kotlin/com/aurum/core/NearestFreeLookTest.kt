package com.aurum.core

import com.aurum.core.render.PixelRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Image
import java.awt.image.BufferedImage
import java.io.File
import java.util.TreeMap
import javax.imageio.ImageIO
import kotlin.math.cbrt
import kotlin.math.sqrt

/**
 * Checks `nearestFree` against rendered pictures: every look on the bundled
 * sample photos at its starting strength, compared as average Lab distance.
 *
 * After changing a look, a tier or a sample, refresh the table with
 * `AURUM_WRITE_NEAREST=1 gradle :core:test --tests '*NearestFreeLookTest'`,
 * then run tools/generate_catalog.py and android/tools/sync_android_assets.py.
 */
class NearestFreeLookTest {
    private val catalog = TestSupport.shippedCatalog()
    private val table = File(TestSupport.repoRoot, "tools/nearest_free_looks.json")

    /** What an average colour distance misses about swapping one look for another. */
    private fun mismatch(a: LookRecipe, b: LookRecipe): Double {
        fun grey(l: LookRecipe) = "monochrome" in l.tags
        fun bent(l: LookRecipe) = l.params.optics?.let { it.facets > 0 || it.tear > 0 || it.ghost > 0 || it.spectrum > 0 } == true
        var cost = 0.0
        if (a.collection != b.collection) cost += 1.0
        if (grey(a) != grey(b)) cost += 15.0
        // Nobody expects a torn tape or a rainbow in place of a plain look.
        if (bent(b) && !bent(a)) cost += 5.0
        return cost
    }

    private val w = 96
    private val h = 120

    /** Every look on every sample photo. */
    private val rendered: Map<String, List<FloatArray>> by lazy {
        val renderer = PixelRenderer(catalog)
        val photos = File(TestSupport.repoRoot, "Content/samples").listFiles { f -> f.extension == "jpg" }!!.sorted().map(::small)
        catalog.looks.associate { look ->
            look.id to photos.map { lab(renderer.renderLook(LookApplication(look.id, LookPicks.startingIntensity(look)), it, w, h)) }
        }
    }

    private fun mean(a: LookRecipe, b: LookRecipe): Double =
        rendered.getValue(a.id).zip(rendered.getValue(b.id)) { x, y -> distance(x, y) }.average()

    private val distances: Map<String, Map<String, Double>> by lazy {
        val free = catalog.looks.filter { it.tier == Tier.free }
        catalog.looks.filter { it.tier == Tier.member }.associate { member ->
            member.id to free.associate { candidate ->
                candidate.id to mean(member, candidate) + mismatch(member, candidate)
            }
        }
    }

    @Test fun everyMemberLookPointsToItsClosestFreeLook() {
        val best = distances.mapValuesTo(TreeMap()) { (_, d) -> d.minByOrNull { it.value }!!.key }
        if (System.getenv("AURUM_WRITE_NEAREST") != null) {
            table.writeText(best.entries.joinToString(",\n", "{\n", "\n}\n") { "  \"${it.key}\": \"${it.value}\"" })
            return
        }
        assertEquals("tools/nearest_free_looks.json is stale, see the comment on this test", best.toMap(), catalog.looks.filter { it.tier == Tier.member }.associate { it.id to it.nearestFree }.toSortedMap().toMap())
    }

    /** A stand-in must be a real likeness: closer than a typical free look. */
    @Test fun standInsAreCloserThanATypicalFreeLook() {
        if (System.getenv("AURUM_WRITE_NEAREST") != null) return
        for (look in catalog.looks.filter { it.tier == Tier.member }) {
            val all = distances.getValue(look.id)
            val median = all.values.sorted()[all.size / 2]
            val chosen = all.getValue(catalog.nearestFree(look)!!.id)
            assertTrue("${look.id}: $chosen against a median of $median", chosen < median)
        }
    }

    /**
     * No look outside the film collection may repeat another, free or not. Two
     * looks closer than about 4 can hardly be told apart next to each other.
     */
    @Test fun looksOutsideTheFilmCollectionAreTrulyDifferent() {
        val looks = catalog.looks
        val close = ArrayList<String>()
        for ((i, a) in looks.withIndex()) for (b in looks.drop(i + 1)) {
            if (a.collection == "film-analog" && b.collection == "film-analog") continue
            val d = mean(a, b)
            if (d < if (a.tier != b.tier) 5.0 else 4.0) close += "${a.id} and ${b.id}: $d"
        }
        assertEquals(emptyList<String>(), close)
    }

    private fun small(file: File): IntArray {
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        out.createGraphics().apply { drawImage(ImageIO.read(file).getScaledInstance(w, h, Image.SCALE_AREA_AVERAGING), 0, 0, null) }.dispose()
        return out.getRGB(0, 0, w, h, null, 0, w)
    }

    private fun lab(pixels: IntArray): FloatArray {
        val out = FloatArray(pixels.size * 3)
        fun f(t: Double) = if (t > 0.008856) cbrt(t) else 7.787 * t + 16.0 / 116
        pixels.forEachIndexed { i, p ->
            val r = FilmResponse.toLinear(((p shr 16) and 0xff) / 255.0)
            val g = FilmResponse.toLinear(((p shr 8) and 0xff) / 255.0)
            val b = FilmResponse.toLinear((p and 0xff) / 255.0)
            val x = f((0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.9505)
            val y = f(0.2126 * r + 0.7152 * g + 0.0722 * b)
            val z = f((0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.089)
            out[i * 3] = (116 * y - 16).toFloat()
            out[i * 3 + 1] = (500 * (x - y)).toFloat()
            out[i * 3 + 2] = (200 * (y - z)).toFloat()
        }
        return out
    }

    private fun distance(a: FloatArray, b: FloatArray): Double {
        var sum = 0.0
        for (i in a.indices step 3) {
            val l = a[i] - b[i]
            val m = a[i + 1] - b[i + 1]
            val n = a[i + 2] - b[i + 2]
            sum += sqrt((l * l + m * m + n * n).toDouble())
        }
        return sum / (a.size / 3)
    }
}
