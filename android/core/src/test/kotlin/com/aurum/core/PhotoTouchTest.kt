package com.aurum.core

import com.aurum.core.render.OnDevicePixels
import com.aurum.core.render.PixelRenderer
import com.aurum.core.render.TouchRenderer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.tan

class PhotoTouchTest {
    private val source = PixelSize(400, 300)
    private val document = EditDocument(source = SourceAsset("photo-1", source))
    private fun spot(x: Double, y: Double, radius: Double = 0.05) = BrushMask(strokes = listOf(BrushMask.Stroke(listOf(NormalizedPoint(x, y)), radius)))

    @Test fun `touches are carried out in a fixed order and only removals add up`() {
        val doc = document
            .withTouch(PhotoTouch(PhotoTouch.Kind.blur, 0.4))
            .withTouch(PhotoTouch(PhotoTouch.Kind.remove, mask = spot(0.2, 0.2)))
            .withTouch(PhotoTouch(PhotoTouch.Kind.blur, 0.7))
            .withTouch(PhotoTouch(PhotoTouch.Kind.remove, mask = spot(0.8, 0.8)))
        assertEquals(listOf(PhotoTouch.Kind.remove, PhotoTouch.Kind.remove, PhotoTouch.Kind.blur), doc.photoTouches.map { it.kind })
        assertEquals(0.2, doc.photoTouches[0].mask!!.strokes[0].points[0].x, 0.0)
        assertEquals(0.7, doc.touch(PhotoTouch.Kind.blur)!!.amount, 0.0)
        val replaced = doc.withTouch(PhotoTouch(PhotoTouch.Kind.background, background = "ivory"))
        assertNull(replaced.touch(PhotoTouch.Kind.blur))
        assertFalse(doc.isPristine)
        assertEquals(document, doc.withoutTouch(PhotoTouch.Kind.blur).withoutTouch(PhotoTouch.Kind.remove))
    }

    @Test fun `documents without touches read and write as before`() {
        assertFalse(document.encoded().contains("touches"))
        assertNull(EditDocument.decode(document.encoded()).touches)
        val doc = document.withTouch(PhotoTouch(PhotoTouch.Kind.remove, mask = spot(0.25, 0.5)))
        assertTrue(doc.encoded().contains("""{"amount":1,"kind":"remove","mask":{"polygons":[],"strokes":[{"isEraser":false,"points":[{"x":0.25,"y":0.5}],"radius":0.05}]}}"""))
        assertEquals(doc, EditDocument.decode(doc.encoded()))
    }

    @Test fun `levelling turns the horizon flat on the shown photo`() {
        // Rising to the right: tilted 5 degrees counter-clockwise.
        val analysis = SceneAnalysis(horizonDegrees = 5.0)
        val crop = AutoFix.turn(AutoSuggestion.Kind.straighten, true, document, analysis).crop
        val left = CropFrame.sourcePoint(NormalizedPoint(0.0, 0.5), crop, source)
        val right = CropFrame.sourcePoint(NormalizedPoint(1.0, 0.5), crop, source)
        val slope = (left.y - right.y) * source.height / ((right.x - left.x) * source.width)
        assertEquals(tan(Math.toRadians(5.0)), slope, 1e-9)
    }

    @Test fun `a point on the cropped photo is found again before the crop`() {
        val crop = CropSpec(NormalizedRect(0.5, 0.0, 0.5, 0.5), AspectPreset.free)
        assertEquals(NormalizedPoint(0.75, 0.25), CropFrame.sourcePoint(NormalizedPoint(0.5, 0.5), crop, source))
        // One clockwise turn: the shown top right is the photo's top left.
        val turned = CropFrame.sourcePoint(NormalizedPoint(1.0, 0.0), CropSpec(quarterTurns = 1), source)
        assertEquals(0.0, turned.x, 1e-9); assertEquals(0.0, turned.y, 1e-9)
        val mirrored = CropFrame.sourcePoint(NormalizedPoint(0.1, 0.3), CropSpec(flipHorizontal = true), source)
        assertEquals(0.9, mirrored.x, 1e-9)
        assertEquals(0.1 * 200 / 300, CropFrame.sourceLength(0.1, crop, source), 1e-9)
    }

    @Test fun `every suggestion turns on and off again`() {
        val analysis = SceneAnalysis(luminance = 0.3, warmth = 0.2, horizonDegrees = -2.3, contrast = 0.15)
        for (kind in AutoSuggestion.Kind.entries) {
            assertFalse("$kind", AutoFix.isOn(kind, document, analysis))
            val on = AutoFix.turn(kind, true, document, analysis)
            assertTrue("$kind", AutoFix.isOn(kind, on, analysis))
            assertTrue("$kind", AutoFix.turn(kind, false, on, analysis).isPristine)
        }
    }

    @Test fun `colour and tone fixes move the photo the right way`() {
        val px = IntArray(64) { 0xFF7A5A3C.toInt() }
        val before = PixelRenderer.stats(px, 8, 8)
        val analysis = SceneAnalysis(luminance = before.luminance, warmth = before.warmth, contrast = before.contrast)
        val renderer = PixelRenderer(LookCatalog(collections = emptyList(), looks = emptyList()))
        fun after(kind: AutoSuggestion.Kind) = PixelRenderer.stats(renderer.render(AutoFix.turn(kind, true, document, analysis), px, 8, 8), 8, 8)
        assertTrue(after(AutoSuggestion.Kind.balanceColour).warmth in 0.0..before.warmth * 0.75)
        assertTrue(after(AutoSuggestion.Kind.enhance).luminance > before.luminance + 0.03)
    }

    @Test fun `a removal at full size is the one seen on the working copy and leaves the rest alone`() {
        fun photo(w: Int, h: Int, blot: Boolean) = IntArray(w * h) { i ->
            val x = (i % w + 0.5) / w; val y = (i / w + 0.5) / h
            if (blot && abs(x - 0.5) < 0.04 && abs(y - 0.5) < 0.05) 0xFFFF0000.toInt()
            else { val v = 90 + (80 * y).toInt(); 0xFF000000.toInt() or (v shl 16) or (v shl 8) or v }
        }
        val small = photo(200, 150, true)
        val touch = PhotoTouch(PhotoTouch.Kind.remove, mask = spot(0.5, 0.5, 0.1))
        val layer = TouchRenderer.layer(touch, small, 200, 150, emptyList(), null)!!
        val full = photo(800, 600, true)
        TouchRenderer.lay(layer, full, 800, 600)
        val clean = photo(800, 600, false)
        for (i in full.indices) {
            val x = i % 800; val y = i / 800
            if (abs(x - 400) > 90 || abs(y - 300) > 90) assertEquals(clean[i], full[i])
            else assertTrue("$x $y", abs(((full[i] shr 16) and 0xff) - ((clean[i] shr 16) and 0xff)) < 14)
        }
    }

    @Test fun `a softer background keeps the person and needs one`() {
        val w = 60; val h = 40
        val px = IntArray(w * h) { if ((it % w / 3 + it / w / 3) % 2 == 0) -1 else 0xFF000000.toInt() }
        val person = FloatArray(w * h) { if (it % w < 20) 1f else 0f }
        val blur = PhotoTouch(PhotoTouch.Kind.blur, 1.0)
        assertNull(TouchRenderer.layer(blur, px, w, h, emptyList(), null))
        val out = px.copyOf()
        TouchRenderer.lay(TouchRenderer.layer(blur, px, w, h, emptyList(), person)!!, out, w, h)
        assertArrayEquals(OnDevicePixels.portraitBlur(px, w, h, 1.0, person), out)
        assertEquals(px[5], out[5])
    }

    @Test fun `a filled hole is as grainy as the ground around it`() {
        val w = 160; val h = 120
        val random = java.util.Random(7)
        val px = IntArray(w * h) { i ->
            val v = 120 + (random.nextGaussian() * 14).toInt()
            // Something on every side that no single copy could avoid.
            if (i % w < 6 || i / w < 6) -1 else 0xFF000000.toInt() or (v shl 16) or (v shl 8) or v
        }
        val known = FloatArray(w * h) { if (it % w in 40..159 && it / w in 60..99) 0f else 1f }
        val filled = Inpainter.fill(RGBAImageBuffer.fromArgb(px, w, h), FloatArray(w * h) { 1 - known[it] }).toArgb()
        fun roughness(rows: IntRange): Double {
            val v = rows.flatMap { y -> (60..140).map { x -> ((filled[y * w + x] shr 16) and 0xff).toDouble() } }
            return Math.sqrt(v.sumOf { (it - v.average()) * (it - v.average()) } / v.size)
        }
        assertEquals(roughness(20..50), roughness(65..95), 5.0)
    }

    @Test fun `a horizon is only claimed when one line stands out`() {
        val w = 320; val h = 240
        fun sea(slope: Double, second: Double? = null) = IntArray(w * h) { i ->
            val x = i % w - 160; val y = i / w - 120
            val v = if (second != null && y < -50 - x * second) 60 else if (y < -x * slope) 210 else 70
            0xFF000000.toInt() or (v shl 16) or (v shl 8) or v
        }
        assertEquals(3.0, OnDevicePixels.horizonDegrees(sea(tan(Math.toRadians(3.0))), w, h)!!, 0.5)
        assertNull(OnDevicePixels.horizonDegrees(sea(0.0, second = 0.14), w, h))
        assertNull(OnDevicePixels.horizonDegrees(sea(tan(Math.toRadians(13.0))), w, h))
    }
}
