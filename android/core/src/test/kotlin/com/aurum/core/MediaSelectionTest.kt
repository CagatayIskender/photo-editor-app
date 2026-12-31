package com.aurum.core

import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSelectionTest {
    @Test fun cancellationAndAnUnreadableSelectionAreDifferent() {
        val cancelled = MediaSelection.read(emptyList<Int>()) { it }
        assertTrue(cancelled.cancelled)
        assertFalse(cancelled.unreadable)
        val missing = MediaSelection.read<Int, Int>(listOf(1, 2)) { null }
        assertFalse(missing.cancelled)
        assertTrue(missing.unreadable)
        assertEquals(2, missing.skipped)
    }

    @Test fun keepsOrderAndCountsOnlyFailedReads() {
        val picked = listOf(3, 1, 2, 4)
        assertEquals(0, MediaSelection.read(picked) { it }.skipped)
        assertEquals(1, MediaSelection.read(picked) { it.takeUnless { n -> n == 1 } }.skipped)
        val partial = MediaSelection.read(picked) {
            when (it) {
                1 -> throw SecurityException()
                2 -> null
                else -> it
            }
        }
        assertEquals(listOf(3, 4), partial.items)
        assertEquals(2, partial.skipped)
        assertFalse(partial.unreadable)
    }

    @Test(expected = CancellationException::class)
    fun cancelledReadDoesNotBecomeASkippedItem() {
        MediaSelection.read<Int, Int>(listOf(1)) { throw CancellationException() }
    }
}
