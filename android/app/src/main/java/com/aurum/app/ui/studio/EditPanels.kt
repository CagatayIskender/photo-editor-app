package com.aurum.app.ui.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aurum.app.imaging.OverlayPainter
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Chip
import com.aurum.app.ui.common.ColourChoices
import com.aurum.app.ui.common.CrownBadge
import com.aurum.app.ui.common.FilmDial
import com.aurum.app.ui.common.FontChoices
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.OutlineButton
import com.aurum.app.ui.common.StyleChoices
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.AdjustmentControl
import com.aurum.core.AdjustmentSet
import com.aurum.core.AspectPreset
import com.aurum.core.CropSpec
import com.aurum.core.Overlay
import com.aurum.core.OverlayContent
import com.aurum.core.StickerDefinition
import com.aurum.core.StickerOverlay
import com.aurum.core.TextOverlay
import com.aurum.core.Tier
import com.aurum.core.mirrored
import com.aurum.core.turned
import com.aurum.core.withAspect
import kotlin.math.roundToInt

// ---------------------------------------------------------------- Adjust

@Composable
fun AdjustPanel(session: StudioSession) {
    val p = LocalPalette.current
    var selected by rememberSaveable { mutableStateOf(AdjustmentControl.exposure) }
    val controls = AdjustmentControl.entries
    val adjustments = session.document.adjustments
    val neutral = AdjustmentSet()
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        ControlNames(
            controls.map { trDynamic(it.displayName) }, controls.indexOf(selected),
            isChanged = { adjustments[controls[it]] != neutral[controls[it]] },
        ) { selected = controls[it] }
        FilmDial(
            trDynamic(selected.displayName), adjustments[selected], selected.range,
            onChange = { session.update(session.document.withAdjustments(session.document.adjustments.with(selected, it))) },
            onFinished = session::end,
            format = { signed(it, selected.isBipolar) },
        )
        TextAction(
            tr("Reset all"),
            { session.commit(session.document.withAdjustments(AdjustmentSet())) },
            Modifier.align(Alignment.CenterHorizontally),
            enabled = !adjustments.isNeutral,
            color = p.textSecondary,
        )
    }
}

/** Reads 0…100, or −100…+100 for a control that goes both ways. */
internal fun signed(value: Double, goesBothWays: Boolean): String {
    val scaled = (value * 100).roundToInt()
    return if (goesBothWays && scaled > 0) "+$scaled" else "$scaled"
}

// ---------------------------------------------------------------- Crop

@Composable
fun CropPanel(session: StudioSession) {
    val p = LocalPalette.current
    val crop = session.document.crop
    val source = session.document.source.pixelSize
    fun commit(c: CropSpec) = session.commit(session.document.copy(crop = c))
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        LazyRow(contentPadding = PaddingValues(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            items(AspectPreset.entries.toList(), key = { it.name }) { aspect ->
                Chip(trDynamic(aspect.label), crop.aspect == aspect, { commit(crop.withAspect(aspect, source)) })
            }
        }
        FilmDial(
            tr("Straighten"), crop.straightenDegrees, -45.0..45.0,
            onChange = {
                session.isStraightening = true
                val now = session.document.crop
                session.update(session.document.copy(crop = CropSpec.of(now.rect, now.aspect, now.quarterTurns, it, now.flipHorizontal, now.flipVertical)))
            },
            onFinished = { session.isStraightening = false; session.end() },
            step = 0.5, fineStep = 0.1,
            format = { "%.1f°".format(it) },
        )
        Row(Modifier.align(Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            IconAction(AurumIcons.rotate, tr("Rotate 90 degrees"), { commit(crop.turned(source)) })
            IconAction(AurumIcons.flip, tr("Flip horizontally"), { commit(crop.mirrored()) })
            TextAction(tr("Reset"), { commit(CropSpec.identity) }, enabled = !crop.isIdentity, color = p.textSecondary)
        }
    }
}

// ---------------------------------------------------------------- Text

@Composable
fun TextPanel(session: StudioSession) {
    val p = LocalPalette.current
    val overlay = session.selectedOverlay
    val text = (overlay?.content as? OverlayContent.Text)?.text
    // A text edit stays one undo step until the panel closes or another overlay is picked.
    DisposableEffect(overlay?.id) { onDispose { session.end() } }

    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        if (overlay == null || text == null) {
            Column(Modifier.padding(horizontal = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                OutlineButton(tr("Add text"), onClick = session::addText, icon = AurumIcons.plus)
                Text(tr("Tap text on the photo to edit it. Drag, pinch and rotate to place it."), style = AurumType.caption, color = p.textTertiary)
            }
        } else {
            TextEditor(session, overlay, text)
        }
    }
}

@Composable
private fun TextEditor(session: StudioSession, overlay: Overlay, text: TextOverlay) {
    val p = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        fun change(t: TextOverlay, live: Boolean = false) =
            session.updateOverlay(overlay.copy(content = OverlayContent.Text(t)), live)

        val field = remember { FocusRequester() }
        // A new text waits for its words with the keyboard out.
        LaunchedEffect(overlay.id) { if (text.text.isEmpty()) field.requestFocus() }
        Row(Modifier.fillMaxWidth().padding(start = Spacing.m, end = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text.text,
                onValueChange = { change(text.copy(text = it), live = true) },
                label = { Text(tr("Your words")) },
                textStyle = AurumType.body,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = p.accent, unfocusedBorderColor = p.hairline,
                    focusedTextColor = p.textPrimary, unfocusedTextColor = p.textPrimary, cursorColor = p.accent,
                    focusedLabelColor = p.accent,
                ),
                modifier = Modifier.weight(1f).focusRequester(field),
            )
            IconAction(AurumIcons.trash, tr("Delete text"), {
                session.end()
                session.commit(session.document.removeOverlay(overlay.id))
                session.selectedOverlayID = null
            })
        }
        // Choosing how the text looks is a step of its own, apart from the typing before it.
        fun dress(t: TextOverlay) { session.end(); change(t) }
        FontChoices(text, ::dress)
        ColourChoices(text, ::dress)
        StyleChoices(text, ::dress)
    }
}

// ---------------------------------------------------------------- Stickers

@Composable
fun StickersPanel(session: StudioSession) {
    val p = LocalPalette.current
    var category by rememberSaveable { mutableStateOf(StickerDefinition.categories.first()) }
    val selectedSticker = (session.selectedOverlay?.content as? OverlayContent.Sticker)?.sticker
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        LazyRow(contentPadding = PaddingValues(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            items(StickerDefinition.categories, key = { it }) { c ->
                Chip(trDynamic(c), category == c, { category = c })
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            val inCategory = StickerDefinition.starterSet.filter { it.category == category && it.id in OverlayPainter.STICKER_RESOURCES }
            items(inCategory, key = { it.id }) { sticker ->
                val res = OverlayPainter.STICKER_RESOURCES.getValue(sticker.id)
                val name = trDynamic(sticker.name)
                val label = if (sticker.tier == Tier.member) tr("%@, members only", name) else name
                Box(
                    Modifier
                        .size(76.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(p.surfaceRaised)
                        .clickable(role = Role.Button) {
                            val new = Overlay(content = OverlayContent.Sticker(StickerOverlay(sticker.id, sticker.tier)))
                            session.commit(session.document.addOverlay(new))
                            session.selectedOverlayID = new.id
                        }
                        .semantics { contentDescription = label }
                        .padding(10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(painterResource(res), contentDescription = null, modifier = Modifier.size(56.dp))
                    if (sticker.tier == Tier.member) {
                        Box(Modifier.align(Alignment.TopEnd)) { CrownBadge(11.dp) }
                    }
                }
            }
        }
        if (selectedSticker != null) {
            val overlayID = session.selectedOverlayID
            Row(Modifier.padding(horizontal = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                TextAction(tr("Remove"), {
                    if (overlayID != null) session.commit(session.document.removeOverlay(overlayID))
                    session.selectedOverlayID = null
                }, color = p.textSecondary)
            }
        }
    }
}
