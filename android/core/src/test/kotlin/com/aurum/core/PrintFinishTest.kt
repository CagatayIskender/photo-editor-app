package com.aurum.core

import com.aurum.core.FinishLayout.Mark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same numbers as PrintFinishTests.swift. */
class PrintFinishTest {
    private val stamp = DateStamp(CalendarDay(2026, 7, 9), "dmy", "9 July 2026")
    private val shapes = listOf(3000 to 4000, 4000 to 3000, 3000 to 3000, 6000 to 1500, 37 to 41)

    @Test fun plainWithoutADateIsThePhotoAlone() {
        val l = FinishLayout.of(PrintFinish.plain, 3000, 4000)
        assertEquals(3000 to 4000, l.width to l.height)
        assertEquals(NormalizedRect.full, l.window)
        assertTrue(l.under.isEmpty() && l.over.isEmpty())
    }

    @Test fun sizes() {
        fun size(f: PrintFinish, w: Int, h: Int) = FinishLayout.of(f, w, h).let { listOf(it.width, it.height, it.picture.x.toInt(), it.picture.y.toInt()) }
        assertEquals(listOf(3360, 4435, 180, 180), size(PrintFinish.paper, 3000, 4000))
        assertEquals(listOf(4330, 3855, 165, 180), size(PrintFinish.instant, 4000, 3000))
        assertEquals(listOf(4020, 4180, 510, 90), size(PrintFinish.film, 3000, 4000))
        assertEquals(listOf(4180, 4020, 90, 510), size(PrintFinish.film, 4000, 3000))
        assertEquals(listOf(6324, 1892, 162, 162), size(PrintFinish.paper, 6000, 1500))
    }

    @Test fun everythingStaysInsideThePicture() {
        for (finish in PrintFinish.entries) for ((w, h) in shapes) {
            val l = FinishLayout.of(finish, w, h, stamp, FilmFrame(12, "Linen"))
            fun check(x: Double, y: Double) = assertTrue("$finish ${w}x$h $x,$y", x >= -0.01 && y >= -0.01 && x <= l.width + 0.01 && y <= l.height + 0.01)
            fun check(b: FinishLayout.Box) { check(b.x, b.y); check(b.x + b.width, b.y + b.height) }
            for (mark in l.under + l.over) when (mark) {
                is Mark.Fill -> check(mark.box)
                is Mark.Shade -> check(mark.box)
                is Mark.Grain -> check(mark.box)
                is Mark.Shape -> mark.points.forEach { check(it.x, it.y) }
                is Mark.Burn -> mark.shapes.flatten().forEach { check(it.x, it.y) }
                is Mark.Words -> check(mark.at.x, mark.at.y)
            }
        }
    }

    @Test fun theWholePrintKeepsWithinTheLimit() {
        for (finish in PrintFinish.entries) for ((w, h) in shapes) {
            val p = FinishLayout.pictureSize(finish, w, h, 2048)
            val l = FinishLayout.of(finish, p.width, p.height)
            assertTrue(maxOf(l.width, l.height) <= 2048)
            if (maxOf(w, h) > 2048) assertTrue(maxOf(l.width, l.height) >= 2045) else assertEquals(PixelSize(w, h), p)
        }
        assertEquals(PixelSize(1265, 1687), FinishLayout.pictureSize(PrintFinish.instant, 3000, 4000, 2048))
        assertEquals(PixelSize(3000, 4000), FinishLayout.pictureSize(PrintFinish.film, 3000, 4000, null))
    }

    @Test fun theDateIsBurntIntoThePictureAndLeavesTheMarkItsCorner() {
        fun reach(taken: Boolean): Pair<Double, Double> {
            val burn = FinishLayout.of(PrintFinish.plain, 1000, 1000, stamp, isCornerTaken = taken).over.single() as Mark.Burn
            assertEquals(33, burn.shapes.size)
            val xs = burn.shapes.flatten().map { it.x }
            return xs.min() to xs.max()
        }
        val right = reach(false)
        assertEquals(741.991, right.first, 0.01)
        assertEquals(948.929, right.second, 0.01)
        assertTrue(reach(true).second < 300)
    }

    @Test fun paperAndCardCarryTheDateInWords() {
        for (finish in listOf(PrintFinish.paper, PrintFinish.instant)) {
            val l = FinishLayout.of(finish, 1000, 1000, stamp)
            assertTrue(l.over.isEmpty())
            val words = l.under.filterIsInstance<Mark.Words>().single()
            assertEquals("9 July 2026", words.text)
            assertTrue(words.at.y > 1000)
        }
    }

    @Test fun figures() {
        assertEquals("09 07 '26", stamp.figures)
        assertEquals("07 09 '26", stamp.copy(order = "mdy").figures)
        assertEquals("'26 07 09", stamp.copy(order = "ymd").figures)
    }

    @Test fun orderFollowsThePattern() {
        assertEquals("dmy", DateStamp.order("dd.MM.y"))
        assertEquals("mdy", DateStamp.order("M/d/y"))
        assertEquals("ymd", DateStamp.order("y年M月d日"))
        assertEquals("ymd", DateStamp.order(""))
    }

    @Test fun readsTheCamerasDate() {
        assertEquals(CalendarDay(2024, 7, 19), CalendarDay.parse("2024:07:19 18:03:11"))
        for (bad in listOf(null, "", "0000:00:00 00:00:00", "    :  :     :  :  ", "2024:13:01", "2024")) assertNull(CalendarDay.parse(bad))
    }

    @Test fun grain() {
        assertEquals(128 * 128, PaperGrain.tile.size)
        assertEquals(64348, PaperGrain.tile.sum())
    }
}
