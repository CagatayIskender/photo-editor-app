package com.aurum.app.imaging

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import com.aurum.core.FinishLayout
import com.aurum.core.FinishLayout.Mark
import com.aurum.core.NormalizedRect
import com.aurum.core.PaperGrain

/** A photo in its finish, and where in it the photo itself is. */
class FinishedPicture(val bitmap: Bitmap, val window: NormalizedRect)

/** Draws a [FinishLayout]. The preview and the saved file both come from here, so they agree. */
class FinishPainter(private val fonts: OverlayPainter) {

    /** The finished picture as a new bitmap; [photo] must have the size the layout was made for. */
    fun finish(photo: Bitmap, layout: FinishLayout): Bitmap {
        val out = Bitmap.createBitmap(layout.width, layout.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        for (mark in layout.under) draw(canvas, mark)
        canvas.drawBitmap(photo, layout.picture.x.toFloat(), layout.picture.y.toFloat(), null)
        for (mark in layout.over) draw(canvas, mark)
        return out
    }

    private fun draw(canvas: Canvas, mark: Mark) {
        when (mark) {
            is Mark.Fill -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = mark.color.toInt() }
                val r = mark.radius.toFloat()
                if (r > 0) canvas.drawRoundRect(mark.box.rect(), r, r, paint) else canvas.drawRect(mark.box.rect(), paint)
            }
            is Mark.Shade -> {
                val box = mark.box.rect()
                canvas.drawRect(box, Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
                    shader = LinearGradient(
                        box.left, box.top, if (mark.isVertical) box.left else box.right, if (mark.isVertical) box.bottom else box.top,
                        mark.from.toInt(), mark.to.toInt(), Shader.TileMode.CLAMP,
                    )
                })
            }
            is Mark.Grain -> canvas.drawRect(mark.box.rect(), Paint(Paint.FILTER_BITMAP_FLAG).apply {
                shader = BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
                    setLocalMatrix(Matrix().apply { setScale(mark.scale.toFloat(), mark.scale.toFloat()) })
                }
            })
            is Mark.Shape -> canvas.drawPath(path(mark.points), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = mark.color.toInt() })
            is Mark.Burn -> {
                val all = Path()
                for (shape in mark.shapes) all.addPath(path(shape))
                canvas.drawPath(all, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = mark.glow.toInt()
                    maskFilter = BlurMaskFilter(mark.radius.toFloat().coerceAtLeast(0.1f), BlurMaskFilter.Blur.NORMAL)
                })
                canvas.drawPath(all, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = mark.color.toInt() })
            }
            is Mark.Words -> {
                val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = fonts.typefaceFor(mark.fontID)
                    textSize = mark.size.toFloat()
                    letterSpacing = mark.tracking.toFloat()
                    color = mark.color.toInt()
                    textAlign = when (mark.align) {
                        FinishLayout.Align.start -> Paint.Align.LEFT
                        FinishLayout.Align.center -> Paint.Align.CENTER
                        FinishLayout.Align.end -> Paint.Align.RIGHT
                    }
                }
                canvas.save()
                canvas.translate(mark.at.x.toFloat(), mark.at.y.toFloat())
                if (mark.isTurned) canvas.rotate(90f)
                canvas.drawText(mark.text, 0f, 0f, paint)
                canvas.restore()
            }
        }
    }

    private fun path(points: List<FinishLayout.Point>) = Path().apply {
        points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x.toFloat(), p.y.toFloat()) else lineTo(p.x.toFloat(), p.y.toFloat()) }
        close()
    }

    private fun FinishLayout.Box.rect() = RectF(x.toFloat(), y.toFloat(), (x + width).toFloat(), (y + height).toFloat())

    private companion object {
        val grain: Bitmap by lazy {
            // Black, as strong as the grain is dark.
            val pixels = IntArray(PaperGrain.tile.size) { PaperGrain.tile[it] shl 24 }
            Bitmap.createBitmap(pixels, PaperGrain.SIDE, PaperGrain.SIDE, Bitmap.Config.ARGB_8888)
        }
    }
}
