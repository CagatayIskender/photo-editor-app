package com.aurum.app.ui.video

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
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
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.media3.common.util.UnstableApi
import com.aurum.app.l10n.tr
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.GoldProgressRing
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.app.video.MediaProbe
import com.aurum.core.Clip
import com.aurum.core.OverlayContent
import com.aurum.core.TimedLayer
import com.aurum.core.Transition
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How long a second is on the timeline. */
private val SECOND = 48.dp
private val CLIP_HEIGHT = 56.dp
/** Room for a finger, whatever is drawn in it. */
private val TOUCH = 48.dp
private val GAP = 4.dp

/**
 * Clips laid out at their start times, each as wide as it lasts. The ruler
 * scrubs; the selected clip shows trim handles; text sits in a lane below.
 * The button after the last clip stays in sight and adds more.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun Timeline(model: VideoEditorModel, onUnreadable: (String) -> Unit) {
    val p = LocalPalette.current
    val density = LocalDensity.current
    val context = LocalContext.current
    val project = model.project
    val scroll = rememberScrollState()
    val pps = with(density) { SECOND.toPx() }
    val total = SECOND * max(project.duration, 0.5).toFloat()
    val seconds = max(1, ceil(project.duration).toInt())
    val thumbnails = remember { mutableStateMapOf<String, ImageBitmap>() }
    val reduce = LocalReduceMotion.current
    val gutter = with(density) { Spacing.m.toPx() }
    val rulerHeight = 36.dp * max(1f, density.fontScale * 0.9f)
    var isAdding by remember { mutableStateOf(false) }

    // Follows the playhead while playing.
    val second = model.playhead.toInt()
    LaunchedEffect(second, model.isPlaying) {
        if (!model.isPlaying) return@LaunchedEffect
        val target = (gutter + model.playhead * pps - scroll.viewportSize / 2f).roundToInt().coerceIn(0, scroll.maxValue)
        if (reduce) scroll.scrollTo(target) else scroll.animateScrollTo(target)
    }

    val someUnreadable = tr("Some photos or clips couldn't be added.")
    val pick = rememberClipPicker(onStart = { isAdding = true }) { asked, picked ->
        isAdding = false
        if (picked.size < asked) onUnreadable(someUnreadable)
        model.addClips(picked)
    }
    // What was just added comes into view.
    var count by remember { mutableIntStateOf(project.clips.size) }
    LaunchedEffect(project.clips.size) {
        val isMore = project.clips.size > count
        count = project.clips.size
        if (!isMore) return@LaunchedEffect
        val target = (gutter + model.playhead * pps - scroll.viewportSize / 3f).roundToInt().coerceAtLeast(0)
        if (reduce) scroll.scrollTo(target) else scroll.animateScrollTo(target)
    }

    Row(Modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f).horizontalScroll(scroll)) {
            // Past the last clip there is room for a finger on its handle.
            Column(Modifier.padding(start = Spacing.m, end = Spacing.xl, top = GAP, bottom = GAP), verticalArrangement = Arrangement.spacedBy(GAP)) {
                Ruler(model, seconds, total, rulerHeight)
                Box(Modifier.width(total).height(CLIP_HEIGHT)) {
                    project.intro?.let { intro ->
                        BookendBlock(tr("Intro"), SECOND * intro.duration.toFloat(), 0.dp) { model.toolTapped(VideoTool.bookends) }
                    }
                    project.outro?.let { outro ->
                        BookendBlock(tr("Outro"), SECOND * outro.duration.toFloat(), SECOND * (project.duration - outro.duration).toFloat()) {
                            model.toolTapped(VideoTool.bookends)
                        }
                    }
                    val starts = project.clipStartTimes
                    project.clips.forEachIndexed { index, clip ->
                        val key = clip.source.localIdentifier + clip.kind
                        LaunchedEffect(key) {
                            if (thumbnails[key] == null) {
                                withContext(Dispatchers.IO) { MediaProbe.thumbnail(context, clip, 80) }?.let { thumbnails[key] = it.asImageBitmap() }
                            }
                        }
                        ClipCell(
                            model, clip, index, thumbnails[key],
                            x = SECOND * starts.getOrElse(index) { 0.0 }.toFloat(),
                            width = SECOND * clip.duration.toFloat(),
                            pps = pps,
                        )
                    }
                }
                if (project.layers.isNotEmpty()) TextLane(model, project.layers, total)
            }
            // Playhead.
            val x = with(density) { (gutter + model.playhead * pps).toFloat().toDp() } - 1.dp
            Box(Modifier.matchParentSize().padding(vertical = GAP)) {
                Box(Modifier.offset(x = x).width(2.dp).fillMaxHeight().shadow(3.dp, spotColor = p.accent, ambientColor = p.accent).background(p.accent))
            }
        }
        val label = tr("Add photos or clips")
        Box(
            Modifier
                .padding(start = Spacing.xs, end = Spacing.s, top = GAP + rulerHeight + GAP)
                .size(TOUCH, CLIP_HEIGHT)
                .pressClickable(enabled = !isAdding) { model.pause(); pick() }
                .clip(RoundedCornerShape(8.dp))
                .background(p.surfaceRaised)
                .border(1.dp, p.accent.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            if (isAdding) GoldProgressRing(null, size = 20.dp) else Icon(AurumIcons.plus, null, tint = p.accent, modifier = Modifier.size(22.dp))
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun Ruler(model: VideoEditorModel, seconds: Int, width: Dp, height: Dp) {
    val p = LocalPalette.current
    val density = LocalDensity.current
    val pps = with(density) { SECOND.toPx() }
    val label = tr("Playhead")
    Box(
        Modifier
            .width(width)
            .height(height)
            .pointerInput(model) {
                detectTapGestures { model.seek(it.x / pps.toDouble()); model.selectClipAtPlayhead() }
            }
            .pointerInput(model) {
                detectHorizontalDragGestures(
                    onDragEnd = { model.selectClipAtPlayhead() },
                ) { change, _ -> model.seek(change.position.x / pps.toDouble()) }
            }
            .semantics {
                contentDescription = label
                stateDescription = timecode(model.playhead)
                progressBarRangeInfo = ProgressBarRangeInfo(model.playhead.toFloat(), 0f..max(0.01f, model.duration.toFloat()))
                setProgress { value -> model.seek(value.toDouble()); true }
            },
    ) {
        for (s in 0 until seconds) {
            Column(Modifier.offset(x = SECOND * s)) {
                Box(Modifier.width(1.dp).height(if (s % 5 == 0) 8.dp else 5.dp).background(if (s % 5 == 0) p.textTertiary else p.hairline))
                if (s % 5 == 0) Text(timecode(s.toDouble()), style = AurumType.label, color = p.textTertiary, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun BookendBlock(title: String, width: Dp, x: Dp, onTap: () -> Unit) {
    val p = LocalPalette.current
    Box(
        Modifier
            .offset(x = x + 1.dp)
            .width(max(width.value - 2f, 8f).dp)
            .height(CLIP_HEIGHT)
            .clip(RoundedCornerShape(8.dp))
            .background(p.surfaceRaised)
            .border(1.dp, p.accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onTap),
        contentAlignment = Alignment.Center,
    ) {
        Text(title, style = AurumType.label, color = p.accent, maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

/** One clip: its first frame, a speed badge, a mark for the transition into it, and trim handles when selected. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun ClipCell(model: VideoEditorModel, clip: Clip, index: Int, image: ImageBitmap?, x: Dp, width: Dp, pps: Float) {
    val p = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val selected = model.selectedClipID == clip.id
    val borderColor by animateColorAsState(if (selected) p.accent else p.hairline, motion(), label = "clipBorder")
    val length = "%.1f".format(clip.duration)
    val label = if (clip.kind == Clip.Kind.video) tr("Clip %lld, %@ seconds", index + 1, length) else tr("Photo %lld, %@ seconds", index + 1, length)
    val earlier = tr("Move earlier")
    val later = tr("Move later")
    val cellWidth = max(width.value - 2f, 8f).dp
    Box(
        Modifier
            .offset(x = x + 1.dp)
            .width(cellWidth)
            .height(CLIP_HEIGHT)
            // Its handles reach over the neighbours.
            .zIndex(if (selected) 1f else 0f)
            .aurumEntrance(index, distance = 8.dp),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .then(if (selected) Modifier.shadow(6.dp, RoundedCornerShape(8.dp), spotColor = p.accent, ambientColor = p.accent) else Modifier)
                .clip(RoundedCornerShape(8.dp))
                .background(p.surfaceRaised)
                .border(if (selected) 2.dp else 1.dp, borderColor, RoundedCornerShape(8.dp))
                .clickable(role = Role.Button) {
                    model.selectedClipID = clip.id
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                .semantics {
                    contentDescription = label
                    this.selected = selected
                    customActions = listOf(
                        CustomAccessibilityAction(earlier) { model.selectedClipID = clip.id; model.moveSelectedClip(-1); true },
                        CustomAccessibilityAction(later) { model.selectedClipID = clip.id; model.moveSelectedClip(1); true },
                    )
                },
        ) {
            if (image != null) Image(image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            val badge = clip.speed != 1.0 || clip.isReversed || (clip.volume == 0.0 && clip.kind == Clip.Kind.video)
            if (badge) {
                Row(
                    Modifier.align(Alignment.BottomStart).padding(4.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (clip.speed != 1.0) Text(speedLabel(clip.speed), style = AurumType.label, color = p.textPrimary)
                    if (clip.isReversed) Icon(VideoIcons.reverse, null, tint = p.textPrimary, modifier = Modifier.size(10.dp))
                    if (clip.volume == 0.0 && clip.kind == Clip.Kind.video) Icon(VideoIcons.muted, null, tint = p.textPrimary, modifier = Modifier.size(10.dp))
                }
            }
        }
        if (clip.transitionIn != Transition.Cut) {
            Box(Modifier.align(Alignment.CenterStart).offset(x = (-4).dp).size(8.dp).graphicsLayer { rotationZ = 45f }.background(p.accent))
        }
        if (selected) {
            // Mostly outside, so a short clip keeps a middle to tap.
            val inside = min(14f, cellWidth.value / 4).dp
            TrimHandle(model, clip, leading = true, pps = pps, inside, Modifier.align(Alignment.CenterStart).offset(x = inside - TOUCH))
            TrimHandle(model, clip, leading = false, pps = pps, inside, Modifier.align(Alignment.CenterEnd).offset(x = TOUCH - inside))
        }
    }
}

/** A gold handle that drags the clip's in or out point. Its touch area lies on the clip's edge with [inside] of it over the clip. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun TrimHandle(model: VideoEditorModel, clip: Clip, leading: Boolean, pps: Float, inside: Dp, modifier: Modifier) {
    val p = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    Box(
        modifier
            .width(TOUCH)
            .height(CLIP_HEIGHT)
            .pointerInput(clip.id, leading) {
                var base: Pair<Double, Double>? = null
                var dragged = 0f
                detectDragGestures(
                    onDragStart = {
                        val c = model.selectedClip ?: return@detectDragGestures
                        base = c.trimStart to c.trimEnd
                        dragged = 0f
                        model.beginInteraction()
                    },
                    onDragEnd = {
                        base = null
                        model.endInteraction()
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    },
                    onDragCancel = {
                        base = null
                        model.endInteraction()
                    },
                ) { change, amount ->
                    change.consume()
                    val b = base ?: return@detectDragGestures
                    dragged += amount.x
                    val delta = dragged / pps * clip.speed
                    var s = b.first
                    var e = b.second
                    when {
                        leading && !clip.isReversed -> s = b.first + delta
                        leading && clip.isReversed -> e = b.second - delta
                        !leading && !clip.isReversed -> e = b.second + delta
                        else -> s = b.first - delta
                    }
                    model.trimSelected(s, e)
                }
            },
        contentAlignment = if (leading) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.offset(x = (inside - 3.dp) * (if (leading) -1 else 1)).width(6.dp).height(CLIP_HEIGHT * 0.55f).clip(CircleShape).background(p.accent))
    }
}

/** The texts over time, each with its words. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun TextLane(model: VideoEditorModel, layers: List<TimedLayer>, width: Dp) {
    val p = LocalPalette.current
    val hint = tr("Your words")
    Box(Modifier.width(width).height(TOUCH)) {
        for (layer in layers) {
            val isSelected = model.selectedLayerID == layer.id
            val words = (layer.overlay.content as? OverlayContent.Text)?.text?.text?.ifBlank { hint }
            val label = if (words != null) tr("Text: %@", words) else tr("Layer")
            val shape = RoundedCornerShape(8.dp)
            Box(
                Modifier
                    .zIndex(if (isSelected) 1f else 0f)
                    .offset(x = SECOND * layer.start.toFloat())
                    .width(max((SECOND * (layer.end - layer.start).toFloat()).value, 24f).dp)
                    .fillMaxHeight()
                    .clickable(role = Role.Button, interactionSource = null, indication = null) { model.selectText(layer.id) }
                    .semantics { contentDescription = label; selected = isSelected },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 1.dp, vertical = 5.dp)
                        .fillMaxHeight()
                        .clip(shape)
                        .background(p.surfaceRaised)
                        .border(if (isSelected) 2.dp else 1.dp, if (isSelected) p.accent else p.textTertiary.copy(alpha = 0.6f), shape)
                        .padding(horizontal = Spacing.xs),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (words != null) {
                        Text(
                            words.replace('\n', ' '), style = AurumType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (isSelected) p.accent else p.textSecondary, modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                }
            }
        }
    }
}
