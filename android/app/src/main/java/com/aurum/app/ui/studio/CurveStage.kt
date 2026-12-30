package com.aurum.app.ui.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.rememberTouch
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.ColorCube
import com.aurum.core.CurveChannel
import com.aurum.core.CurveHandles
import com.aurum.core.CurvePoint
import com.aurum.core.ToneCurveSampler
import com.aurum.core.get
import kotlinx.coroutines.delay

/**
 * The curve, drawn on the photo it changes. A finger near one of its five
 * points takes hold of it; anywhere else it reaches the photo below.
 */
@Composable
fun CurveStage(session: StudioSession, isShown: Boolean) {
    AnimatedVisibility(isShown, Modifier.fillMaxSize(), enter = fadeIn(motion(420)), exit = fadeOut(motion(200))) {
        BoxWithConstraints(contentAlignment = Alignment.Center) {
            // Room around the graph for a finger on its edge.
            val side = min(min(maxWidth, maxHeight) - REACH * 2, 296.dp)
            if (side > 120.dp) CurveGraph(session, Modifier.size(side + REACH * 2))
        }
    }
}

@Composable
private fun CurveGraph(session: StudioSession, modifier: Modifier) {
    val p = LocalPalette.current
    val touch = rememberTouch()
    val fine = session.fine
    val channel = fine.channel
    val curves = session.document.adjustments.curves
    val handles = CurveHandles.of(curves[channel])
    val isLive = session.isInteracting
    val reduce = LocalReduceMotion.current
    // Under a finger the points are where it is; a ready curve or an undo takes them there.
    val shown = handles.points.map { point ->
        val spec = if (isLive || reduce) snap<Float>() else tween(460, easing = Curves.settle)
        val x by animateFloatAsState(point.x.toFloat(), spec, label = "x")
        val y by animateFloatAsState(point.y.toFloat(), spec, label = "y")
        CurvePoint(x.toDouble(), y.toDouble())
    }
    val inks = mapOf(CurveChannel.all to p.textPrimary, CurveChannel.red to RED, CurveChannel.green to GREEN, CurveChannel.blue to BLUE)
    Box(modifier) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(session) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val inset = REACH.toPx()
                    val length = size.width - inset * 2
                    val held = fine.channel
                    fun place(point: CurvePoint) = Offset(inset + length * point.x.toFloat(), inset + length * (1 - point.y.toFloat()))
                    val points = CurveHandles.of(session.document.adjustments.curves[held]).points.map(::place)
                    val nearest = points.indices.minBy { (points[it] - down.position).getDistance() }
                    if ((points[nearest] - down.position).getDistance() > REACH.toPx()) return@awaitEachGesture
                    down.consume()
                    val zone = CurveHandles.Zone.entries[nearest]
                    // The point keeps its place beside the finger instead of jumping under it.
                    val grip = points[nearest] - down.position
                    if (fine.zone != zone) touch.tick()
                    fine.zone = zone
                    var moved = Offset.Zero
                    drag(down.id) { change ->
                        moved = change.position - down.position
                        change.consume()
                        if (!session.isInteracting && moved.getDistance() < viewConfiguration.touchSlop) return@drag
                        val at = change.position + grip
                        val before = session.document.adjustments.curves[held]
                        session.dragCurve(held, zone, ((at.x - inset) / length).toDouble(), 1 - ((at.y - inset) / length).toDouble())
                        val now = CurveHandles.of(session.document.adjustments.curves[held])
                        if (now.amount(zone) == 0.0 && CurveHandles.of(before).amount(zone) != 0.0) touch.stop()
                    }
                    session.settleCurve(held)
                }
            },
        ) {
            val inset = REACH.toPx()
            val length = size.width - inset * 2
            fun at(x: Double, y: Double) = Offset(inset + length * x.toFloat(), inset + length * (1 - y.toFloat()))
            // Every line has a dark one under it, to be seen on any photo.
            fun line(a: Offset, b: Offset, ink: Color, width: Float, effect: PathEffect? = null) {
                drawLine(SHADE.copy(alpha = 0.14f), a, b, width + 1.dp.toPx())
                drawLine(ink, a, b, width, pathEffect = effect)
            }
            val hair = 1.dp.toPx()
            val grid = p.textPrimary.copy(alpha = 0.24f)
            for (i in 1..3) {
                line(at(i / 4.0, 0.0), at(i / 4.0, 1.0), grid, hair)
                line(at(0.0, i / 4.0), at(1.0, i / 4.0), grid, hair)
            }
            drawRect(SHADE.copy(alpha = 0.3f), at(0.0, 1.0), Size(length, length), style = Stroke(2.5.dp.toPx()))
            drawRect(p.textPrimary.copy(alpha = 0.5f), at(0.0, 1.0), Size(length, length), style = Stroke(hair))
            drawLine(grid, at(0.0, 0.0), at(1.0, 1.0), hair, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))

            fun curve(points: List<CurvePoint>) = Path().apply {
                val sampler = ToneCurveSampler(points)
                for (i in 0..96) at(i / 96.0, sampler.value(i / 96.0)).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
            }
            for (other in CurveChannel.entries) {
                if (other == channel || curves[other].isEmpty()) continue
                drawPath(curve(curves[other]), inks.getValue(other).copy(alpha = 0.55f), style = Stroke(1.25.dp.toPx(), cap = StrokeCap.Round))
            }
            val ink = inks.getValue(channel)
            val path = curve(shown)
            drawPath(path, SHADE.copy(alpha = 0.6f), style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
            drawPath(path, ink, style = Stroke(2.25.dp.toPx(), cap = StrokeCap.Round))
            shown.forEachIndexed { i, point ->
                val c = at(point.x, point.y)
                val isChosen = i == fine.zone.ordinal
                val r = if (isChosen) 8.dp.toPx() else 5.5.dp.toPx()
                drawCircle(SHADE.copy(alpha = 0.55f), r + 2.dp.toPx(), c)
                drawCircle(if (isChosen) p.accent else ink, r, c)
            }
        }
        // For a screen reader: each point can be chosen here and moved with the dial.
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val length = maxWidth - REACH * 2
            handles.points.forEachIndexed { i, point ->
                val zone = CurveHandles.Zone.entries[i]
                val name = trDynamic(zone.displayName)
                val value = signed(handles.amount(zone), true)
                Box(
                    Modifier.offset(length * point.x.toFloat(), length * (1 - point.y.toFloat())).size(REACH * 2).semantics {
                        contentDescription = name
                        stateDescription = value
                        role = Role.RadioButton
                        selected = fine.zone == zone
                        onClick { fine.zone = zone; true }
                    },
                )
            }
        }
    }
}

private val REACH = 24.dp
private val SHADE = Color.Black
private val RED = Color(0xFFE5877C)
private val GREEN = Color(0xFF8FC59A)
private val BLUE = Color(0xFF87AEEA)

/** Where the photo was touched for its colour: a ring that closes on the spot, in the colour that was found. */
@Composable
fun PickedColour(session: StudioSession, zoom: PhotoZoom, modifier: Modifier) {
    val pick = session.fine.pick ?: return
    val p = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val ring = remember(pick) { Animatable(if (reduce) 1f else 0f) }
    val fade = remember(pick) { Animatable(1f) }
    LaunchedEffect(pick) {
        if (!reduce) ring.animateTo(1f, tween(420, easing = Curves.settle))
        delay(500)
        if (reduce) fade.snapTo(0f) else fade.animateTo(0f, tween(420, easing = Curves.glide))
    }
    Canvas(modifier) {
        if (fade.value <= 0f) return@Canvas
        val near = 1 / zoom.scale
        val at = Offset((pick.point.x * size.width).toFloat(), (pick.point.y * size.height).toFloat())
        val r = (30 - 12 * ring.value).dp.toPx() * near
        val found = pick.band?.let(ColorCube::sample)
        drawCircle(SHADE.copy(alpha = 0.4f * fade.value), r, at, style = Stroke(5.dp.toPx() * near))
        drawCircle(p.textPrimary.copy(alpha = fade.value), r, at, style = Stroke(2.dp.toPx() * near))
        if (found != null) {
            drawCircle(Color(found[0].toFloat(), found[1].toFloat(), found[2].toFloat(), fade.value), 9.dp.toPx() * near * ring.value, at)
        }
    }
}

/** Says that the photo can be touched for its colour, or that there was none where it was. */
@Composable
fun PickHint(session: StudioSession, modifier: Modifier) {
    val p = LocalPalette.current
    val pick = session.fine.pick
    var isShown by remember { mutableStateOf(false) }
    val isMissed = pick != null && pick.band == null
    LaunchedEffect(pick) {
        // Once a colour has been found this way, the hint has done its work.
        isShown = pick == null || isMissed
        if (!isShown) return@LaunchedEffect
        delay(if (isMissed) 2600 else 4200)
        isShown = false
    }
    AnimatedVisibility(isShown, modifier, enter = fadeIn(motion(400)), exit = fadeOut(motion(400))) {
        Text(
            if (isMissed) tr("There's hardly any colour there. Try another spot.") else tr("Tap the photo to pick its colour"),
            style = AurumType.caption, color = p.textPrimary, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 60.dp, vertical = Spacing.s).clip(CircleShape).background(p.background.copy(alpha = 0.72f))
                .padding(horizontal = Spacing.s, vertical = Spacing.xs).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}
