package com.aurum.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AtelierDraftTest {
    private fun photo(name: String) = SourceAsset(name, PixelSize(1200, 1500))

    @Test fun reopensExactlyAsLeft() {
        val salon = CollageLayout.layout("collage.salon")!!
        val collage = CollageProject.of(
            salon, listOf(CollageProject.Cell.of(photo("a"), 1.7, NormalizedPoint(0.3, 0.6)), null, CollageProject.Cell.of(photo("b"))),
            spacing = 0.03, cornerRadius = 0.05, backgroundHex = "#F4EFE6",
        )
        for (draft in listOf(
            AtelierDraft(collage = collage),
            AtelierDraft(carousel = CarouselCut(photo("w"), 5, AspectPreset.square, 0.2)),
            AtelierDraft(depthMotion = DepthScene(photo("d"), DepthMotionPreset.swing, 0.85)),
        )) assertEquals(draft, AtelierDraft.decode(draft.encoded()))
    }

    @Test fun workFromALaterVersionIsRefused() {
        assertThrows(Exception::class.java) { AtelierDraft.decode("""{"id":"2B0F9E0C-8B0B-4C39-9C57-0B4B8C1C6B11","modifiedAt":"2026-12-26T10:00:00Z","poster":{}}""") }
    }

    @Test fun aCollageGoesOnWithoutAMissingPhoto() {
        val duet = CollageLayout.layout("collage.duet")!!
        val draft = AtelierDraft(collage = CollageProject.of(duet, listOf(CollageProject.Cell.of(photo("a")), CollageProject.Cell.of(photo("b")))))
        val left = draft.without(setOf("a"))!!.collage!!
        assertEquals(listOf(null, "b"), left.cells.map { it?.source?.localIdentifier })
        assertNull(draft.without(setOf("a", "b")))
        assertSame(draft, draft.without(setOf("z")))
        assertNull(AtelierDraft(carousel = CarouselCut(photo("w"))).without(setOf("w")))
    }

    @Test fun theStripSlidesAlongTheFreeSide() {
        // Three portrait panels are 2.4 wide by 1 high: narrower than a 3:1 photo, so the strip moves sideways.
        val left = Carousel.panels(3.0, 3, 0.8, position = 0.0)
        val right = Carousel.panels(3.0, 3, 0.8, position = 1.0)
        assertEquals(0.0, left.first().x, 1e-9)
        assertEquals(1.0, right.last().let { it.x + it.width }, 1e-9)
        assertEquals(1.0, left.first().height, 1e-9)
        // A 1:1 photo leaves room above and below instead.
        val top = Carousel.panels(1.0, 3, 0.8, position = 0.0)
        val bottom = Carousel.panels(1.0, 3, 0.8, position = 1.0)
        assertEquals(0.0, top.first().y, 1e-9)
        assertEquals(1.0, bottom.first().let { it.y + it.height }, 1e-9)
        // The middle is where it always was, and neighbours still touch.
        val middle = Carousel.panels(3.0, 3, 0.8)
        assertEquals(middle, Carousel.panels(3.0, 3, 0.8, position = 0.5))
        assertTrue(middle.zipWithNext().all { (a, b) -> a.x + a.width == b.x || kotlin.math.abs(a.x + a.width - b.x) < 1e-12 })
    }

    @Test fun recoveryKeepsEmptyCellsAndTransforms() {
        val layout = CollageLayout.layout("collage.salon")!!
        val kept = CollageProject.Cell.of(photo("b"), 1.7, NormalizedPoint(0.3, 0.6))
        val collage = CollageProject.of(layout, listOf(CollageProject.Cell.of(photo("a")), null, kept), spacing = 0.03)
        val original = AtelierDraft(collage = collage)
        val bytes = original.encoded()
        val partial = original.recovery(setOf("a")) as DraftRecovery.Partial<AtelierDraft>
        assertEquals(1, partial.missingCount)
        assertNull(partial.saveCopy { false })
        val copy = partial.saveCopy { true }!!
        assertNotEquals(original.id, copy.id)
        assertEquals(collage.copy(cells = listOf(null, null, kept)), copy.collage)
        assertEquals(copy, AtelierDraft.decode(copy.encoded()))
        assertEquals(bytes, original.encoded())
        for (draft in listOf(original, AtelierDraft(carousel = CarouselCut(photo("a"))), AtelierDraft(depthMotion = DepthScene(photo("b"))))) {
            assertSame(DraftRecovery.Unavailable, draft.recovery(draft.mediaIdentifiers))
            assertSame(draft, (draft.recovery(emptySet()) as DraftRecovery.Complete<AtelierDraft>).draft)
        }
    }
}
