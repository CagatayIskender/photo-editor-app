package com.aurum.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What a saved photo is printed on. Mirrors AurumCore/PrintFinish.swift, measure for measure. */
enum class PrintFinish {
    /** The photo alone. */
    plain,
    /** Warm white paper with a slightly heavier foot. */
    paper,
    /** A card with a deep foot, the picture set a little below its face. */
    instant,
    /** A strip of film: perforations, frame number and the look's name. */
    film,
}

/** A date without a time or a zone: what a camera writes on a photo. */
data class CalendarDay(val year: Int, val month: Int, val day: Int) {
    companion object {
        /** Reads "2024:07:19 18:03:11". Null for blanks and for dates no camera can have written. */
        fun parse(exif: String?): CalendarDay? {
            val parts = exif?.trim()?.substringBefore(' ')?.split(':', '-')?.map { it.toIntOrNull() ?: return null } ?: return null
            if (parts.size != 3) return null
            val (y, m, d) = parts
            return if (y in 1900..9999 && m in 1..12 && d in 1..31) CalendarDay(y, m, d) else null
        }
    }
}

/** The date as it is put on a print. */
data class DateStamp(
    val day: CalendarDay,
    /** "dmy", "mdy" or "ymd". */
    val order: String,
    /** The date in words, in the person's language, for paper and card. */
    val words: String,
) {
    /** The figures a camera burns into the picture: two for each part, and a mark before the year. */
    val figures: String
        get() = order.map { part ->
            when (part) {
                'y' -> "'%02d".format(java.util.Locale.ROOT, day.year % 100)
                'm' -> "%02d".format(java.util.Locale.ROOT, day.month)
                else -> "%02d".format(java.util.Locale.ROOT, day.day)
            }
        }.joinToString(" ")

    companion object {
        /** The order of day, month and year in a date pattern such as "d.MM.y". */
        fun order(pattern: String): String {
            val places = listOf('d' to pattern.indexOf('d'), 'm' to pattern.indexOfAny(charArrayOf('M', 'L')), 'y' to pattern.indexOfAny(charArrayOf('y', 'u')))
            return if (places.any { it.second < 0 }) "ymd" else places.sortedBy { it.second }.map { it.first }.joinToString("")
        }
    }
}

/** What the film strip says about its picture. */
data class FilmFrame(val number: Int, val name: String?)

/** A photo in its finish: where everything goes, in pixels of the finished picture. */
class FinishLayout(
    val width: Int,
    val height: Int,
    /** Where the photo goes, always on whole pixels. */
    val picture: Box,
    /** Drawn before the photo, back to front. */
    val under: List<Mark>,
    /** Drawn on the photo. */
    val over: List<Mark>,
) {
    data class Point(val x: Double, val y: Double)

    data class Box(val x: Double, val y: Double, val width: Double, val height: Double)

    enum class Align { start, center, end }

    /** Colours are 0xAARRGGBB. */
    sealed interface Mark {
        data class Fill(val box: Box, val color: Long, val radius: Double = 0.0) : Mark
        /** A blend from one side of the box to the other. */
        data class Shade(val box: Box, val from: Long, val to: Long, val isVertical: Boolean) : Mark
        /** The tooth of the paper; [scale] is how many pixels one grain covers. */
        data class Grain(val box: Box, val scale: Double) : Mark
        data class Shape(val points: List<Point>, val color: Long) : Mark
        /** Light burnt into the picture: shapes with a glow around them. */
        data class Burn(val shapes: List<List<Point>>, val color: Long, val glow: Long, val radius: Double) : Mark
        /** One line of text. [tracking] is in ems; [isTurned] reads from top to bottom. */
        data class Words(
            val text: String, val fontID: String, val size: Double, val at: Point, val color: Long,
            val tracking: Double = 0.0, val align: Align = Align.center, val isTurned: Boolean = false,
        ) : Mark
    }

    /** The photo's place as fractions of the finished picture. */
    val window: NormalizedRect get() = NormalizedRect(picture.x / width, picture.y / height, picture.width / width, picture.height / height)

    companion object {
        private const val PAPER = 0xFFF6F2E9
        private const val CARD = 0xFFF7F6F2
        private const val BASE = 0xFF261B13
        private const val HOLE = 0xFF0B0807
        private const val AMBER = 0xFFE8A33D

        /** The unit all measures come from: the short side, but never a sliver for a very long photo. */
        private fun unit(width: Int, height: Int): Double = max(min(width, height).toDouble(), max(width, height) * 0.45)

        private class Margins(val left: Int, val top: Int, val right: Int, val bottom: Int)

        private fun margins(finish: PrintFinish, width: Int, height: Int): Margins {
            val s = unit(width, height)
            fun px(part: Double) = (part * s).roundToInt()
            return when (finish) {
                PrintFinish.plain -> Margins(0, 0, 0, 0)
                PrintFinish.paper -> Margins(px(0.06), px(0.06), px(0.06), px(0.085))
                PrintFinish.instant -> Margins(px(0.055), px(0.06), px(0.055), px(0.225))
                PrintFinish.film -> if (width >= height) Margins(px(0.03), px(0.17), px(0.03), px(0.17)) else Margins(px(0.17), px(0.03), px(0.17), px(0.03))
            }
        }

        /** The largest size the photo may have so that the finished picture is at most [longest] pixels. Never larger than the photo. */
        fun pictureSize(finish: PrintFinish, width: Int, height: Int, longest: Int?): PixelSize {
            if (longest == null) return PixelSize(width, height)
            fun total(w: Int, h: Int) = margins(finish, w, h).let { max(w + it.left + it.right, h + it.top + it.bottom) }
            var scale = min(1.0, longest.toDouble() / total(width, height))
            while (true) {
                val w = max(1, (width * scale).roundToInt())
                val h = max(1, (height * scale).roundToInt())
                // Rounding can add a pixel.
                if (total(w, h) <= longest || max(w, h) == 1) return PixelSize(w, h)
                scale *= 1 - 0.5 / longest
            }
        }

        /**
         * Lays out a photo of [width] × [height] pixels. [isCornerTaken] says that the
         * lower right corner holds AURUM's mark, so the date goes to the other side.
         */
        fun of(finish: PrintFinish, width: Int, height: Int, stamp: DateStamp? = null, frame: FilmFrame = FilmFrame(1, null), isCornerTaken: Boolean = false): FinishLayout {
            val m = margins(finish, width, height)
            val s = unit(width, height)
            val w = width + m.left + m.right
            val h = height + m.top + m.bottom
            val all = Box(0.0, 0.0, w.toDouble(), h.toDouble())
            val picture = Box(m.left.toDouble(), m.top.toDouble(), width.toDouble(), height.toDouble())
            val under = mutableListOf<Mark>()
            val over = mutableListOf<Mark>()
            when (finish) {
                PrintFinish.plain -> Unit
                PrintFinish.paper -> {
                    under += Mark.Fill(all, PAPER)
                    under += Mark.Grain(all, s / 900)
                    under += edge(picture, s * 0.0012, 0x2E3A3020)
                    if (stamp != null) {
                        val size = s * 0.026
                        under += Mark.Words(stamp.words, "inter", size, Point(w / 2.0, h - m.bottom / 2.0 + size * 0.36), 0xFF756C5E, tracking = 0.1)
                    }
                }
                PrintFinish.instant -> {
                    under += Mark.Fill(all, CARD)
                    under += Mark.Shade(all, 0x00000000, 0x0C3A2E1C, isVertical = true)
                    under += Mark.Grain(all, s / 900)
                    under += recess(picture, s * 0.009)
                    if (stamp != null) {
                        val size = s * 0.064
                        under += Mark.Words(stamp.words, "cormorant.italic", size, Point(w / 2.0, h - m.bottom * 0.5 + size * 0.24), 0xE6302D38)
                    }
                }
                PrintFinish.film -> under += film(w, h, isLying = width >= height, s = s, frame = frame)
            }
            if (stamp != null && (finish == PrintFinish.plain || finish == PrintFinish.film)) over += burn(stamp.figures, picture, s, atEnd = !isCornerTaken)
            return FinishLayout(w, h, picture, under, over)
        }

        /** A hairline around the picture, outside it. */
        private fun edge(p: Box, t: Double, color: Long) = listOf(
            Mark.Fill(Box(p.x - t, p.y - t, p.width + 2 * t, t), color),
            Mark.Fill(Box(p.x - t, p.y + p.height, p.width + 2 * t, t), color),
            Mark.Fill(Box(p.x - t, p.y, t, p.height), color),
            Mark.Fill(Box(p.x + p.width, p.y, t, p.height), color),
        )

        /** The step from the card's face down to the picture, lit from above. */
        private fun recess(p: Box, t: Double) = listOf(
            Mark.Shade(Box(p.x - t, p.y - t, p.width + 2 * t, t), 0x00000000, 0x4D1E1A14, isVertical = true),
            Mark.Shade(Box(p.x - t, p.y, t, p.height), 0x00000000, 0x331E1A14, isVertical = false),
            Mark.Shade(Box(p.x + p.width, p.y, t, p.height), 0x331E1A14, 0x00000000, isVertical = false),
            Mark.Shade(Box(p.x - t, p.y + p.height, p.width + 2 * t, t), 0x1F1E1A14, 0x00000000, isVertical = true),
        )

        /** Laid out as a strip lying on its side; an upright photo turns the whole strip a quarter to the right. */
        private fun film(w: Int, h: Int, isLying: Boolean, s: Double, frame: FilmFrame): List<Mark> {
            val length = (if (isLying) w else h).toDouble()
            val across = (if (isLying) h else w).toDouble()
            fun point(x: Double, y: Double) = if (isLying) Point(x, y) else Point(across - y, x)
            fun box(x: Double, y: Double, bw: Double, bh: Double) = if (isLying) Box(x, y, bw, bh) else Box(across - y - bh, x, bh, bw)
            fun words(text: String, x: Double, baseline: Double) =
                Mark.Words(text, "inter", s * 0.033, point(x, baseline), AMBER, tracking = 0.12, align = Align.start, isTurned = !isLying)

            val out = mutableListOf<Mark>(Mark.Fill(Box(0.0, 0.0, w.toDouble(), h.toDouble()), BASE))
            val count = max(4, (length / (s * 0.142)).roundToInt())
            val pitch = length / count
            val holeLength = s * 0.06
            val holeAcross = s * 0.08
            for (i in 0 until count) {
                val x = (i + 0.5) * pitch - holeLength / 2
                out += Mark.Fill(box(x, s * 0.06, holeLength, holeAcross), HOLE, radius = s * 0.014)
                out += Mark.Fill(box(x, across - s * 0.06 - holeAcross, holeLength, holeAcross), HOLE, radius = s * 0.014)
            }
            val upper = s * 0.0425
            val lower = across - s * 0.0185
            // The name on one edge, the frame's number on the other, each beside a hole as on a real strip.
            frame.name?.let { out += words(it, pitch * 1.5 - holeLength / 2, upper) }
            for ((place, text) in listOf(0.0 to "${frame.number}", 0.5 to "${frame.number}A")) {
                val x = ((place * count).toInt() + 1.5) * pitch - holeLength / 2
                val r = s * 0.0105
                val y = lower - s * 0.0119
                out += Mark.Shape(listOf(point(x, y - r), point(x + r * 1.7, y), point(x, y + r)), AMBER)
                out += words(text, x + r * 3, lower)
            }
            return out
        }

        /** The camera's date in its lower corner, in seven-bar figures. */
        private fun burn(figures: String, p: Box, s: Double, atEnd: Boolean): Mark {
            val tall = s * 0.036
            val wide = tall * 0.54
            val advance = wide + tall * 0.24
            fun step(c: Char) = when (c) { ' ' -> tall * 0.42; '\'' -> tall * 0.3; else -> advance }
            val total = figures.sumOf(::step) - tall * 0.24
            val margin = s * 0.055
            var x = if (atEnd) p.x + p.width - margin - total else p.x + margin
            val y = p.y + p.height - margin - tall
            val shapes = mutableListOf<List<Point>>()
            for (c in figures) {
                if (c == '\'') shapes += bar(x + tall * 0.12, y, x + tall * 0.12, y + tall * 0.26, tall * 0.135, y, tall)
                else if (c.isDigit()) for (segment in SEGMENTS[c - '0']) {
                    val (x1, y1, x2, y2) = BARS[segment]
                    shapes += bar(x + x1 * wide, y + y1 * tall, x + x2 * wide, y + y2 * tall, tall * 0.135, y, tall)
                }
                x += step(c)
            }
            return Mark.Burn(shapes, color = 0xF5FFA24A, glow = 0xD9FF4B12, radius = tall * 0.3)
        }

        /** A bar with pointed ends, leaning like the figures on a camera back. */
        private fun bar(x1: Double, y1: Double, x2: Double, y2: Double, t: Double, top: Double, tall: Double): List<Point> {
            val r = t / 2
            val g = t * 0.12
            val points = if (y1 == y2) listOf(
                Point(x1 + g, y1), Point(x1 + g + r, y1 - r), Point(x2 - g - r, y1 - r), Point(x2 - g, y1), Point(x2 - g - r, y1 + r), Point(x1 + g + r, y1 + r),
            ) else listOf(
                Point(x1, y1 + g), Point(x1 + r, y1 + g + r), Point(x1 + r, y2 - g - r), Point(x1, y2 - g), Point(x1 - r, y2 - g - r), Point(x1 - r, y1 + g + r),
            )
            return points.map { Point(it.x + (tall - (it.y - top)) * 0.1, it.y) }
        }

        /** Top, upper left, upper right, middle, lower left, lower right, bottom. */
        private val BARS = listOf(
            doubleArrayOf(0.0, 0.0, 1.0, 0.0), doubleArrayOf(0.0, 0.0, 0.0, 0.5), doubleArrayOf(1.0, 0.0, 1.0, 0.5), doubleArrayOf(0.0, 0.5, 1.0, 0.5),
            doubleArrayOf(0.0, 0.5, 0.0, 1.0), doubleArrayOf(1.0, 0.5, 1.0, 1.0), doubleArrayOf(0.0, 1.0, 1.0, 1.0),
        )
        private val SEGMENTS = listOf(
            listOf(0, 1, 2, 4, 5, 6), listOf(2, 5), listOf(0, 2, 3, 4, 6), listOf(0, 2, 3, 5, 6), listOf(1, 2, 3, 5),
            listOf(0, 1, 3, 5, 6), listOf(0, 1, 3, 4, 5, 6), listOf(0, 2, 5), listOf(0, 1, 2, 3, 4, 5, 6), listOf(0, 1, 2, 3, 5, 6),
        )
    }
}

/** The tooth of paper: a small tile of soft noise that repeats without a seam. */
object PaperGrain {
    const val SIDE = 128

    /** How dark each grain is, 0 to [DEPTH], row by row. */
    val tile: IntArray by lazy {
        var state = 0x2545F491
        val raw = IntArray(SIDE * SIDE) {
            state = state xor (state shl 13)
            state = state xor (state ushr 17)
            state = state xor (state shl 5)
            (state ushr 8) and 0xFF
        }
        // Averaged along the row more than down it, as fibres lie.
        IntArray(SIDE * SIDE) { i ->
            val x = i % SIDE
            val y = i / SIDE
            var sum = 0
            for (dy in 0..1) for (dx in 0..2) sum += raw[((y + dy) % SIDE) * SIDE + (x + dx) % SIDE]
            ((sum / 6 - 128) * DEPTH / 64 + DEPTH / 2).coerceIn(0, DEPTH)
        }
    }

    const val DEPTH = 8
}
