package com.aurum.app.ui.studio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.ui.common.CrownBadge
import com.aurum.app.ui.common.FilmDial
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.FaceRetouch
import com.aurum.core.PhotoTouch
import com.aurum.core.RetouchControl
import com.aurum.core.RetouchSettings
import com.aurum.core.touch
import com.aurum.core.withoutTouch

/**
 * The eraser, and face retouching one control at a time, like Adjust (the iOS
 * RetouchSheet). The eraser fills what is brushed over from its surroundings.
 * "Natural" sets a subtle starting point in one tap. Settings apply to every
 * face. Retouch is for members: it can be tried freely, and membership is
 * asked for only at export.
 */
@Composable
fun RetouchPanel(session: StudioSession) {
    val p = LocalPalette.current
    var control by rememberSaveable { mutableStateOf(RetouchControl.smoothing) }
    val retouch = session.document.retouch
    fun value(c: RetouchControl) = retouch.global[c]
    fun set(settings: RetouchSettings, live: Boolean) {
        val doc = session.document.withRetouch(settings)
        if (live) session.update(doc) else session.commit(doc)
    }

    val hasFace = session.hasFace
    LaunchedEffect(session) { session.analyse() }
    // Nothing to smooth without a face, so the eraser is what comes to hand.
    LaunchedEffect(hasFace) { if (hasFace == false) session.isEraserOut = true }

    val controls = RetouchControl.entries
    val isErasing = session.isEraserOut || hasFace == false
    val headings = mapOf(RetouchControl.smoothing to tr("Skin"), RetouchControl.teethWhitening to tr("Features"), RetouchControl.jaw to tr("Shape"))

    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        ControlNames(
            listOf(tr("Erase")) + controls.map { trDynamic(it.displayName) }, if (isErasing) 0 else controls.indexOf(control) + 1,
            isChanged = { if (it == 0) session.document.touch(PhotoTouch.Kind.remove) != null else hasFace == true && value(controls[it - 1]) != 0.0 },
            headings = headings.mapKeys { controls.indexOf(it.key) + 1 },
            isEnabled = { it == 0 || hasFace == true },
        ) {
            session.isEraserOut = it == 0
            if (it > 0) control = controls[it - 1]
        }
        if (hasFace == false) Message(tr("No face was found in this photo, so skin retouching is off."), p.textSecondary)
        if (isErasing) {
            EraserControls(session)
            return@Column
        }
        if (hasFace == null) {
            Message(tr("Looking at your photo…"), p.textSecondary, Modifier.padding(vertical = Spacing.l))
            return@Column
        }
        FilmDial(
            trDynamic(control.displayName), value(control), control.range,
            onChange = { v ->
                val current = session.document.retouch
                set(current.copy(global = current.global.with(control, v)), live = true)
            },
            onFinished = session::end,
            format = { signed(it, control.isReshape) },
        )
        Row(Modifier.align(Alignment.CenterHorizontally)) {
            TextAction(tr("Natural"), { set(RetouchSettings(FaceRetouch.natural), live = false) })
            TextAction(tr("Reset"), { set(RetouchSettings(), live = false) }, enabled = !retouch.isNeutral, color = p.textSecondary)
        }

        val note = tr("Retouch is for members. Try it freely; you'll be asked only when you export.")
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.m).semantics(mergeDescendants = true) { contentDescription = note },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CrownBadge(14.dp)
            Text(note, style = AurumType.caption, color = p.textTertiary)
        }
    }
}

/** Said aloud too, as it appears. */
@Composable
private fun Message(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text, style = AurumType.caption, color = color, textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(horizontal = Spacing.m).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun ColumnScope.EraserControls(session: StudioSession) {
    val p = LocalPalette.current
    FilmDial(tr("Eraser size"), session.eraserSize, 0.0..1.0, onChange = { session.eraserSize = it }, onFinished = {})
    val failed = session.didTouchFail
    Text(
        if (failed) tr("That didn't work on this photo. Please try another.") else tr("Brush over what should go. It disappears when you lift your finger."),
        style = AurumType.caption, color = p.textTertiary, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.m),
    )
    TextAction(
        tr("Bring back"), { session.commit(session.document.withoutTouch(PhotoTouch.Kind.remove)) },
        enabled = session.document.touch(PhotoTouch.Kind.remove) != null, color = p.textSecondary,
        modifier = Modifier.align(Alignment.CenterHorizontally),
    )
}
