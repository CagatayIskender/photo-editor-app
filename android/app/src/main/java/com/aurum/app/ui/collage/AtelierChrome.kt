package com.aurum.app.ui.collage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.aurum.app.collage.AtelierSession
import com.aurum.app.data.Prefs
import com.aurum.app.ui.common.AmbientGlow
import com.aurum.app.ui.common.DialSound
import com.aurum.app.ui.common.FlowHeader
import com.aurum.app.ui.common.LARGE_TYPE
import com.aurum.app.ui.common.LocalDialSound
import com.aurum.app.ui.common.isSideBySide
import com.aurum.app.ui.common.sidePanelWidth
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing

/**
 * The shared frame of the collage, carousel and 3D Motion screens: onyx with
 * an ambient glow, header on top, controls below; on a screen held sideways the
 * [picture] has the full height and the rest stands beside it. Keeps the work whenever
 * the app leaves the screen, as the system may end it any time after that.
 */
@Composable
internal fun AtelierScaffold(
    title: String,
    session: AtelierSession,
    prefs: Prefs,
    onClose: () -> Unit,
    action: @Composable () -> Unit,
    picture: @Composable (Modifier) -> Unit,
    controls: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { session.keep(withPicture = true) }
    val sound = remember { DialSound(prefs) }
    DisposableEffect(sound) { onDispose { sound.release() } }
    CompositionLocalProvider(LocalDialSound provides sound) {
        Box(Modifier.fillMaxSize().background(p.background)) {
            AmbientGlow(Modifier.fillMaxSize(), intensity = 0.4f)
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                if (isSideBySide()) {
                    Row(Modifier.fillMaxSize()) {
                        picture(Modifier.weight(1f).fillMaxHeight())
                        Column(Modifier.width(sidePanelWidth()).fillMaxHeight().background(p.surface)) {
                            FlowHeader(title, onClose) { action() }
                            Spacer(Modifier.weight(1f))
                            controls()
                        }
                    }
                } else {
                    CompositionLocalProvider(LocalControlsLimit provides maxHeight / 2) {
                        Column(Modifier.fillMaxSize()) {
                            FlowHeader(title, onClose) { action() }
                            picture(Modifier.weight(1f).fillMaxWidth())
                            controls()
                        }
                    }
                }
            }
        }
    }
}

/** How tall the controls may get. Past it they scroll, so that a small screen or large type never pushes the picture out. */
private val LocalControlsLimit = compositionLocalOf { Dp.Infinity }

/** A raised bar for the controls, with a gold hairline on its top edge. Rows that scroll or turn run to the edges; the rest keep their own margin. */
@Composable
internal fun AtelierControls(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = LocalControlsLimit.current)
            .background(p.surface)
            .drawBehind {
                drawLine(p.accent.copy(alpha = 0.35f), Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1f)
            }
            .verticalScroll(rememberScrollState())
            .padding(vertical = Spacing.s),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
        content = content,
    )
}

/** A sentence with its buttons after it, or below it in large type. */
@Composable
internal fun WithActions(modifier: Modifier = Modifier, text: @Composable () -> Unit, actions: @Composable () -> Unit) {
    if (LocalDensity.current.fontScale > LARGE_TYPE) {
        Column(modifier.fillMaxWidth()) {
            text()
            Row(Modifier.align(Alignment.End)) { actions() }
        }
    } else {
        Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Box(Modifier.weight(1f)) { text() }
            Row { actions() }
        }
    }
}

/** Keeps the status line a steady height so the canvas above does not jump. */
@Composable
internal fun StatusSlot(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = Spacing.m, vertical = Spacing.xs),
        contentAlignment = Alignment.CenterStart,
    ) { content() }
}
