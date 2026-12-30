package com.aurum.core

import com.aurum.core.HSLAdjustments.Band
import com.aurum.core.HSLAdjustments.Shift
import com.aurum.core.CurveHandles.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The numbers here are the same in the iOS `FineColourTests`. */
class FineColourTest {
    private fun colour(a: AdjustmentSet, r: Double, g: Double, b: Double) = ColorCube.transform(a)?.invoke(r, g, b) ?: doubleArrayOf(r, g, b)

    @Test fun everyControlIsInOneGroup() {
        assertEquals(AdjustmentControl.entries.toSet(), AdjustmentGroup.entries.flatMap { it.controls }.toSet())
        assertEquals(AdjustmentControl.entries.size, AdjustmentGroup.entries.sumOf { it.controls.size })
        assertEquals(ColourTool.entries.toSet(), AdjustmentGroup.entries.flatMap { it.tools }.toSet())
    }

    @Test fun bandsShareEveryHueAndNoMore() {
        for (hue in 0 until 360) assertEquals("$hue", 1.0, Band.entries.sumOf { ColorCube.weight(hue.toDouble(), it) }, 1e-9)
        for (band in Band.entries) for (other in Band.entries) {
            assertEquals(if (band == other) 1.0 else 0.0, ColorCube.weight(ColorCube.centre(band), other), 1e-9)
        }
        assertEquals(0.5, ColorCube.weight(150.0, Band.green), 1e-9)
        assertEquals(20.0 / 27, ColorCube.weight(330.0, Band.magenta), 1e-9)
        assertEquals(20.0 / 27, ColorCube.weight(345.0, Band.red), 1e-9)
    }

    @Test fun changingRedLeavesOrangeSkinAlone() {
        val a = AdjustmentSet(hsl = HSLAdjustments().with(Band.red, Shift(1.0, -1.0, 1.0)))
        val skin = ColorCube.rgb(30.0, 0.45, 0.6)
        val out = colour(a, skin[0], skin[1], skin[2])
        for (i in 0..2) assertEquals(skin[i], out[i], 1e-9)
    }

    @Test fun lightnessKeepsColourAndSparesGreys() {
        val a = AdjustmentSet(hsl = HSLAdjustments().with(Band.blue, Shift(luminance = 1.0)))
        val sky = colour(a, 0.45, 0.62, 0.92)
        assertTrue("lighter, not white", sky[0] > 0.45 && sky[2] - sky[0] > 0.1)
        val cloud = colour(a, 0.93, 0.94, 0.96)
        assertTrue("a cloud hardly moves", abs(cloud[0] - 0.93) < 0.01)
        assertTrue(colour(AdjustmentSet(hsl = HSLAdjustments().with(Band.blue, Shift(luminance = -1.0))), 0.45, 0.62, 0.92)[2] < 0.7)
    }

    @Test fun touchedColourFindsItsBand() {
        assertEquals(Band.blue, ColorCube.band(0.3, 0.45, 0.85))
        assertEquals(Band.orange, ColorCube.band(0.85, 0.62, 0.5))
        assertEquals(Band.green, ColorCube.band(0.2, 0.5, 0.2))
        assertEquals(Band.red, ColorCube.band(0.8, 0.1, 0.12))
        assertNull(ColorCube.band(0.5, 0.51, 0.52))
    }

    @Test fun curveIsSmoothAndNeverOvershoots() {
        for (shape in CurveShape.entries) {
            val curve = ToneCurveSampler(shape.points)
            for (p in shape.points) assertEquals(p.y, curve.value(p.x), 1e-9)
            var last = -1.0
            var lastStep = Double.NaN
            for (i in 0..200) {
                val y = curve.value(i / 200.0)
                assertTrue("$shape rises", y >= last - 1e-12)
                val step = y - last
                if (i > 1) assertTrue("$shape has no kink at $i", lastStep.isNaN() || abs(step - lastStep) < 0.0012)
                if (i > 0) lastStep = step
                last = y
            }
        }
        val bump = ToneCurveSampler(listOf(CurvePoint(0.25, 0.8), CurvePoint(0.5, 0.3)))
        for (i in 0..100) assertTrue(bump.value(i / 100.0) in 0.0..1.0 && (i !in 25..50 || bump.value(i / 100.0) in 0.3..0.8))
        assertEquals(0.108, ToneCurveSampler(CurveShape.soft.points).value(0.15), 1e-9)
    }

    @Test fun handlesMoveSaveAndComeBack() {
        val rest = CurveHandles.of(emptyList())
        assertEquals(emptyList<CurvePoint>(), rest.saved)
        val lifted = rest.with(Zone.shadows, 0.12)
        assertEquals(0.12, lifted.amount(Zone.shadows), 1e-9)
        assertEquals(lifted, CurveHandles.of(lifted.saved))
        assertEquals(emptyList<CurvePoint>(), lifted.with(Zone.shadows, 0.0).saved)
        // The ends slide along the edges.
        assertEquals(CurvePoint(0.1, 0.0), rest.with(Zone.blacks, -0.1).points[0])
        assertEquals(CurvePoint(0.0, 0.1), rest.with(Zone.blacks, 0.1).points[0])
        assertEquals(CurvePoint(1.0, 0.9), rest.with(Zone.whites, -0.1).points[4])
        assertEquals(CurvePoint(0.9, 1.0), rest.with(Zone.whites, 0.1).points[4])
        // Neighbours keep their distance.
        assertEquals(0.45, rest.moving(Zone.shadows, 0.9, 0.3).points[1].x, 1e-9)
        assertEquals(0.2, rest.with(Zone.blacks, -0.5).points[0].x, 1e-9)
        for (zone in Zone.entries) assertTrue(0.0 in rest.range(zone))
        // Moved along the diagonal alone, the curve changes nothing.
        assertEquals(emptyList<CurvePoint>(), rest.moving(Zone.midtones, 0.6, 0.6).settled)
        // A curve made elsewhere is measured, not refused.
        assertEquals(0.7, CurveHandles.of(listOf(CurvePoint(0.5, 0.7))).points[2].y, 1e-9)
    }

    @Test fun toningStartsFromAPairAndKeepsItsBalance() {
        val first = SplitToning().withStrength(0.35)
        assertTrue(TonePair.tealAmber.isIn(first))
        assertEquals(0.35, first.strength, 1e-9)
        val half = TonePair.blueGold.toning.withStrength(0.175)
        assertEquals(0.14, half.highlightSaturation, 1e-9)
        assertTrue(TonePair.blueGold.isIn(half.withStrength(0.0).withStrength(0.5)))
        assertEquals(FIRST_TINT, SplitToning().withShadowHue(200.0).shadowSaturation, 0.0)
        assertEquals(0.6, SplitToning(shadowSaturation = 0.6).withShadowHue(200.0).shadowSaturation, 0.0)
        assertTrue(!TonePair.sepia.isIn(TonePair.sepia.toning.withStrength(0.0)))
    }

    @Test fun eachToolResetsOnlyItself() {
        val all = AdjustmentSet(
            exposure = 0.3, hsl = HSLAdjustments().with(Band.blue, Shift(0.2)),
            curves = ToneCurves(master = CurveShape.deep.points), splitToning = TonePair.sepia.toning,
        )
        for (tool in ColourTool.entries) {
            assertTrue(tool.isChanged(all))
            val left = tool.reset(all)
            assertTrue(!tool.isChanged(left) && left.exposure == 0.3)
            assertTrue(ColourTool.entries.filter { it != tool }.all { it.isChanged(left) })
        }
    }

    /** The same edit gives these colours on both platforms. */
    @Test fun referenceColours() {
        val a = AdjustmentSet(
            hsl = HSLAdjustments().with(Band.orange, Shift(0.2, 0.3, -0.2)).with(Band.blue, Shift(-0.4, 0.25, 0.3)),
            curves = ToneCurves(master = CurveShape.soft.points, blue = listOf(CurvePoint(0.0, 0.08), CurvePoint(0.5, 0.52))),
            splitToning = TonePair.tealAmber.toning,
        )
        for ((input, want) in REFERENCE) {
            val out = colour(a, input[0], input[1], input[2])
            for (i in 0..2) assertEquals(want[i], out[i], 1e-5)
        }
    }

    private companion object {
        val REFERENCE = listOf(
            doubleArrayOf(0.8, 0.6, 0.45) to doubleArrayOf(0.885341, 0.587197, 0.267265),
            doubleArrayOf(0.3, 0.5, 0.85) to doubleArrayOf(0.353711, 0.724277, 0.930573),
            doubleArrayOf(0.1, 0.1, 0.1) to doubleArrayOf(0.0, 0.117815, 0.212212),
            doubleArrayOf(0.95, 0.94, 0.9) to doubleArrayOf(1.0, 0.979859, 0.857109),
        )
    }
}
