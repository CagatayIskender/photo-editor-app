package com.aurum.core

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID
import kotlin.math.roundToInt

/** The finished pictures of one month, laid out as a single print of up to nine frames. */
data class MonthlySheet(
    val month: YearMonth,
    /** Every photo printed that month, also those that did not fit. */
    val count: Int,
    /** The look used most; null when no look was used twice. */
    val topLookID: String?,
    /** Oldest first. */
    val frames: List<PrintRecord>,
) {
    /** A frame's place, in widths of the picture area. */
    data class Slot(val x: Double, val y: Double, val width: Double, val height: Double)

    companion object {
        const val MAX_FRAMES = 9
        /** How long the Salon offers last month's print. */
        const val OFFER_DAYS = 10

        /** The month's print, or null when nothing was printed. */
        fun of(prints: List<PrintRecord>, month: YearMonth, zone: ZoneId): MonthlySheet? {
            val all = prints
                .filter { it.kind != PrintRecord.VIDEO && YearMonth.from(it.createdAt.atZone(zone)) == month }
                .sortedBy { it.createdAt }
            if (all.isEmpty()) return null
            return MonthlySheet(month, all.size, topLook(all), choose(all))
        }

        /** A month is ready on its last day. */
        fun isReady(month: YearMonth, today: LocalDate): Boolean = !today.isBefore(month.atEndOfMonth())

        /** The month whose print the Salon should offer today, whether or not anything was printed in it. */
        fun offered(today: LocalDate): YearMonth? {
            val month = YearMonth.from(today)
            return when {
                isReady(month, today) -> month
                today.dayOfMonth <= OFFER_DAYS -> month.minusMonths(1)
                else -> null
            }
        }

        /** How many frames sit in each row, so that no count leaves a hole. */
        fun rows(count: Int): List<Int> = when (count) {
            0 -> emptyList()
            1, 2 -> listOf(count)
            3 -> listOf(1, 2)
            4 -> listOf(2, 2)
            5 -> listOf(2, 3)
            6 -> listOf(3, 3)
            7 -> listOf(1, 3, 3)
            8 -> listOf(2, 3, 3)
            else -> listOf(3, 3, 3)
        }

        /** Places [count] frames in rows of upright 4:5 pictures. A lone frame above others lies on its side. */
        fun slots(count: Int, gap: Double): List<Slot> {
            val out = mutableListOf<Slot>()
            var y = 0.0
            val rows = rows(count)
            for (n in rows) {
                val width = (1.0 - gap * (n - 1)) / n
                val height = if (n == 1 && rows.size > 1) width * 0.8 else width * 1.25
                repeat(n) { i -> out += Slot(i * (width + gap), y, width, height) }
                y += height + gap
            }
            return out
        }

        private fun topLook(prints: List<PrintRecord>): String? {
            val uses = prints.filter { it.lookID != null }.groupBy { it.lookID!! }
            // A tie goes to the look used last.
            return uses.entries.filter { it.value.size > 1 }
                .maxWithOrNull(compareBy({ it.value.size }, { it.value.last().createdAt }))?.key
        }

        /**
         * One frame per edit where there are enough, spread over the month.
         * Further prints of the same edit only fill empty places.
         */
        private fun choose(prints: List<PrintRecord>): List<PrintRecord> {
            val seen = mutableSetOf<UUID>()
            val (first, repeats) = prints.asReversed().partition { it.documentID == null || seen.add(it.documentID) }
            val distinct = first.asReversed()
            if (distinct.size > MAX_FRAMES) {
                val step = (distinct.size - 1) / (MAX_FRAMES - 1).toDouble()
                return List(MAX_FRAMES) { distinct[(it * step).roundToInt()] }
            }
            return (distinct + repeats.take(MAX_FRAMES - distinct.size)).sortedBy { it.createdAt }
        }
    }
}
