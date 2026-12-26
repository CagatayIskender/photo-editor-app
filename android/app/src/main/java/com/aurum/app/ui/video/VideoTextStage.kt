package com.aurum.app.ui.video

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aurum.app.imaging.OverlayPainter
import com.aurum.app.l10n.tr
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.core.LayerAnimator
import com.aurum.core.Overlay
import com.aurum.core.OverlayContent
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * The video's text over its picture, drawn by the painter that draws the
 * export. The selected text stands still in a gold frame while the video is
 * paused; before it has words, a faint hint holds its place.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoTextStage(model: VideoEditorModel, painter: OverlayPainter, modifier: Modifier = Modifier) {
    val accent = LocalPalette.current.accent
    val hint = tr("Your words")
    Canvas(modifier) {
        val selected = if (model.isPlaying) null else model.selectedLayer?.takeIf { it.isVisible(model.playhead) }
        drawIntoCanvas {
            val overlays = LayerAnimator.overlays(model.project, model.playhead, atRest = selected?.id)
            painter.draw(it.nativeCanvas, overlays, size.width, size.height, null)
            if (selected?.overlay?.isBlank == true) {
                painter.draw(it.nativeCanvas, listOf(selected.overlay.hinting(hint).copy(opacity = 0.45)), size.width, size.height, null)
            }
        }
        val overlay = selected?.overlay ?: return@Canvas
        val bounds = painter.bounds(overlay.hinting(hint))
        val scale = overlay.scale.toFloat() * size.width / OverlayPainter.REFERENCE_WIDTH
        val gap = 6.dp.toPx()
        translate((overlay.center.x * size.width).toFloat(), (overlay.center.y * size.height).toFloat()) {
            rotate(overlay.rotationDegrees.toFloat(), pivot = Offset.Zero) {
                drawRect(
                    accent,
                    topLeft = Offset(bounds.left * scale - gap, bounds.top * scale - gap),
                    size = Size(bounds.width() * scale + gap * 2, bounds.height() * scale + gap * 2),
                    style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
                )
            }
        }
    }
}

/** The overlay as it is shown for arranging: [words] stand in for missing text. */
private fun Overlay.hinting(words: String): Overlay {
    val text = (content as? OverlayContent.Text)?.text
    return if (text != null && isBlank) copy(content = OverlayContent.Text(text.copy(text = words))) else this
}

/**
 * Touches on the preview. A tap on a text takes it up; one finger drags it,
 * two scale and turn it, wherever the second lands. A tap beside it lets it
 * go, and any other tap plays or pauses. [frame] is where the picture sits.
 */
@androidx.annotation.OptIn(UnstableApi::class)
suspend fun PointerInputScope.videoTextGestures(model: VideoEditorModel, painter: OverlayPainter, hint: String, frame: () -> Pair<Offset, Size>) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val (origin, picture) = frame()
    val at = down.position - origin
    var target = if (model.isPlaying) null else model.textAt(painter, hint, at, picture, REACH.toPx(), SMALLEST.toPx())
    var moved = Offset.Zero
    var isMoving = false
    var lifted = down.uptimeMillis
    while (true) {
        val event = awaitPointerEvent()
        lifted = event.changes.maxOf { it.uptimeMillis }
        val fingers = event.changes.count { it.pressed }
        if (fingers == 0) break
        if (event.changes.any { it.isConsumed }) return@awaitEachGesture model.endInteraction()
        if (fingers > 1 && target == null && !model.isPlaying) target = model.selectedLayerID
        val pan = event.calculatePan()
        moved += pan
        val text = target ?: continue
        if (!isMoving) {
            if (fingers == 1 && moved.getDistance() < viewConfiguration.touchSlop) continue
            isMoving = true
            model.selectText(text)
            model.beginInteraction()
        }
        model.placeSelectedText(
            (pan.x / picture.width).toDouble(), (pan.y / picture.height).toDouble(),
            event.calculateZoom().toDouble(), event.calculateRotation().toDouble(),
        )
        event.changes.forEach { it.consume() }
    }
    if (isMoving) return@awaitEachGesture model.endInteraction()
    val isTap = moved.getDistance() < viewConfiguration.touchSlop && lifted - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis
    when {
        target != null -> model.selectText(target)
        !isTap -> Unit
        model.selectedLayerID != null -> model.putDownText()
        else -> model.togglePlay()
    }
}

/** The topmost text on screen under [point], with room around small ones for a finger. */
@androidx.annotation.OptIn(UnstableApi::class)
private fun VideoEditorModel.textAt(painter: OverlayPainter, hint: String, point: Offset, picture: Size, reach: Float, smallest: Float) =
    project.layers.lastOrNull { layer ->
        val o = layer.overlay
        if (!layer.isVisible(playhead) || o.isHidden || o.content !is OverlayContent.Text) return@lastOrNull false
        val scale = (o.scale.toFloat() * picture.width / OverlayPainter.REFERENCE_WIDTH).coerceAtLeast(1e-3f)
        val dx = point.x - (o.center.x * picture.width).toFloat()
        val dy = point.y - (o.center.y * picture.height).toFloat()
        val back = Math.toRadians(-o.rotationDegrees)
        val bounds = painter.bounds(o.hinting(hint))
        val halfWidth = max(bounds.width() / 2 * scale + reach, smallest / 2)
        val halfHeight = max(bounds.height() / 2 * scale + reach, smallest / 2)
        kotlin.math.abs(dx * cos(back) - dy * sin(back)) <= halfWidth && kotlin.math.abs(dx * sin(back) + dy * cos(back)) <= halfHeight
    }?.id

private val REACH = 12.dp
private val SMALLEST = 48.dp
