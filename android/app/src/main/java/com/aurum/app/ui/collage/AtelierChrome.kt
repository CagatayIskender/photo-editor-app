package com.aurum.app.ui.collage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.aurum.app.collage.AtelierSession
import com.aurum.app.data.Prefs
import com.aurum.app.ui.common.AmbientGlow
import com.aurum.app.ui.common.DialSound
import com.aurum.app.ui.common.FlowHeader
import com.aurum.app.ui.common.LocalDialSound
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing

/**
 * The shared frame of the collage, carousel and 3D Motion screens: onyx with
 * an ambient glow, header on top, controls below. Keeps the work whenever the
 * app leaves the screen, as the system may end it any time after that.
 */
@Composable
internal fun AtelierScaffold(
    title: String,
    session: AtelierSession,
    prefs: Prefs,
    onClose: () -> Unit,
    action: @Composable () -> Unit,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { session.keep(withPicture = true) }
    val sound = remember { DialSound(prefs) }
    DisposableEffect(sound) { onDispose { sound.release() } }
    CompositionLocalProvider(LocalDialSound provides sound) {
        Box(Modifier.fillMaxSize().background(p.background)) {
            AmbientGlow(Modifier.fillMaxSize(), intensity = 0.4f)
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                FlowHeader(title, onClose) { action() }
                content()
            }
        }
    }
}

/** A raised bar for the controls, with a gold hairline on its top edge. Rows that scroll or turn run to the edges; the rest keep their own margin. */
@Composable
internal fun AtelierControls(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(p.surface)
            .drawBehind {
                drawLine(p.accent.copy(alpha = 0.35f), Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1f)
            }
            .padding(vertical = Spacing.s),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.s),
        content = content,
    )
}

/** Keeps the status line a steady height so the canvas above does not jump. */
@Composable
internal fun StatusSlot(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = Spacing.m),
        contentAlignment = Alignment.CenterStart,
    ) { content() }
}
