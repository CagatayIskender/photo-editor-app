package com.aurum.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LookCoversTest {
    private val catalog = TestSupport.shippedCatalog()

    @Test fun everyCollectionHasACoverOfItsOwn() {
        val covers = catalog.collections.map { LookCovers.looks(it.id, catalog) }
        for ((collection, looks) in catalog.collections.zip(covers)) {
            assertTrue(collection.id, looks.isNotEmpty())
            assertTrue(collection.id, looks.all { it.collection == collection.id })
        }
        assertEquals(4, LookCovers.looks("seasons", catalog).size)
        assertEquals(6, LookCovers.sixLooks(catalog).toSet().size)
    }

    @Test fun aCollectionWithoutAChoiceShowsItsFirstLook() {
        val look = catalog.looks.first().copy(id = "new.one", collection = "new")
        val wider = catalog.copy(collections = catalog.collections + LookCollection("new", "New", ""), looks = catalog.looks + look)
        assertEquals(listOf("new.one"), LookCovers.looks("new", wider).map { it.id })
    }

    /** A grey photo with a patch of detail at [left], [top]. */
    private fun photo(width: Int, height: Int, left: Int, top: Int): FloatArray {
        val lab = FloatArray(width * height * 3)
        for (y in 0 until height) for (x in 0 until width) {
            val inPatch = x in left until left + 8 && y in top until top + 8
            lab[(y * width + x) * 3] = if (inPatch && (x + y) % 3 == 0) 90f else 50f
        }
        return lab
    }

    @Test fun theWindowFollowsTheSubject() {
        val right = LookCovers.window(photo(60, 40, 48, 16), 60, 40, LookCovers.ASPECT)
        assertTrue("$right", right.x + 27.0 / 60 >= 56.0 / 60 - 0.02 && right.y == 0.0)
        val left = LookCovers.window(photo(60, 40, 4, 16), 60, 40, LookCovers.ASPECT)
        assertTrue("$left", left.x <= 4.0 / 60 && left.y == 0.0)
        val low = LookCovers.window(photo(30, 60, 10, 50), 30, 60, LookCovers.ASPECT)
        assertTrue("$low", low.y >= 12.0 / 60 && low.x == 0.0)
    }

    @Test fun aPlainPhotoIsShownFromItsMiddle() {
        val flat = FloatArray(60 * 40 * 3) { 50f }
        assertEquals(17.0 / 60, LookCovers.window(flat, 60, 40, LookCovers.ASPECT).x, 0.02)
        assertEquals(NormalizedPoint(0.0, 0.0), LookCovers.window(FloatArray(40 * 60 * 3), 40, 60, LookCovers.ASPECT))
    }
}

class ScrollTickerTest {
    @Test fun aSlowFingerFeelsEveryStepOnce() {
        val ticker = ScrollTicker()
        ticker.start(0)
        val felt = (0..50).count { ticker.moved(it / 10, it * 20L) }
        assertEquals(5, felt)
    }

    @Test fun aFastThrowNeverBuzzes() {
        val ticker = ScrollTicker()
        ticker.start(0)
        // Two hundred steps in a second.
        val felt = (1..200).count { ticker.moved(it, it * 5L) }
        assertTrue("$felt", felt in 10..19)
    }

    @Test fun nothingIsFeltUntilTheScrollMoves() {
        val ticker = ScrollTicker()
        assertFalse(ticker.moved(3, 0))
        ticker.start(7)
        assertFalse(ticker.moved(7, 100))
        assertTrue(ticker.moved(6, 200))
    }
}
