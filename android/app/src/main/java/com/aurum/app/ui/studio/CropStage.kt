package com.aurum.app.ui.studio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aurum.app.l10n.tr
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.Touch
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.rememberTouch
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.core.AspectPreset
import com.aurum.core.CropFrame
import com.aurum.core.CropHandle
import com.aurum.core.CropSpec
import com.aurum.core.NormalizedRect
import com.aurum.core.render.CropGeometry
import kotlin.math.hypot
import kotlin.math.min

/**
 * The whole graded photo with the crop frame over it. Corners resize the
 * frame, and its sides too when the shape is free; a finger inside moves it
 * and two fingers grow or shrink it. Nothing is re-rendered while a finger is
 * down: the photo is turned, tilted and dimmed as it is drawn.
 */
@Composable
fun CropStage(session: StudioSession, comparing: Boolean, modifier: Modifier) {
    val p = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val touch = rememberTouch()
    val image = (if (comparing) session.ungraded else session.graded) ?: return
    val crop = session.document.crop
    val source = session.document.source.pixelSize
    var held by remember { mutableStateOf<CropHold?>(null) }

    BoxWithConstraints(modifier) {
        val margin = with(LocalDensity.current) { 22.dp.toPx() }
        val viewport = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val area = fittedIn(viewport, margin, CropFrame.shownRatio(crop, source).toFloat())
        val currentArea by rememberUpdatedState(area)

        // A quarter turn swings the photo round instead of swapping it.
        var turns by remember { mutableIntStateOf(crop.quarterTurns) }
        val swing = remember { Animatable(0f) }
        LaunchedEffect(crop.quarterTurns) {
            val by = (crop.quarterTurns - turns + 4) % 4
            turns = crop.quarterTurns
            if (by == 0 || reduce) return@LaunchedEffect
            swing.snapTo(if (by == 3) 90f else -90f * by)
            swing.animateTo(0f, tween(620, easing = Curves.settle))
        }

        val target = CropFrame.shown(crop).let {
            Rect(it.x.toFloat(), it.y.toFloat(), (it.x + it.width).toFloat(), (it.y + it.height).toFloat())
        }
        // Under a finger the frame is where the finger is; choosing a shape lets it glide there.
        val follows = held != null || reduce || swing.isRunning
        val frame by animateRectAsState(target, if (follows) snap() else tween(420, easing = Curves.settle), label = "cropFrame")
        val grid by animateFloatAsState(if (held != null || session.isStraightening) 1f else 0f, motion(if (held != null) 120 else 500), label = "cropGrid")
        val grip by animateFloatAsState(if (held?.handle != null) 1f else 0f, motion(180), label = "cropGrip")

        val label = tr("Crop frame")
        val larger = tr("Make the frame larger")
        val smaller = tr("Make the frame smaller")
        val moves = listOf(tr("Move the frame left") to (-0.05 to 0.0), tr("Move the frame right") to (0.05 to 0.0), tr("Move the frame up") to (0.0 to -0.05), tr("Move the frame down") to (0.0 to 0.05))
        fun place(change: (NormalizedRect) -> NormalizedRect): Boolean {
            val now = session.document.crop
            session.commit(session.document.copy(crop = CropFrame.placing(change(CropFrame.shown(now)), now)))
            return true
        }

        Canvas(
            Modifier
                .fillMaxSize()
                .systemGestureExclusion()
                .semantics {
                    contentDescription = label
                    customActions = buildList {
                        add(CustomAccessibilityAction(larger) { place { CropFrame.scaled(it, 1.1) } })
                        add(CustomAccessibilityAction(smaller) { place { CropFrame.scaled(it, 1 / 1.1) } })
                        for ((name, by) in moves) add(CustomAccessibilityAction(name) { place { CropFrame.moved(it, by.first, by.second) } })
                    }
                }
                .pointerInput(session) { cropGestures(session, touch, { currentArea }) { held = it } }
                .graphicsLayer {
                    rotationZ = swing.value
                    // Upright and on its side the photo fits at different sizes; pass smoothly between them.
                    val aside = fittedIn(viewport, margin, area.height / area.width)
                    val lying = (kotlin.math.abs(swing.value) / 90f).let { if (it > 1f) 2f - it else it }
                    val s = 1f + (aside.width / area.height - 1f) * lying
                    scaleX = s
                    scaleY = s
                },
        ) {
            drawPhoto(image, crop, area)
            val r = Rect(
                area.left + frame.left * area.width, area.top + frame.top * area.height,
                area.left + frame.right * area.width, area.top + frame.bottom * area.height,
            )
            val dim = p.background.copy(alpha = 0.68f - 0.18f * grid)
            // A hair past the photo's edge, so no bright line is left where the two are rounded apart.
            val o = 1f
            drawRect(dim, Offset(area.left - o, area.top - o), Size(area.width + 2 * o, r.top - area.top + o))
            drawRect(dim, Offset(area.left - o, r.bottom), Size(area.width + 2 * o, area.bottom - r.bottom + o))
            drawRect(dim, Offset(area.left - o, r.top), Size(r.left - area.left + o, r.height))
            drawRect(dim, Offset(r.right, r.top), Size(area.right - r.right + o, r.height))
            drawGrid(r, if (session.isStraightening) 6 else 3, p.textPrimary.copy(alpha = 0.5f * grid))
            drawRect(p.textPrimary.copy(alpha = 0.85f), r.topLeft, r.size, style = Stroke(1.dp.toPx()))
            drawHandles(r, crop.aspect == AspectPreset.free, p.accent, held?.handle, grip)
        }
    }
}

/** What a finger is doing to the frame: resizing by [handle], or moving all of it when null. */
private class CropHold(val handle: CropHandle?)

private fun fittedIn(viewport: Size, margin: Float, ratio: Float): Rect {
    val w = min(viewport.width - margin * 2, (viewport.height - margin * 2) * ratio)
    val h = w / ratio
    return Rect(Offset((viewport.width - w) / 2, (viewport.height - h) / 2), Size(w, h))
}

/** Draws the uncropped photo as the crop leaves it: straightened, then flipped, then turned (see `EditRendering.crop`). */
private fun DrawScope.drawPhoto(image: ImageBitmap, crop: CropSpec, area: Rect) {
    val upright = crop.quarterTurns % 2 == 0
    val w = if (upright) area.width else area.height
    val h = if (upright) area.height else area.width
    val radians = Math.toRadians(crop.straightenDegrees)
    val fill = CropGeometry.straightenScale(w.toDouble(), h.toDouble(), radians).toFloat()
    withTransform({
        translate(area.center.x, area.center.y)
        rotate(90f * crop.quarterTurns, Offset.Zero)
        scale(if (crop.flipHorizontal) -1f else 1f, if (crop.flipVertical) -1f else 1f, Offset.Zero)
        clipRect(-w / 2, -h / 2, w / 2, h / 2)
        rotate(-crop.straightenDegrees.toFloat(), Offset.Zero)
        scale(fill * w / image.width, fill * h / image.height, Offset.Zero)
    }) {
        drawImage(image, Offset(-image.width / 2f, -image.height / 2f))
    }
}

private fun DrawScope.drawGrid(r: Rect, parts: Int, color: Color) {
    if (color.alpha < 0.01f) return
    for (i in 1 until parts) {
        val x = r.left + r.width * i / parts
        val y = r.top + r.height * i / parts
        drawLine(color, Offset(x, r.top), Offset(x, r.bottom), 0.75.dp.toPx())
        drawLine(color, Offset(r.left, y), Offset(r.right, y), 0.75.dp.toPx())
    }
}

/** Gold corners sitting just outside the frame, and a bar on each side when the sides move too. */
private fun DrawScope.drawHandles(r: Rect, sides: Boolean, gold: Color, held: CropHandle?, grip: Float) {
    val out = 1.5.dp.toPx()
    val arm = min(22.dp.toPx(), min(r.width, r.height) / 3)
    for (handle in CropHandle.entries) {
        if (!handle.isCorner && !sides) continue
        val width = (3.dp.toPx()) * (if (handle == held) 1f + 0.5f * grip else 1f)
        val x = when (handle.horizontal) { -1 -> r.left - out; 1 -> r.right + out; else -> r.center.x }
        val y = when (handle.vertical) { -1 -> r.top - out; 1 -> r.bottom + out; else -> r.center.y }
        val path = Path()
        if (handle.isCorner) {
            path.moveTo(x - handle.horizontal * arm, y)
            path.lineTo(x, y)
            path.lineTo(x, y - handle.vertical * arm)
        } else {
            val half = arm / 2
            val dx = if (handle.horizontal == 0) half else 0f
            val dy = if (handle.vertical == 0) half else 0f
            path.moveTo(x - dx, y - dy)
            path.lineTo(x + dx, y + dy)
        }
        drawPath(path, gold, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** The handle under [at], or null when the finger is not on one. Corners win over sides. */
private fun handleAt(at: Offset, r: Rect, sides: Boolean, reach: Float): CropHandle? {
    fun distance(h: CropHandle): Float {
        val x = when (h.horizontal) { -1 -> r.left; 1 -> r.right; else -> at.x.coerceIn(r.left, r.right) }
        val y = when (h.vertical) { -1 -> r.top; 1 -> r.bottom; else -> at.y.coerceIn(r.top, r.bottom) }
        return hypot(at.x - x, at.y - y)
    }
    // On a small frame the handles must leave room in the middle to move it.
    val near = min(reach, min(r.width, r.height) * 0.4f)
    val outward = !r.contains(at)
    val limit = if (outward) reach else near
    return CropHandle.entries.filter { it.isCorner }.minBy(::distance).takeIf { distance(it) <= limit }
        ?: if (sides) CropHandle.entries.filter { !it.isCorner }.minBy(::distance).takeIf { distance(it) <= limit * 0.75f } else null
}

private suspend fun PointerInputScope.cropGestures(session: StudioSession, touch: Touch, area: () -> Rect, onHold: (CropHold?) -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        val a = area()
        val source = session.document.source.pixelSize
        val crop = session.document.crop
        val start = CropFrame.shown(crop)
        val onScreen = Rect(
            Offset(a.left + (start.x * a.width).toFloat(), a.top + (start.y * a.height).toFloat()),
            Size((start.width * a.width).toFloat(), (start.height * a.height).toFloat()),
        )
        val handle = handleAt(down.position, onScreen, crop.aspect == AspectPreset.free, 34.dp.toPx())
        if (handle == null && !onScreen.contains(down.position)) return@awaitEachGesture
        down.consume()
        onHold(CropHold(handle))
        if (handle != null) touch.tick()

        var frame = start
        var travelled = Offset.Zero
        var isPinching = false
        var edges = CropFrame.sidesAtEdge(start)
        try {
            while (true) {
                val event = awaitPointerEvent()
                val fingers = event.changes.count { it.pressed }
                if (fingers == 0) break
                val pan = event.calculatePan()
                if (fingers > 1) isPinching = true
                if (isPinching) {
                    frame = CropFrame.moved(CropFrame.scaled(frame, event.calculateZoom().toDouble()), pan.x / a.width.toDouble(), pan.y / a.height.toDouble())
                } else {
                    travelled += pan
                    val dx = travelled.x / a.width.toDouble()
                    val dy = travelled.y / a.height.toDouble()
                    // Measured from where the finger went down, so the frame meets the finger again after an edge.
                    frame = if (handle == null) CropFrame.moved(start, dx, dy)
                    else CropFrame.resized(start, handle, dx, dy, CropFrame.lock(crop, source), CropFrame.shownRatio(crop, source))
                }
                event.changes.forEach { it.consume() }
                if (pan == Offset.Zero && fingers == 1) continue
                session.update(session.document.copy(crop = CropFrame.placing(frame, crop)))
                val now = CropFrame.sidesAtEdge(frame)
                if (now > edges) touch.tick()
                edges = now
            }
        } finally {
            onHold(null)
            session.end()
        }
    }
}
