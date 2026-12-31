package com.aurum.app.ui.video

import android.content.Context
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.util.UnstableApi
import com.aurum.app.imaging.OverlayPainter
import com.aurum.app.l10n.tr
import com.aurum.app.ui.AppViewModel
import com.aurum.app.ui.Screen
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.BusyVeil
import com.aurum.app.ui.common.FlowHeader
import com.aurum.app.ui.common.GoldButton
import com.aurum.app.ui.common.GoldProgressRing
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.LARGE_TYPE
import com.aurum.app.ui.common.QuietState
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.common.aurumSheetIn
import com.aurum.app.ui.common.aurumSheetOut
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.common.rememberTickingScrollState
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing
import com.aurum.app.video.MediaProbe
import com.aurum.app.video.PickedMedia
import com.aurum.core.MediaSelection
import com.aurum.core.Seconds
import com.aurum.core.VideoDraft
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The video editor (iOS `VideoEditorView`): the player on top, a timeline of
 * clips sized by their length with trim handles and the playhead, then a
 * tool sheet and the tool rail. With no project it first asks for photos and
 * clips with the system picker.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoEditorScreen(model: AppViewModel, draft: VideoDraft?) {
    if (draft == null) PickMedia(model) else Editor(model, draft)
}

internal fun Context.selectionNotice(selection: MediaSelection<*>): String? = when {
    selection.skipped == 0 -> null
    selection.unreadable -> this.tr("None of the selected items could be opened.")
    selection.skipped == 1 -> this.tr("One item couldn't be opened")
    else -> this.tr("%lld items couldn't be opened", selection.skipped)
}

/** Opens the system picker for photos and clips and reads what is picked, in picking order. */
@Composable
private fun rememberClipPicker(onStart: () -> Unit, onPicked: (MediaSelection<PickedMedia>) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) onStart()
        scope.launch { onPicked(withContext(Dispatchers.IO) { MediaProbe.probeAll(context, uris) }) }
    }
    return { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
}

/** Asks for photos and clips, in picking order, and builds a plain timeline from them. */
@Composable
private fun PickMedia(model: AppViewModel) {
    val p = LocalPalette.current
    val context = LocalContext.current
    var probing by remember { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var waiting by rememberSaveable { mutableStateOf(false) }
    val launch = rememberClipPicker(onStart = {
        waiting = false
        probing = true
    }) { picked ->
        probing = false
        if (model.screen != Screen.Video(null)) return@rememberClipPicker
        when {
            picked.cancelled -> model.closeFlow()
            picked.unreadable -> failed = true
            else -> model.openVideo(MediaProbe.project(picked.items), context.selectionNotice(picked))
        }
    }
    fun choose() {
        failed = false
        waiting = true
        launch()
    }
    // The system picker may still be open when the activity is recreated.
    LaunchedEffect(Unit) { if (!waiting && !failed && !probing) choose() }
    Box(Modifier.fillMaxSize().background(p.background).statusBarsPadding(), contentAlignment = Alignment.Center) {
        if (failed) {
            QuietState(tr("Couldn't build the video"), tr("None of the selected items could be opened."), Modifier.aurumEntrance()) {
                GoldButton(tr("Choose photos and clips"), onClick = ::choose, compact = true)
            }
        }
        IconAction(AurumIcons.close, tr("Close"), { model.closeFlow() }, Modifier.align(Alignment.TopStart).padding(Spacing.xs))
        if (probing) BusyVeil(null)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun Editor(app: AppViewModel, draft: VideoDraft) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val model = remember(draft.id) { VideoEditorModel(context, app.container, draft) }
    DisposableEffect(model) { onDispose { model.close() } }
    // The system may end the app any time after it leaves the screen.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.keep(withPoster = true) }
    // Every change is kept, so leaving asks nothing.
    BackHandler(enabled = !model.isExportPresented) { app.closeFlow() }

    // Keep reading even if the keyboard hides the timeline. Ignore a result after leaving this edit.
    var isAdding by remember { mutableStateOf(false) }
    val addClips = rememberClipPicker(onStart = { isAdding = true }) { picked ->
        isAdding = false
        if ((app.screen as? Screen.Video)?.draft?.id != draft.id) return@rememberClipPicker
        context.selectionNotice(picked)?.let { app.videoNotice = it }
        model.addClips(picked.items)
    }

    // The keyboard needs the room; what is being written stays in sight above it.
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    // Large type needs the header for its words; undo and redo then sit beside the play button.
    val isLarge = density.fontScale > LARGE_TYPE
    val isWriting by remember(density) { derivedStateOf { keyboard.getBottom(density) > 0 } }

    Box(Modifier.fillMaxSize().background(p.background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            FlowHeader(tr("Video"), app::closeFlow) {
                if (!isLarge) History(model)
                GoldButton(tr("Export"), onClick = model::presentExport, compact = true, enabled = model.project.clips.isNotEmpty())
            }
            AnimatedVisibility(app.videoNotice != null, enter = aurumSheetIn(), exit = aurumSheetOut()) {
                // Keeps its words while it slides away.
                var words by remember { mutableStateOf(app.videoNotice.orEmpty()) }
                app.videoNotice?.let { words = it }
                NoticeBanner(words, onClose = { app.videoNotice = null })
            }
            PlayerArea(model, Modifier.weight(1f).fillMaxWidth())
            if (!isWriting) {
                Transport(model, withHistory = isLarge)
                Timeline(model, isAdding, onAdd = addClips)
            }
            val tool = model.activeTool
            AnimatedVisibility(tool != null && !tool.isAction, enter = aurumSheetIn(), exit = aurumSheetOut()) {
                // Keeps showing the last tool while the sheet slides away.
                var shown by remember { mutableStateOf(tool) }
                if (tool != null) shown = tool
                shown?.let { t ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 324.dp)
                            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                            .background(p.surface)
                            .verticalScroll(rememberScrollState())
                            .padding(top = Spacing.s),
                    ) { VideoToolSheet(t, model) }
                }
            }
            // A text in hand has its own way out, and needs the room more.
            if (!isWriting && model.selectedLayer == null) ToolRail(model)
        }

        AnimatedVisibility(model.isExportPresented, enter = fadeIn(motion()), exit = fadeOut(motion())) {
            VideoExportSheet(app, model, onDismiss = { model.isExportPresented = false })
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun History(model: VideoEditorModel) {
    IconAction(AurumIcons.undo, tr("Undo"), model::undo, enabled = model.canUndo)
    IconAction(AurumIcons.redo, tr("Redo"), model::redo, enabled = model.canRedo)
}

/** A message about this video. It stays until it is read and closed. */
@Composable
private fun NoticeBanner(text: String, onClose: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.m, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(p.surfaceRaised)
            .border(1.dp, p.accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(start = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text, style = AurumType.caption, color = p.textPrimary,
            modifier = Modifier.weight(1f).padding(vertical = Spacing.xs).semantics { liveRegion = LiveRegionMode.Polite },
        )
        IconAction(AurumIcons.close, tr("Dismiss message"), onClose)
    }
}

// ---------------------------------------------------------------- player

/** The preview letterboxed in the project's aspect, with the text drawn live on top. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun PlayerArea(model: VideoEditorModel, modifier: Modifier) {
    val p = LocalPalette.current
    val preview = model.preview
    if (preview.failed) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.m),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                Text(
                    tr("This video couldn't be previewed."), style = AurumType.body, color = p.textSecondary,
                    textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                GoldButton(tr("Try again"), onClick = model::retryPreview, compact = true)
            }
        }
        return
    }
    val context = LocalContext.current
    val density = LocalDensity.current
    val painter = remember { OverlayPainter(context) }
    val hint = tr("Your words")
    val playLabel = if (model.isPlaying) tr("Pause") else tr("Play")
    val previewLabel = tr("Video preview")
    var frame by remember { mutableStateOf(Offset.Zero to Size(1f, 1f)) }
    BoxWithConstraints(
        modifier
            .padding(horizontal = Spacing.m, vertical = Spacing.s)
            .pointerInput(model) { videoTextGestures(model, painter, hint) { frame } },
        contentAlignment = Alignment.Center,
    ) {
        val ratio = (model.project.aspect.ratio ?: (9.0 / 16.0)).toFloat()
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val fitW = min(boxW, boxH * ratio)
        val targetW by animateFloatAsState(fitW, motion(320), label = "playerW")
        // Never taller than its place while the size settles.
        val shownW = min(targetW, fitW)
        val shownH = shownW / ratio
        SideEffect { frame = Offset((boxW - shownW) / 2, (boxH - shownH) / 2) to Size(max(shownW, 1f), max(shownH, 1f)) }
        Box(
            Modifier
                .size(with(density) { shownW.toDp() }, with(density) { shownH.toDp() })
                .clip(RoundedCornerShape(10.dp))
                .background(Color.Black)
                .semantics {
                    contentDescription = previewLabel
                    if (preview.canPlay) onClick(label = playLabel) { model.togglePlay(); true }
                },
        ) {
            if (preview.showsPicture) {
                AndroidView(
                    factory = { TextureView(it).also { view -> model.player.setVideoTextureView(view) } },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { view -> model.player.clearVideoTextureView(view) },
                )
            }
            VideoTextStage(model, painter, Modifier.fillMaxSize())
        }
        if (preview.isBuilding && !preview.showsPicture) GoldProgressRing(null, size = 36.dp)
    }
}

// ---------------------------------------------------------------- transport

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun Transport(model: VideoEditorModel, withHistory: Boolean) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = Spacing.s), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        IconAction(if (model.isPlaying) VideoIcons.pause else VideoIcons.play, if (model.isPlaying) tr("Pause") else tr("Play"), model::togglePlay, enabled = model.preview.canPlay)
        Text("${timecode(model.playhead)} / ${timecode(model.duration)}", style = AurumType.caption, color = p.textSecondary)
        Spacer(Modifier.weight(1f))
        AnimatedVisibility(model.preview.isBuilding, enter = fadeIn(motion()), exit = fadeOut(motion())) {
            val label = tr("Updating preview")
            GoldProgressRing(null, size = 20.dp, modifier = Modifier.semantics { contentDescription = label })
        }
        if (withHistory) Row { History(model) }
    }
}

/** "m:ss" for a time in seconds. */
fun timecode(seconds: Seconds): String {
    val total = floor(max(0.0, seconds)).toInt()
    return "%d:%02d".format(total / 60, total % 60)
}

// ---------------------------------------------------------------- tool rail

/** The tools. The last one in sight is always cut in half and fades out, so it shows that more follow. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun ToolRail(model: VideoEditorModel) {
    val p = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val scroll = rememberTickingScrollState()
    val narrowest = 66.dp * max(1f, LocalDensity.current.fontScale * 0.85f)
    BoxWithConstraints(
        Modifier.fillMaxWidth().background(p.background).drawWithContent {
            drawContent()
            val fade = 36.dp.toPx()
            val clear = p.background.copy(alpha = 0f)
            if (scroll.value > 0) drawRect(Brush.horizontalGradient(listOf(p.background, clear), 0f, fade), size = Size(fade, size.height))
            if (scroll.value < scroll.maxValue) {
                drawRect(Brush.horizontalGradient(listOf(clear, p.background), size.width - fade, size.width), Offset(size.width - fade, 0f), Size(fade, size.height))
            }
        },
    ) {
        val whole = max(2f, floor(maxWidth / narrowest - 0.5f))
        val each = maxWidth / (whole + 0.5f)
        Row(Modifier.horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
            VideoTool.entries.forEachIndexed { index, tool ->
                val available = model.isToolAvailable(tool)
                val active = model.activeTool == tool
                val tint by animateColorAsState(if (active) p.accent else p.textSecondary, motion(), label = "toolTint")
                Column(
                    Modifier
                        .widthIn(min = each)
                        .heightIn(min = 68.dp)
                        .aurumEntrance(index, distance = 8.dp)
                        .graphicsLayer { alpha = if (available) 1f else 0.4f }
                        .pressClickable(enabled = available) {
                            val acted = model.toolTapped(tool)
                            haptics.performHapticFeedback(if (acted) HapticFeedbackType.TextHandleMove else HapticFeedbackType.LongPress)
                        }
                        .semantics { selected = active }
                        .padding(horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(toolIcon(tool), null, tint = tint, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.height(4.dp))
                    Text(tr(tool.titleKey), style = AurumType.caption, color = tint, maxLines = 1)
                }
            }
        }
    }
}

private fun toolIcon(tool: VideoTool) = when (tool) {
    VideoTool.trim -> VideoIcons.trim
    VideoTool.split -> VideoIcons.split
    VideoTool.speed -> VideoIcons.speed
    VideoTool.reverse -> VideoIcons.reverse
    VideoTool.volume -> VideoIcons.volume
    VideoTool.transition -> VideoIcons.transition
    VideoTool.music -> VideoIcons.music
    VideoTool.text -> VideoIcons.text
    VideoTool.effects -> VideoIcons.effects
    VideoTool.look -> VideoIcons.look
    VideoTool.bookends -> VideoIcons.bookends
    VideoTool.aspect -> VideoIcons.aspect
}

/** "1.5×" with up to two decimals, as on iOS. */
fun speedLabel(speed: Double): String {
    val s = if (speed == floor(speed)) "%d".format(speed.toInt()) else "%.2f".format(speed).trimEnd('0').trimEnd('.', ',')
    return "$s×"
}
