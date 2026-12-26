package com.aurum.app.imaging

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.aurum.app.R
import com.aurum.core.MonthlySheet
import kotlin.math.roundToInt

/** Draws the month's print: the same picture on screen and in the shared file. */
class MonthlySheetPainter(context: Context, private val brandName: String) {
    /** The words around the frames, already in the user's language. */
    data class Text(val title: String, val line: String)

    private val display = font(context, R.font.playfair_display_medium)
    private val italic = font(context, R.font.playfair_display_italic)
    private val text = font(context, R.font.inter_medium)

    private fun font(context: Context, id: Int): Typeface =
        runCatching { ResourcesCompat.getFont(context, id) }.getOrNull() ?: Typeface.SERIF

    /** The sheet's height for a given width. */
    fun height(sheet: MonthlySheet, width: Float): Float {
        val unit = width / DESIGN_WIDTH
        return (TOP + FOOT) * unit + gridHeight(sheet) * (width - 2 * MARGIN * unit)
    }

    private fun gridHeight(sheet: MonthlySheet): Float = slots(sheet).maxOf { it.y + it.height }.toFloat()

    private fun slots(sheet: MonthlySheet) = MonthlySheet.slots(sheet.frames.size, GAP / (DESIGN_WIDTH - 2 * MARGIN))

    /**
     * Draws at the canvas origin. [pictures] match the sheet's frames; a
     * missing one stays a pale rectangle. [developed] is how far each frame
     * has come up, 0 to 1.
     */
    fun draw(canvas: Canvas, sheet: MonthlySheet, text: Text, pictures: List<Bitmap?>, width: Float, developed: (Int) -> Float = { 1f }) {
        val unit = width / DESIGN_WIDTH
        val margin = MARGIN * unit
        val inner = width - 2 * margin
        canvas.drawRect(0f, 0f, width, height(sheet, width), Paint().apply { color = PAPER })

        val brand = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = this@MonthlySheetPainter.text
            textSize = 11 * unit
            letterSpacing = 0.14f
            color = BRONZE
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText(brandName, width - margin, TITLE_BASELINE * unit, brand)
        val title = type(display, 34 * unit, inner - brand.measureText(brandName) - 12 * unit, text.title)
        canvas.drawText(text.title, margin, TITLE_BASELINE * unit, title)

        val picture = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val blank = Paint().apply { color = BLANK }
        slots(sheet).forEachIndexed { i, slot ->
            val left = margin + slot.x.toFloat() * inner
            val top = TOP * unit + slot.y.toFloat() * inner
            val place = RectF(left, top, left + slot.width.toFloat() * inner, top + slot.height.toFloat() * inner)
            canvas.drawRect(place, blank)
            val amount = developed(i).coerceIn(0f, 1f)
            val bitmap = pictures.getOrNull(i)
            if (bitmap != null && amount > 0f) {
                picture.alpha = ((0.2f + amount).coerceAtMost(1f) * 255).roundToInt()
                picture.colorFilter = if (amount < 1f) developing(amount) else null
                canvas.drawBitmap(bitmap, crop(bitmap, place), place, picture)
            }
        }

        val foot = height(sheet, width) - LINE_FROM_BOTTOM * unit
        canvas.drawText(text.line, margin, foot, type(italic, 21 * unit, inner, text.line))
    }

    /** The finished sheet for sharing. */
    fun render(sheet: MonthlySheet, text: Text, pictures: List<Bitmap?>, width: Int = SHARE_WIDTH): Bitmap {
        val out = Bitmap.createBitmap(width, height(sheet, width.toFloat()).roundToInt(), Bitmap.Config.ARGB_8888)
        draw(Canvas(out), sheet, text, pictures, width.toFloat())
        return out
    }

    /** Type at [size], made smaller only when the line would not fit. */
    private fun type(face: Typeface, size: Float, room: Float, line: String) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = face
        color = INK
        textSize = size
        val wide = measureText(line)
        if (wide > room) textSize = size * room / wide
    }

    /** The largest centred part of the picture with the frame's shape. */
    private fun crop(bitmap: Bitmap, place: RectF): Rect {
        val shape = place.width() / place.height()
        val w = minOf(bitmap.width.toFloat(), bitmap.height * shape)
        val h = w / shape
        val left = ((bitmap.width - w) / 2).roundToInt()
        val top = ((bitmap.height - h) / 2).roundToInt()
        return Rect(left, top, left + w.roundToInt(), top + h.roundToInt())
    }

    private fun developing(amount: Float) = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(amount) })

    private companion object {
        const val DESIGN_WIDTH = 353f
        const val MARGIN = 20f
        const val GAP = 6.0
        const val TITLE_BASELINE = 47f
        const val TOP = 68f
        const val FOOT = 60f
        const val LINE_FROM_BOTTOM = 25f
        const val SHARE_WIDTH = 1440
        const val PAPER = 0xFFF4EFE6.toInt()
        const val INK = 0xFF1A1918.toInt()
        const val BRONZE = 0xFF7A5C22.toInt()
        const val BLANK = 0xFFE4DCCE.toInt()
    }
}
