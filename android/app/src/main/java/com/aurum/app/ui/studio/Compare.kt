package com.aurum.app.ui.studio

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.aurum.app.l10n.tr
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.rememberTouch
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Seeing the photo as it was taken: whole while a finger holds, or beside the edit with a line between them. */
@Stable
class Comparison(private val scope: CoroutineScope) {
    /** The original is shown in place of the edit. */
    var isHeld by mutableStateOf(false)
    var isDivided by mutableStateOf(false)
        private set
    var reduceMotion = false

    private val line = Animatable(0f)
    /** How far across the part of the photo in view the original reaches, 0..1. */
    val split: Float get() = line.value

    fun toggleDivider() {
        isDivided = !isDivided
        if (isDivided) scope.launch {
            line.snapTo(if (reduceMotion) 0.5f else 0f)
            line.animateTo(0.5f, tween(Curves.settleMillis, easing = Curves.settle))
        }
    }

    fun close() {
        isDivided = false
        isHeld = false
    }

    fun moveTo(value: Float) {
        scope.launch { line.snapTo(value.coerceIn(0f, 1f)) }
    }

    /** Let go with speed and the line glides on, then slows to a stop. */
    fun glideTo(value: Float) {
        if (reduceMotion) return moveTo(value.coerceIn(EDGE, 1 - EDGE))
        scope.launch { line.animateTo(value.coerceIn(EDGE, 1 - EDGE), tween(Curves.settleMillis, easing = Curves.settle)) }
    }

    private companion object {
        const val EDGE = 0.04f
    }
}

@Composable
fun rememberComparison(session: StudioSession): Comparison {
    val scope = rememberCoroutineScope()
    val comparison = remember(session) { Comparison(scope) }
    comparison.reduceMotion = LocalReduceMotion.current
    return comparison
}

/** Tap for the divider, touch and hold for the whole original. Within the thumb's reach, on the photo. */
@Composable
fun CompareButton(comparison: Comparison, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val touch = rememberTouch()
    val label = tr("Compare with the original")
    val scope = rememberCoroutineScope()
    val hold = tr("Show the original")
    val isOn = comparison.isDivided || comparison.isHeld
    val tint by animateColorAsState(if (isOn) p.accent else p.textPrimary, motion(200), label = "compareTint")
    Box(
        modifier
            .size(48.dp)
            .semantics {
                contentDescription = label
                role = Role.Button
                selected = comparison.isDivided
                onClick { comparison.toggleDivider(); true }
                // A press can't be held with TalkBack, so there the original stays until the next one.
                customActions = listOf(CustomAccessibilityAction(hold) { comparison.isHeld = !comparison.isHeld; true })
            }
            .pointerInput(comparison) {
                var wasHeld = false
                detectTapGestures(
                    onPress = {
                        wasHeld = false
                        // Longer than a tap, shorter than a long press: the original should be there at once.
                        val holding = scope.launch {
                            delay(180)
                            wasHeld = true
                            touch.tick()
                            comparison.isHeld = true
                        }
                        tryAwaitRelease()
                        holding.cancel()
                        comparison.isHeld = false
                    },
                    onTap = {
                        if (!wasHeld) {
                            touch.tick()
                            comparison.toggleDivider()
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(p.background.copy(alpha = 0.72f)),
            contentAlignment = Alignment.Center,
        ) { Icon(AurumIcons.compare, null, tint = tint, modifier = Modifier.size(20.dp)) }
    }
}

/** The line between the original and the edit, over [view], the part of the photo on screen in pixels. */
@Composable
fun CompareDivider(comparison: Comparison, view: () -> Rect) {
    val p = LocalPalette.current
    val touch = rememberTouch()
    val label = tr("Before and after")
    Box(
        Modifier.fillMaxSize()
            .drawBehind {
                val r = view()
                val x = r.left + r.width * comparison.split
                drawRect(p.accent, Offset(x - 0.75.dp.toPx(), r.top), Size(1.5.dp.toPx(), r.height))
            },
    ) {
        Box(
            Modifier
                .offset {
                    val r = view()
                    // Low on the photo, where the thumb is, and clear of the buttons in its corners.
                    val y = (r.bottom - 112.dp.toPx()).coerceAtLeast(r.top)
                    IntOffset((r.left + r.width * comparison.split - 30.dp.toPx()).roundToInt(), y.roundToInt())
                }
                .size(60.dp)
                .semantics {
                    contentDescription = label
                    progressBarRangeInfo = ProgressBarRangeInfo(comparison.split, 0f..1f)
                    setProgress { comparison.moveTo(it); true }
                }
                .pointerInput(comparison) {
                    val velocity = VelocityTracker()
                    var at = 0f
                    detectHorizontalDragGestures(
                        onDragStart = {
                            velocity.resetTracking()
                            at = comparison.split
                            touch.tick()
                        },
                        onDragEnd = { comparison.glideTo(at + velocity.calculateVelocity().x / view().width.coerceAtLeast(1f) * 0.18f) },
                    ) { change, amount ->
                        change.consume()
                        val width = view().width.coerceAtLeast(1f)
                        at = (at + amount / width).coerceIn(0f, 1f)
                        // The handle moves under the finger, so track where it is on the photo.
                        velocity.addPosition(change.uptimeMillis, Offset(at * width, 0f))
                        comparison.moveTo(at)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(40.dp).background(p.background.copy(alpha = 0.72f), CircleShape).border(1.dp, p.accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(AurumIcons.compare, null, tint = p.accent, modifier = Modifier.size(18.dp)) }
            Side(tr("Before"), -1)
            Side(tr("After"), 1)
        }
    }
}

/** What lies on one side of the line, written beside its handle. */
@Composable
private fun Side(text: String, direction: Int) {
    val p = LocalPalette.current
    val gap = with(LocalDensity.current) { 26.dp.roundToPx() }
    Text(
        text, style = AurumType.caption, color = p.textPrimary, maxLines = 1, softWrap = false,
        modifier = Modifier
            .clearAndSetSemantics {}
            // Takes no room, so the handle stays on the line however long the word is.
            .layout { measurable, _ ->
                val word = measurable.measure(Constraints())
                layout(0, 0) { word.place(if (direction < 0) -gap - word.width else gap, -word.height / 2) }
            }
            .clip(CircleShape).background(p.background.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}
