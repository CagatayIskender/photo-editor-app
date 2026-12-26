package com.aurum.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CropFrameTest {
    private val source = PixelSize(4000, 3000)
    private fun assertRect(e: NormalizedRect, a: NormalizedRect) {
        assertEquals(e.x, a.x, 1e-9); assertEquals(e.y, a.y, 1e-9)
        assertEquals(e.width, a.width, 1e-9); assertEquals(e.height, a.height, 1e-9)
    }

    @Test fun `a frame survives the trip to the screen and back in every orientation`() {
        val rect = NormalizedRect(0.1, 0.2, 0.3, 0.4)
        for (turns in 0..3) for (h in listOf(false, true)) for (v in listOf(false, true)) {
            val crop = CropSpec(rect, AspectPreset.free, turns, 0.0, h, v)
            assertRect(rect, CropFrame.placing(CropFrame.shown(crop), crop).rect)
        }
    }

    @Test fun `one clockwise turn takes the top left corner to the top right`() {
        val crop = CropSpec(NormalizedRect(0.0, 0.0, 0.25, 0.5), AspectPreset.free, 1)
        assertRect(NormalizedRect(0.5, 0.0, 0.5, 0.25), CropFrame.shown(crop))
    }

    @Test fun `a free corner moves both sides and stops at the photo`() {
        val f = NormalizedRect(0.2, 0.2, 0.5, 0.5)
        assertRect(NormalizedRect(0.1, 0.3, 0.6, 0.4), CropFrame.resized(f, CropHandle.topLeft, -0.1, 0.1, null, 4 / 3.0))
        assertRect(NormalizedRect(0.2, 0.2, 0.8, 0.8), CropFrame.resized(f, CropHandle.bottomRight, 5.0, 5.0, null, 4 / 3.0))
        assertRect(NormalizedRect(0.6, 0.6, 0.1, 0.1), CropFrame.resized(f, CropHandle.topLeft, 5.0, 5.0, null, 4 / 3.0))
        assertRect(NormalizedRect(0.2, 0.2, 0.7, 0.5), CropFrame.resized(f, CropHandle.right, 0.2, 0.9, null, 4 / 3.0))
    }

    @Test fun `a locked corner keeps its shape and the opposite corner`() {
        val crop = CropSpec().withAspect(AspectPreset.square, source)
        assertRect(NormalizedRect(0.125, 0.0, 0.75, 1.0), crop.rect)
        val lock = CropFrame.lock(crop, source)!!
        for (handle in CropHandle.entries.filter { it.isCorner }) for (d in listOf(-0.7, -0.2, 0.05, 0.3, 2.0)) {
            val f = CropFrame.resized(crop.rect, handle, d, d / 2, lock, 4 / 3.0)
            assertEquals(lock, f.width / f.height, 1e-9)
            assertTrue(f.x >= -1e-9 && f.y >= -1e-9 && f.x + f.width <= 1 + 1e-9 && f.y + f.height <= 1 + 1e-9)
            assertTrue(f.width >= 0.1 - 1e-9 && f.height >= 0.1 - 1e-9)
            if (handle.horizontal > 0) assertEquals(0.125, f.x, 1e-9) else assertEquals(0.875, f.x + f.width, 1e-9)
        }
    }

    @Test fun `moving and pinching keep the frame on the photo`() {
        val f = NormalizedRect(0.2, 0.2, 0.5, 0.25)
        assertRect(NormalizedRect(0.5, 0.0, 0.5, 0.25), CropFrame.moved(f, 9.0, -9.0))
        assertRect(NormalizedRect(0.0, 0.075, 1.0, 0.5), CropFrame.scaled(f, 9.0))
        assertRect(NormalizedRect(0.35, 0.275, 0.2, 0.1), CropFrame.scaled(f, 0.01))
        assertEquals(2, CropFrame.sidesAtEdge(CropFrame.moved(f, 9.0, -9.0)))
    }

    @Test fun `shapes describe the picture that comes out, also on a turned photo`() {
        for (aspect in AspectPreset.entries.filter { it.ratio != null }) {
            var crop = CropSpec().withAspect(aspect, source)
            repeat(4) {
                val out = crop.outputSize(source)
                assertEquals(aspect.ratio!!, out.aspectRatio, 0.002)
                crop = crop.turned(source)
            }
        }
        val turned = CropSpec(quarterTurns = 1).withAspect(AspectPreset.story, source).outputSize(source)
        assertEquals(PixelSize(2250, 4000), turned)
    }

    @Test fun `unturned shapes match the crops already in saved edits`() {
        for (aspect in AspectPreset.entries) assertRect(CropSpec.centred(aspect, source).rect, CropSpec().withAspect(aspect, source).rect)
    }

    @Test fun `free keeps the frame and holds nothing`() {
        val crop = CropSpec().withAspect(AspectPreset.square, source).withAspect(AspectPreset.free, source)
        assertRect(NormalizedRect(0.125, 0.0, 0.75, 1.0), crop.rect)
        assertNull(CropFrame.lock(crop, source))
    }

    @Test fun `mirroring follows the screen`() {
        assertTrue(CropSpec().mirrored().flipHorizontal)
        assertTrue(CropSpec(quarterTurns = 1).mirrored().flipVertical)
    }
}
