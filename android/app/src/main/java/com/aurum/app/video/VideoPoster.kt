package com.aurum.app.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import com.aurum.app.imaging.EditRendering
import com.aurum.app.imaging.ImageLoader
import com.aurum.app.imaging.OverlayPainter
import com.aurum.core.Clip
import com.aurum.core.EditDocument
import com.aurum.core.LayerAnimator
import com.aurum.core.VideoProject
import com.aurum.core.VideoRenderPlan
import com.aurum.core.render.PixelRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One still that stands for a whole video: a moment of its first clip, in the video's shape, look and text. */
class VideoPoster(private val context: Context, private val renderer: PixelRenderer) {

    suspend fun render(project: VideoProject, maxPixelSize: Int): Bitmap? = withContext(Dispatchers.Default) {
        val clip = project.clips.firstOrNull() ?: return@withContext null
        val local = min(1.0, clip.duration / 2)
        val size = VideoRenderPlan.renderSize(project.aspect, maxPixelSize)
        val uri = Uri.parse(clip.source.localIdentifier)
        // Aspect fill may cut most of a wide picture away, so it is read larger than the poster.
        val side = (maxPixelSize * 1.6).toInt()
        val frame = when (clip.kind) {
            Clip.Kind.photo -> ImageLoader.decode(context, uri, side)
            Clip.Kind.video -> MediaProbe.frame(context, uri, clip.sourceTime(local), side, exact = true)
        } ?: return@withContext null

        val filled = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        val scale = max(size.width.toFloat() / frame.width, size.height.toFloat() / frame.height)
        val w = (size.width / scale).roundToInt()
        val h = (size.height / scale).roundToInt()
        val x = (frame.width - w) / 2
        val y = (frame.height - h) / 2
        Canvas(filled).drawBitmap(frame, Rect(x, y, x + w, y + h), Rect(0, 0, size.width, size.height), Paint(Paint.FILTER_BITMAP_FLAG))
        frame.recycle()

        val graded = EditRendering.render(renderer, EditDocument(source = clip.source, operations = project.operations), filled, applyCrop = false)
        val out = if (graded.isMutable) graded else graded.copy(Bitmap.Config.ARGB_8888, true)
        val overlays = LayerAnimator.overlays(project, project.clipStartTimes.first() + local)
        OverlayPainter(context).draw(Canvas(out), overlays, size.width.toFloat(), size.height.toFloat(), null)
        out
    }
}
