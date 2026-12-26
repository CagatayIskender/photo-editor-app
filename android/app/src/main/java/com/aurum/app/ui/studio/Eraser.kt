package com.aurum.app.ui.studio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.unit.dp
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.core.NormalizedPoint
import com.aurum.core.PhotoTouch
import kotlinx.coroutines.delay

/** A stroke of the eraser, normalised to the photo as shown: points to both sides, the radius to its width. */
data class EraserStroke(val points: List<Offset>, val radius: Float)

@Stable
class Eraser {
    /** Under the finger now. */
    var current by mutableStateOf<EraserStroke?>(null)
    /** Finished, kept in sight until the photo without it arrives, with the number of removals that photo has. */
    var waiting by mutableStateOf<List<Pair<EraserStroke, Int>>>(emptyList())
}

/** The eraser's radius on screen. It keeps that size however close the photo is, so zooming in makes finer work of it. */
private fun eraserRadius(size: Double) = (6 + 30 * size).dp

private val List<PhotoTouch>.removals: Int get() = count { it.kind == PhotoTouch.Kind.remove }

/** One finger brushes, two zoom and move the photo. A stroke is carried out when the finger lifts. */
internal suspend fun PointerInputScope.eraserGestures(session: StudioSession, zoom: PhotoZoom, eraser: Eraser) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    zoom.hold()
    val photo = zoom.photoSize
    fun place(at: Offset) = zoom.onPhoto(at).let { Offset((it.x / photo.width).coerceIn(0f, 1f), (it.y / photo.height).coerceIn(0f, 1f)) }
    val start = zoom.onPhoto(down.position)
    val isOnPhoto = start.x in 0f..photo.width && start.y in 0f..photo.height
    if (isOnPhoto) eraser.current = EraserStroke(listOf(place(down.position)), eraserRadius(session.eraserSize).toPx() / zoom.scale / photo.width)
    var pinched = false
    try {
        while (true) {
            val event = awaitPointerEvent()
            val fingers = event.changes.filter { it.pressed }
            if (fingers.isEmpty()) break
            if (fingers.size > 1) {
                // The first finger was on its way to a pinch.
                pinched = true
                eraser.current = null
                zoom.pinch(event.calculateZoom(), event.calculateCentroid(useCurrent = false), event.calculatePan())
            } else if (!pinched) {
                eraser.current = eraser.current?.let { stroke ->
                    val next = place(fingers[0].position)
                    if ((next - stroke.points.last()).getDistance() < 0.002f) stroke else stroke.copy(points = stroke.points + next)
                }
            }
            event.changes.forEach { it.consume() }
        }
        if (pinched) zoom.release(Offset.Zero)
        eraser.current?.let { stroke ->
            session.erase(stroke.points.map { NormalizedPoint(it.x.toDouble(), it.y.toDouble()) }, stroke.radius.toDouble())
            eraser.waiting += stroke to session.document.touches.orEmpty().removals
        }
    } finally {
        eraser.current = null
    }
}

/** What has been brushed over, in gold: breathing while the photo is filled in, then gone with it. */
@Composable
internal fun EraserStrokes(session: StudioSession, eraser: Eraser, modifier: Modifier) {
    val accent = LocalPalette.current.accent
    val reduce = LocalReduceMotion.current
    val leaving = remember { Animatable(1f) }
    val shown = session.touchesShown.removals
    LaunchedEffect(shown, session.isTouching) {
        val finished = eraser.waiting.filter { it.second <= shown }
        // Undone or failed before it was ever filled in.
        val dropped = if (session.isTouching) emptyList() else eraser.waiting.filter { it.second > session.document.touches.orEmpty().removals }
        if (finished.isEmpty() && dropped.isEmpty()) return@LaunchedEffect
        if (!reduce) leaving.animateTo(0f, tween(320))
        eraser.waiting = eraser.waiting - finished.toSet() - dropped.toSet()
        leaving.snapTo(1f)
    }
    val strokes = eraser.waiting
    if (strokes.isEmpty() && eraser.current == null) return
    val breath = if (reduce || strokes.isEmpty()) 0.5f else {
        rememberInfiniteTransition(label = "eraser").animateFloat(0.32f, 0.6f, infiniteRepeatable(tween(620), RepeatMode.Reverse), label = "breath").value
    }
    Canvas(modifier) {
        fun draw(stroke: EraserStroke, alpha: Float) {
            val points = stroke.points.map { Offset(it.x * size.width, it.y * size.height) }
            val radius = stroke.radius * size.width
            if (points.size == 1) return drawCircle(accent, radius, points[0], alpha = alpha)
            val path = Path().apply {
                moveTo(points[0].x, points[0].y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(path, accent, alpha, Stroke(radius * 2, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        strokes.forEach { draw(it.first, breath * leaving.value) }
        eraser.current?.let { draw(it, 0.5f) }
    }
}

/** The eraser's size, over the middle of the photo while its dial turns. */
@Composable
internal fun EraserSize(session: StudioSession) {
    val p = LocalPalette.current
    val shown = remember { Animatable(0f) }
    val size = session.eraserSize
    val opened = remember { size }
    LaunchedEffect(size) {
        if (size == opened && shown.value == 0f) return@LaunchedEffect
        shown.snapTo(1f)
        delay(500)
        shown.animateTo(0f, tween(300))
    }
    Canvas(Modifier.fillMaxSize()) {
        if (shown.value == 0f) return@Canvas
        drawCircle(p.accent, eraserRadius(size).toPx(), alpha = 0.35f * shown.value)
        drawCircle(p.textPrimary, eraserRadius(size).toPx(), alpha = shown.value, style = Stroke(1.5.dp.toPx()))
    }
}
