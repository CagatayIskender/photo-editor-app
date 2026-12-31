package com.aurum.app.ui.studio

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.aurum.app.l10n.tr
import com.aurum.app.ui.AppViewModel
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.DialSound
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.LocalDialSound
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.aurumRiseIn
import com.aurum.app.ui.common.isShortScreen
import com.aurum.app.ui.common.isSideBySide
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.rememberTickingScrollState
import com.aurum.app.ui.common.sidePanelWidth
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing

@Composable
fun StudioScreen(model: AppViewModel, session: StudioSession) {
    fun leave() = model.closeStudio(session)
    fun close() {
        if (session.isChoosingLook && !session.isLookSheetFirst) session.closeLookSheet()
        else session.requestClose(::leave)
    }

    // Registered before the panels, enlarged frame and export, which get first refusal.
    BackHandler(enabled = session.export == null, onBack = ::close)
    // The app may be closed any time after this.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { session.keep(withPicture = true) }
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().background(p.background)) {
        if (session.saveFailed && session.export == null) {
            Row(Modifier.fillMaxWidth().background(p.surfaceRaised).statusBarsPadding().padding(horizontal = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Changes not saved"), style = AurumType.body, color = p.textPrimary, modifier = Modifier.weight(1f))
                TextAction(tr("Try again"), { session.keep(withPicture = true) })
            }
        }
        StudioContent(session, ::close)
    }
    if (session.confirmExit) {
        AlertDialog(
            onDismissRequest = session::cancelExit,
            containerColor = p.surfaceRaised,
            title = { Text(tr("Close without saving changes?"), style = AurumType.title, color = p.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    Text(tr("Your latest changes couldn't be saved. Try again before closing."), color = p.textSecondary)
                    Text(tr("Your latest changes will be lost."), color = p.textPrimary)
                }
            },
            confirmButton = { TextAction(tr("Try again"), { session.requestClose(::leave, retry = true) }) },
            dismissButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextAction(tr("Close without saving"), { if (session.confirmExit) leave() })
                    TextAction(tr("Cancel"), session::cancelExit)
                }
            },
        )
    }
}

@Composable
private fun StudioContent(session: StudioSession, onClose: () -> Unit) {
    val source = session.document.source.pixelSize
    Crossfade(session.isChoosingLook, animationSpec = motion(520), label = "lookSheet") { choosing ->
        when {
            !choosing -> {
                val sound = remember(session) { DialSound(session.container.prefs) }
                DisposableEffect(sound) { onDispose { sound.release() } }
                CompositionLocalProvider(LocalDialSound provides sound) { Editor(session, onClose) }
            }
            session.loadFailed -> Box(Modifier.fillMaxSize().background(LocalPalette.current.background).statusBarsPadding()) {
                IconAction(AurumIcons.close, tr("Close"), onClose)
                Text(tr("This photo couldn't be opened."), style = AurumType.body, color = LocalPalette.current.textTertiary, modifier = Modifier.align(Alignment.Center))
            }
            else -> ContactSheet(
                session.lookSheet, session.lookSheet?.aspect ?: source.aspectRatio, session.catalog.looks.size,
                onKeep = session::keepLook, onShowAll = session::closeLookSheet, onClose = onClose,
            )
        }
    }
}

/** The tallest panel at the usual text size: the search among the looks, with its dial. */
private val TALLEST_PANEL = 366.dp

@Composable
private fun Editor(session: StudioSession, onClose: () -> Unit) {
    val p = LocalPalette.current

    Box(Modifier.fillMaxSize().background(p.background)) {
        val inside = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
        if (isSideBySide()) {
            // Held sideways the photo has the full height, and everything else stands beside it.
            Row(inside) {
                PhotoCanvas(session, Modifier.weight(1f).fillMaxHeight().padding(vertical = Spacing.xs))
                VerticalDivider(color = p.hairline, thickness = 0.5.dp)
                Column(Modifier.width(sidePanelWidth()).fillMaxHeight()) {
                    TopBar(session, onClose)
                    BoxWithConstraints(Modifier.weight(1f)) {
                        // The dial rests at the bottom for every tool, where the thumb is.
                        Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight), contentAlignment = Alignment.BottomCenter) {
                            ToolPanel(session)
                        }
                    }
                }
                VerticalDivider(color = p.hairline, thickness = 0.5.dp)
                ToolColumn(session)
            }
        } else {
            Column(inside) {
                TopBar(session, onClose)
                PhotoCanvas(session, Modifier.weight(1f).fillMaxWidth())
                HorizontalDivider(color = p.hairline, thickness = 0.5.dp)
                // Taller with large text, as long as the photo keeps half the screen.
                val tallest = maxOf(320.dp, minOf(TALLEST_PANEL * LocalDensity.current.fontScale, (LocalConfiguration.current.screenHeightDp / 2).dp))
                Box(Modifier.fillMaxWidth().heightIn(min = 196.dp, max = tallest).verticalScroll(rememberScrollState())) { ToolPanel(session) }
                ToolRail(session)
            }
        }

        // Kept while it fades out, after the session has let go of it.
        val export = session.export
        val lastExport = remember(session) { arrayOfNulls<ExportSession>(1) }
        if (export != null) lastExport[0] = export
        AnimatedVisibility(export != null, enter = fadeIn(motion()), exit = fadeOut(motion())) {
            lastExport[0]?.let { ExportFlow(it, onDismiss = session::closeExport) }
        }
    }
}

@Composable
private fun TopBar(session: StudioSession, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        IconAction(AurumIcons.close, tr("Close"), onClose)
        Spacer(Modifier.weight(1f))
        IconAction(AurumIcons.undo, tr("Undo"), session::undo, enabled = session.canUndo)
        IconAction(AurumIcons.redo, tr("Redo"), session::redo, enabled = session.canRedo)
        Spacer(Modifier.width(4.dp))
        TextAction(tr("Export"), session::openExport, enabled = session.preview != null)
    }
}

/** The controls of the tool in hand. */
@Composable
private fun ToolPanel(session: StudioSession) {
    val rise = aurumRiseIn()
    val leave = fadeOut(motion(120))
    AnimatedContent(session.tool, transitionSpec = { rise togetherWith leave using null }, contentAlignment = Alignment.BottomCenter, label = "tool") { tool ->
        when (tool) {
            StudioTool.fixes -> FixesPanel(session)
            StudioTool.looks -> LooksPanel(session)
            StudioTool.adjust -> AdjustPanel(session)
            StudioTool.retouch -> RetouchPanel(session)
            StudioTool.crop -> CropPanel(session)
            StudioTool.text -> TextPanel(session)
            StudioTool.stickers -> StickersPanel(session)
        }
    }
}

/** The tools as icons with names: spread across the width when they fit, scrolling sideways when they don't. */
@Composable
private fun ToolRail(session: StudioSession) {
    val gap = if (isShortScreen()) 4.dp else 8.dp
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val rowWidth = maxWidth
        Row(
            Modifier.horizontalScroll(rememberTickingScrollState()).widthIn(min = rowWidth).padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) { for (tool in StudioTool.entries) ToolTab(session, tool, Modifier.widthIn(min = 48.dp), PaddingValues(horizontal = 4.dp, vertical = gap)) }
    }
}

/** The same tools down the side of a screen held sideways. */
@Composable
private fun ToolColumn(session: StudioSession) {
    BoxWithConstraints(Modifier.fillMaxHeight()) {
        val columnHeight = maxHeight
        Column(
            // As wide as the longest name.
            Modifier.width(IntrinsicSize.Max).verticalScroll(rememberScrollState()).heightIn(min = columnHeight).padding(horizontal = 4.dp),
            verticalArrangement = Arrangement.SpaceEvenly,
        ) { for (tool in StudioTool.entries) ToolTab(session, tool, Modifier.fillMaxWidth().widthIn(min = 56.dp).heightIn(min = 48.dp), PaddingValues(horizontal = 4.dp, vertical = 2.dp), gap = 2.dp) }
    }
}

@Composable
private fun ToolTab(session: StudioSession, tool: StudioTool, modifier: Modifier, padding: PaddingValues, gap: Dp = 4.dp) {
    val p = LocalPalette.current
    val isSelected = session.tool == tool
    val tint by animateColorAsState(if (isSelected) p.accent else p.textTertiary, motion(), label = "toolTint")
    val mark by animateFloatAsState(if (isSelected) 1f else 0f, motion(700), label = "toolMark")
    Column(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Tab) { session.tool = tool }
            .semantics { selected = isSelected }
            // A gold line that draws outwards from the middle.
            .drawBehind {
                val half = 9.dp.toPx() * mark
                val y = size.height - 1.dp.toPx()
                if (half > 0f) drawLine(p.accent, Offset(size.width / 2 - half, y), Offset(size.width / 2 + half, y), 1.5.dp.toPx(), StrokeCap.Round)
            }
            .padding(padding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically),
    ) {
        // A dot when something in this photo is worth putting right.
        val waits = tool == StudioTool.fixes && session.hasNotableFix
        Icon(
            tool.icon, null, tint = tint,
            modifier = Modifier.size(22.dp).drawBehind { if (waits) drawCircle(p.accent, 2.5.dp.toPx(), Offset(size.width + 2.dp.toPx(), 2.dp.toPx())) },
        )
        Text(tr(tool.titleKey), style = AurumType.caption, color = tint, maxLines = 1, softWrap = false)
    }
}

private val StudioTool.icon
    get() = when (this) {
        StudioTool.fixes -> AurumIcons.sparkle
        StudioTool.looks -> AurumIcons.looks
        StudioTool.adjust -> AurumIcons.adjust
        StudioTool.retouch -> AurumIcons.face
        StudioTool.crop -> AurumIcons.crop
        StudioTool.text -> AurumIcons.text
        StudioTool.stickers -> AurumIcons.sticker
    }
