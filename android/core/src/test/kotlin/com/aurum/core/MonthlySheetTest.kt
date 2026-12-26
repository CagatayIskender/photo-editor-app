package com.aurum.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

class MonthlySheetTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val december = YearMonth.of(2026, 12)

    private fun print(day: Int, look: String? = null, document: UUID? = UUID.randomUUID(), kind: String = PrintRecord.PHOTO, hour: Int = 12) = PrintRecord(
        createdAt = LocalDate.of(2026, 12, day).atTime(hour, 0).atZone(zone).toInstant(),
        kind = kind, documentID = document, lookID = look, width = 1000, height = 1250,
    )

    @Test fun nothingPrintedMeansNoSheet() {
        assertNull(MonthlySheet.of(emptyList(), december, zone))
        assertNull(MonthlySheet.of(listOf(print(3, kind = PrintRecord.VIDEO)), december, zone))
        assertNull(MonthlySheet.of(listOf(print(3)), YearMonth.of(2026, 11), zone))
    }

    @Test fun monthsFollowTheLocalClock() {
        // 22:30 on 30 November in UTC is already December in Istanbul.
        val late = print(1).copy(createdAt = Instant.parse("2026-11-30T22:30:00Z"))
        assertEquals(1, MonthlySheet.of(listOf(late), december, zone)?.count)
        assertNull(MonthlySheet.of(listOf(late), december, ZoneId.of("UTC")))
    }

    @Test fun aFullMonthIsSpreadOverNineFrames() {
        val prints = (1..28).map { print(it) }
        val sheet = MonthlySheet.of(prints.shuffled(), december, zone)!!
        assertEquals(28, sheet.count)
        assertEquals(9, sheet.frames.toSet().size)
        assertEquals(prints.first(), sheet.frames.first())
        assertEquals(prints.last(), sheet.frames.last())
        assertEquals(sheet.frames.sortedBy { it.createdAt }, sheet.frames)
    }

    @Test fun repeatsOfOneEditOnlyFillEmptyPlaces() {
        val same = UUID.randomUUID()
        val repeats = (1..9).map { print(it, document = same) }
        val others = (10..14).map { print(it) }
        val sheet = MonthlySheet.of(repeats + others, december, zone)!!
        assertEquals(9, sheet.frames.size)
        assertTrue(sheet.frames.containsAll(others))
        val plenty = (10..20).map { print(it) }
        assertEquals(1, MonthlySheet.of(repeats + plenty, december, zone)!!.frames.count { it.documentID == same })
    }

    @Test fun topLookNeedsTwoUsesAndTiesGoToTheLatest() {
        assertNull(MonthlySheet.of(listOf(print(1, "a"), print(2, "b")), december, zone)!!.topLookID)
        assertEquals("b", MonthlySheet.of(listOf(print(1, "a"), print(2, "b"), print(3, "a"), print(4, "b")), december, zone)!!.topLookID)
    }

    @Test fun noCountLeavesAHole() {
        for (n in 1..9) {
            assertEquals(n, MonthlySheet.rows(n).sum())
            val slots = MonthlySheet.slots(n, 0.02)
            assertEquals(n, slots.size)
            slots.groupBy { it.y }.values.forEach { row -> assertEquals(1.0, row.maxOf { it.x + it.width }, 1e-9) }
        }
    }

    @Test fun theOfferRunsFromTheLastDayIntoTheNextMonth() {
        assertNull(MonthlySheet.offered(LocalDate.of(2026, 12, 30)))
        assertEquals(december, MonthlySheet.offered(LocalDate.of(2026, 12, 31)))
        assertEquals(december, MonthlySheet.offered(LocalDate.of(2027, 1, 10)))
        assertNull(MonthlySheet.offered(LocalDate.of(2027, 1, 11)))
        assertFalse(MonthlySheet.isReady(december, LocalDate.of(2026, 12, 30)))
    }
}
