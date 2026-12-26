package com.aurum.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TemplatePreviewTest {
    private val template = TemplateDefinition(
        id = "t", name = "T", tagline = "", tier = Tier.free, bpm = 60.0,
        slots = listOf(TemplateSlot(2), TemplateSlot(2, Transition.Slide(0.5)), TemplateSlot(1)),
        intro = BookendEffect("curtain", 2.0),
    )

    @Test fun cutsWhereTheTemplateCuts() {
        val preview = TemplatePreview(template, 2)
        assertEquals(5.0, preview.duration, 1e-9)
        assertEquals(0, preview.frame(0.0).picture)
        assertEquals(0, preview.frame(1.4).picture)
        val sliding = preview.frame(1.75)
        assertEquals(1, sliding.picture)
        assertEquals(0, sliding.outgoing)
        assertEquals(0.5, sliding.progress, 1e-9)
        assertEquals(Transition.Slide(0.5), sliding.transition)
        assertNull(preview.frame(2.5).outgoing)
        assertEquals(0, preview.frame(4.5).picture)
    }

    @Test fun loops() {
        val preview = TemplatePreview(template, 2)
        assertEquals(preview.frame(1.75), preview.frame(1.75 + preview.duration))
    }

    @Test fun everyShippedTemplateDrawsAtEveryMoment() {
        val file = File("../../Content/templates.json")
        for (t in ContentCatalogs.templates(file.readText())) {
            val preview = TemplatePreview(t, 4)
            assertTrue(t.id, preview.duration > 2)
            var time = 0.0
            while (time < preview.duration * 1.5) {
                val f = preview.frame(time)
                assertTrue(t.id, f.picture in 0..3 && f.scale in 1.0..1.09 && f.progress in 0.0..1.0)
                time += 0.05
            }
        }
    }
}
