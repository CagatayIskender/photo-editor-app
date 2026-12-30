package com.aurum.app.ui.common

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aurum.app.l10n.tr
import com.aurum.app.ui.theme.AurumFonts
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.ScrollTicker
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.round
import kotlin.math.sign
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One value on a weighted, notched wheel. The wheel follows the finger, coasts
 * when let go, slows to a stop and always rests on a notch. The neutral point
 * holds the wheel for a moment, so it can be found without looking. The minus
 * and plus buttons move by [fineStep] and repeat while held.
 *
 * [onChange] is called for every new value, [onFinished] once when the wheel
 * has stopped, so a turn with its coasting is one undo step.
 */
@Composable
fun FilmDial(
    label: String,
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    onChange: (Double) -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    step: Double = 0.01,
    fineStep: Double = step,
    neutral: Double = if (range.start < 0) 0.0 else range.start,
    format: (Double) -> String = { round(it * 100).toInt().toString() },
    /** What is written over the wheel, when that is not [label]. It keeps to one line, and is left out where there is no room for it. */
    title: String? = null,
    /** Takes the place of the sound button. */
    leading: (@Composable () -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    val p = LocalPalette.current
    val touch = rememberTouch()
    val sound = LocalDialSound.current
    val scope = rememberCoroutineScope()
    val reduce = LocalReduceMotion.current
    val change by rememberUpdatedState(onChange)
    val finished by rememberUpdatedState(onFinished)
    // A new label is a new wheel only in its meaning: the drum spins from the old value to the new one.
    val dial = remember { DialState(scope) }
    val ticker = remember { ScrollTicker().apply { start(Int.MIN_VALUE) } }
    dial.configure(range.start / step, range.endInclusive / step, neutral / step)
    SideEffect {
        dial.reduceMotion = reduce
        dial.onNotch = { notch, isFirm ->
            // A fast turn passes more notches than a hand can tell apart.
            val isFelt = ticker.moved(notch, SystemClock.uptimeMillis())
            if (isFirm) touch.stop() else if (isFelt) touch.tick()
            sound?.tick(isFirm)
            change((notch * step).coerceIn(range))
        }
        dial.onRest = { finished() }
    }
    LaunchedEffect(label, value) { dial.follow(value / step, isNewControl = dial.label != label); dial.label = label }
    DisposableEffect(label) { onDispose { dial.letGo() } }

    val spoken = format(value)
    val measurer = rememberTextMeasurer()
    val engraving = with(LocalDensity.current) { TextStyle(fontFamily = AurumFonts.text, fontWeight = FontWeight.Medium, fontSize = 10.dp.toSp(), fontFeatureSettings = "tnum") }
    val numbers = remember(label, step, engraving) { mutableMapOf<Int, TextLayoutResult>() }
    Column(modifier.fillMaxWidth()) {
        fun nudge(by: Double) {
            dial.letGo()
            val next = (value + by).coerceIn(range)
            if (next == value) return touch.stop()
            // Lands on the grid the numbers show, also from a value set by a suggestion.
            change((round(next / fineStep) * fineStep).coerceIn(range))
            touch.tick()
            sound?.tick(false)
        }
        Header(
            title ?: label, spoken, widest = listOf(format(range.start), format(range.endInclusive)), isOneLine = title != null,
            before = { if (leading != null) leading() else if (sound != null) SoundButton(sound) },
            minus = { StepButton(AurumIcons.minus, tr("Decrease %@", label), value > range.start, finished) { nudge(-fineStep) } },
            plus = { StepButton(AurumIcons.plus, tr("Increase %@", label), value < range.endInclusive, finished) { nudge(fineStep) } },
            after = trailing,
        )
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(ringHeight())
                .systemGestureExclusion()
                .semantics {
                    contentDescription = label
                    stateDescription = spoken
                    progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.start.toFloat()..range.endInclusive.toFloat())
                    setProgress { target ->
                        dial.letGo()
                        change((round(target / step) * step).coerceIn(range))
                        finished()
                        true
                    }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // A finger on a coasting wheel stops it.
                        val caught = dial.grab()
                        if (caught) down.consume()
                        val velocity = VelocityTracker()
                        velocity.addPointerInputChange(down)
                        val notch = NOTCH.toPx()
                        var past = 0f
                        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { c, over -> c.consume(); past = over }
                        if (drag == null) {
                            if (caught) dial.release(0f)
                            return@awaitEachGesture
                        }
                        velocity.addPointerInputChange(drag)
                        dial.turn(-past / notch)
                        val completed = horizontalDrag(drag.id) { c ->
                            velocity.addPointerInputChange(c)
                            dial.turn(-(c.position.x - c.previousPosition.x) / notch)
                            c.consume()
                        }
                        dial.release(if (completed) -velocity.calculateVelocity().x / notch else 0f)
                    }
                },
        ) {
            val cx = size.width / 2
            val radius = cx
            val perNotch = NOTCH.toPx() / radius
            val at = dial.position
            val top = 2.dp.toPx()
            val bottom = size.height - 6.dp.toPx()
            // The ring of a lens: dark metal, lit from the front, turning away into shadow at the sides.
            drawRect(
                Brush.horizontalGradient(0f to p.background, 0.24f to p.surface, 0.5f to p.surfaceRaised, 0.76f to p.surface, 1f to p.background),
                Offset(0f, top), Size(size.width, bottom - top),
            )
            val rim = Brush.horizontalGradient(0f to Color.Transparent, 0.5f to p.textPrimary.copy(alpha = 0.22f), 1f to Color.Transparent)
            drawRect(rim, Offset(0f, top), Size(size.width, 1f))
            drawRect(rim, Offset(0f, bottom - 1f), Size(size.width, 1f))
            // Its engraving: a fine line for every step, taller at the fives, with a number at the tens.
            val foot = bottom - 7.dp.toPx()
            val low = minOf(at, dial.neutral)
            val high = maxOf(at, dial.neutral)
            val reach = (PI / 2 / perNotch).toInt() + 1
            fun place(i: Float) = cx + radius * sin(((i - at) * perNotch).coerceIn(-HALF_TURN, HALF_TURN))
            for (i in maxOf(floor(at - reach).toInt(), ceil(dial.first).toInt())..minOf(floor(at + reach).toInt() + 1, floor(dial.last).toInt())) {
                val light = cos(((i - at) * perNotch).coerceIn(-HALF_TURN, HALF_TURN))
                if (light < 0.12f) continue
                val x = place(i.toFloat())
                val isTen = i % 10 == 0
                val isTurned = dial.neutral != at && i >= low - 0.5f && i <= high + 0.5f
                val tall = (if (isTen) 20.dp else if (i % 5 == 0) 15.dp else 10.dp).toPx()
                val ink = if (isTurned) p.accent else p.textPrimary
                val strength = light * light * if (isTen) 1f else if (isTurned) 0.85f else 0.55f
                drawLine(ink.copy(alpha = strength), Offset(x, foot - tall), Offset(x, foot), (if (isTen) 1.5.dp else 1.dp).toPx() * (0.5f + light / 2))
                if (isTen) {
                    // The number under the pointer is the one written large above.
                    val near = ((abs(i - at) - 1.2f) / 2.4f).coerceIn(0f, 1f)
                    val alpha = light * light * near * 0.8f
                    if (alpha > 0.04f) {
                        val number = numbers.getOrPut(i) { measurer.measure(format(i * step), engraving) }
                        drawText(number, ink.copy(alpha = alpha), Offset(x - number.size.width / 2f, top + 5.dp.toPx()))
                    }
                }
                if (i.toFloat() == dial.neutral) drawCircle(p.accent.copy(alpha = light), 2.dp.toPx(), Offset(x, foot + 3.5.dp.toPx()))
            }
            // How far it has been turned.
            if (dial.neutral != at) drawLine(p.accent.copy(alpha = 0.9f), Offset(place(low), bottom - 1.dp.toPx()), Offset(place(high), bottom - 1.dp.toPx()), 2.dp.toPx())
            // The fixed pointer on the barrel.
            val head = 5.dp.toPx()
            drawPath(Path().apply { moveTo(cx - head, top - 1f); lineTo(cx + head, top - 1f); lineTo(cx, top + head * 1.3f); close() }, p.accent)
            drawLine(p.accent, Offset(cx, top + head), Offset(cx, bottom), 1.75.dp.toPx())
        }
    }
}

/**
 * The dial's name and number between its buttons. Where they don't fit side by
 * side, as with large text, the name moves to a line of its own.
 */
@Composable
private fun Header(
    label: String, spoken: String, widest: List<String>, isOneLine: Boolean,
    before: @Composable () -> Unit, minus: @Composable () -> Unit, plus: @Composable () -> Unit, after: @Composable () -> Unit,
) {
    val p = LocalPalette.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val number = SpanStyle(color = p.accent, fontFeatureSettings = "tnum")
    fun line(value: String) = buildAnnotatedString {
        append(label)
        append("  ")
        withStyle(number) { append(value) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs)) {
        // Room for the longest number, so the layout holds still while the wheel turns.
        val needed = remember(label, widest, density) {
            with(density) { widest.maxOf { measurer.measure(line(it), AurumType.headline, maxLines = 1).size.width }.toDp() }
        }
        val isStacked = !isOneLine && needed + 8.dp + BUTTON * 4 > maxWidth
        val room = maxWidth - 8.dp - BUTTON * 4
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (isStacked) Text(label, style = AurumType.headline, color = p.textSecondary, textAlign = TextAlign.Center)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { before() }
                minus()
                if (isOneLine) Row(Modifier.padding(horizontal = 4.dp).widthIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    // A long name gives way whole: a piece of it says less than the number alone.
                    if (needed <= room) Text(label, style = AurumType.headline, color = p.textSecondary, maxLines = 1, softWrap = false)
                    Text(buildAnnotatedString { withStyle(number) { append(spoken) } }, style = AurumType.headline, maxLines = 1, softWrap = false)
                } else Text(
                    if (isStacked) buildAnnotatedString { withStyle(number) { append(spoken) } } else line(spoken),
                    style = AurumType.headline, color = p.textSecondary, maxLines = 1, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 4.dp).widthIn(min = if (isStacked) 56.dp else 0.dp),
                )
                plus()
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { after() }
            }
        }
    }
}

/** The ring's own height. */
@Composable
@ReadOnlyComposable
private fun ringHeight(): Dp = if (isShortScreen()) 56.dp else 68.dp

/** The room a dial with a one-line title takes. */
@Composable
@ReadOnlyComposable
fun dialHeight(): Dp = BUTTON + ringHeight()

private val BUTTON = 48.dp
private val NOTCH = 10.dp
private const val HALF_TURN = (PI / 2).toFloat()

/** The wheel itself, counted in notches. */
private class DialState(private val scope: CoroutineScope) {
    /** Where the wheel is, between notches while it moves. */
    var position by mutableFloatStateOf(Float.NaN)
        private set
    var first = 0f
        private set
    var last = 0f
        private set
    var neutral = 0f
        private set
    var label: String? = null
    var reduceMotion = false
    var onNotch: (Int, Boolean) -> Unit = { _, _ -> }
    var onRest: () -> Unit = {}

    /** The finger's own position: ahead of [position] while the neutral point holds the wheel. */
    private var pulled = 0f
    /** The last notch reported, or null before the first and after a change from outside. */
    private var notch: Int? = null
    /** Notches reported in this turn. Their values come back through [follow] a moment later and are no news. */
    private val reported = mutableSetOf<Int>()
    /** True from the first touch until the wheel is at rest. */
    private var isTurning = false
    private var motion: Job? = null

    private val holdsNeutral get() = neutral > first && neutral < last

    fun configure(first: Double, last: Double, neutral: Double) {
        this.first = first.toFloat()
        this.last = last.toFloat()
        this.neutral = neutral.toFloat()
    }

    /** Follows a value set elsewhere: another control, undo, a button. */
    fun follow(value: Double, isNewControl: Boolean) {
        val target = value.toFloat()
        if (position.isNaN()) {
            position = target
            return
        }
        if (!isNewControl && isTurning && round(target).toInt() in reported) return
        motion?.cancel()
        rest()
        if (abs(target - position) < 0.01f) return
        if (reduceMotion) {
            position = target
            return
        }
        // Quick when near, never long when far.
        motion = scope.launch { approach(target, rate = if (abs(target - position) < 3f) 16f else 9f) { position = it } }
    }

    /** Stops the wheel under a finger. True when it was moving. */
    fun grab(): Boolean {
        val moving = motion?.isActive == true
        motion?.cancel()
        pulled = pulledFor(position)
        if (moving) isTurning = true
        return moving
    }

    fun turn(by: Float) {
        if (!isTurning) {
            isTurning = true
            notch = round(position).toInt().takeIf { abs(position - it) < 0.01f }
        }
        pulled = (pulled + by).coerceIn(pulledFor(first), pulledFor(last))
        position = positionFor(pulled)
        report()
    }

    /** Lets the wheel run on at [velocity] notches a second and come to rest on a notch. */
    fun release(velocity: Float) {
        if (!isTurning) return
        var rest = round(position + if (abs(velocity) < 4f || reduceMotion) 0f else velocity / WEIGHT).coerceIn(first, last)
        if (holdsNeutral && rest != neutral && abs(rest - neutral) <= 1f && abs(velocity) >= 4f) rest = neutral
        if (reduceMotion || abs(rest - position) < 0.01f) {
            position = rest
            return stop()
        }
        // Leaves at the finger's speed and loses it evenly: the last notches pass one by one.
        val rate = (velocity / (rest - position)).let { if (it.isFinite() && it > 0) it.coerceIn(3.5f, 18f) else 14f }
        motion = scope.launch {
            approach(rest, rate) {
                position = it
                report()
            }
            stop()
        }
    }

    /** Ends a turn at the last notch reported, for a change that cannot wait. */
    fun letGo() {
        motion?.cancel()
        if (!isTurning) return
        rest()
        onRest()
    }

    private fun stop() {
        report()
        rest()
        onRest()
    }

    private fun rest() {
        isTurning = false
        notch = null
        reported.clear()
    }

    private fun report() {
        val now = round(position).toInt()
        if (now == notch) return
        notch = now
        reported += now
        onNotch(now, now.toFloat() == neutral || now.toFloat() <= first || now.toFloat() >= last)
    }

    private suspend fun approach(target: Float, rate: Float, place: (Float) -> Unit) {
        val from = position
        val start = withFrameNanos { it }
        while (true) {
            val t = (withFrameNanos { it } - start) / 1e9f
            val left = (target - from) * exp(-rate * t)
            if (abs(left) < 0.03f) break
            place(target - left)
        }
        place(target)
    }

    private fun positionFor(pulled: Float): Float {
        if (!holdsNeutral) return pulled
        val d = pulled - neutral
        return neutral + sign(d) * max(0f, abs(d) - CATCH)
    }

    private fun pulledFor(position: Float): Float {
        if (!holdsNeutral || position == neutral) return position
        return position + sign(position - neutral) * CATCH
    }

    private companion object {
        /** Notches of extra pull it takes to leave the neutral point. */
        const val CATCH = 0.8f
        /** How quickly the wheel loses speed, per second; more is heavier. */
        const val WEIGHT = 5f
    }
}

/** A button that steps once, then keeps stepping while held. */
@Composable
private fun StepButton(icon: ImageVector, label: String, enabled: Boolean, onEnd: () -> Unit, onStep: () -> Unit) {
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val end by rememberUpdatedState(onEnd)
    val step by rememberUpdatedState(onStep)
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier
            .minimumInteractiveComponentSize()
            .size(44.dp)
            .clip(CircleShape)
            .indication(source, ripple())
            .semantics {
                contentDescription = label
                role = Role.Button
                if (enabled) onClick { step(); end(); true } else disabled()
            }
            .pointerInput(Unit) {
                detectTapGestures(onPress = { at ->
                    val press = PressInteraction.Press(at)
                    source.emit(press)
                    step()
                    val repeating = scope.launch {
                        delay(420)
                        while (true) {
                            step()
                            delay(80)
                        }
                    }
                    val released = tryAwaitRelease()
                    repeating.cancel()
                    // However long it was held, one step back undoes it.
                    end()
                    source.emit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press))
                })
            }
            .alpha(if (enabled) 1f else 0.35f),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = p.textPrimary, modifier = Modifier.size(20.dp)) }
}
