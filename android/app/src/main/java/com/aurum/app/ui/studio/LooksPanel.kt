package com.aurum.app.ui.studio

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.aurum.app.imaging.filmCollectionID
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Chip
import com.aurum.app.ui.common.FilmDial
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.LookThumbnail
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.filmBase
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.EditDocument
import com.aurum.core.LookApplication
import com.aurum.core.LookRecipe
import com.aurum.core.RefineOverrides
import com.aurum.core.Tier

private const val SAVED = StudioSession.SAVED_LOOKS
private const val SIX = "__six"

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LooksPanel(session: StudioSession) {
    val p = LocalPalette.current
    val catalog = session.catalog
    val doc = session.document
    val active: LookApplication? = doc.lookApplications.lastOrNull()?.let(catalog::current)
    val activeRecipe = active?.let { catalog.look(it.lookID) }
    var collectionID by session::collectionID
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var savingPreset by remember { mutableStateOf(false) }

    val filmID = remember(catalog) { catalog.filmCollectionID }

    val looks = when {
        searching -> if (query.isBlank()) catalog.looks else catalog.search(query)
        else -> session.collectionLooks
    }

    // The rows keep their own distance: each is as tall as a finger needs, which is more than it looks.
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
            IconAction(
                if (searching) AurumIcons.close else AurumIcons.search,
                if (searching) tr("Close search") else tr("Search looks"),
                { searching = !searching; query = "" },
            )
            if (searching) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(tr("Warm, film, noir…"), style = AurumType.body) },
                    singleLine = true,
                    textStyle = AurumType.body,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.accent, unfocusedBorderColor = p.hairline,
                        focusedTextColor = p.textPrimary, unfocusedTextColor = p.textPrimary, cursorColor = p.accent,
                    ),
                    modifier = Modifier.weight(1f).padding(end = Spacing.m),
                )
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), contentPadding = PaddingValues(end = Spacing.m)) {
                    item(key = SIX) { Chip(tr("Six frames"), false, session::showLookSheet, icon = AurumIcons.layers) }
                    item(key = SAVED) { Chip(tr("Saved"), collectionID == SAVED, { collectionID = SAVED }) }
                    items(catalog.collections, key = { it.id }) { c ->
                        Chip(trDynamic(c.name), collectionID == c.id, { collectionID = c.id }, icon = if (c.id == filmID) AurumIcons.film else null)
                    }
                }
            }
        }

        // The film collection is laid out on a strip of film.
        val showsFilm = !searching && collectionID == filmID
        val strip = rememberLazyListState()
        val reduce = LocalReduceMotion.current
        val framePixels = with(LocalDensity.current) { (76.dp + Spacing.s).toPx() }
        // The strip always holds the look on the photo: swiping, undo or the six frames can bring
        // one from another collection.
        LaunchedEffect(active?.lookID) {
            if (!searching && activeRecipe != null && looks.none { it.id == activeRecipe.id }) collectionID = activeRecipe.collection
        }
        // The photo as it was taken comes before the looks.
        val leading = if (searching) 0 else 1
        val laidOut = remember { arrayOfNulls<String>(1) }
        LaunchedEffect(active?.lookID, collectionID) {
            val isNewStrip = laidOut[0] != collectionID
            laidOut[0] = collectionID
            val place = looks.indexOfFirst { it.id == active?.lookID }
            if (place < 0) {
                // Taking a look off leaves the strip where the finger is.
                if (isNewStrip) strip.scrollToItem(0)
                return@LaunchedEffect
            }
            val index = place + leading
            val lead = ((strip.layoutInfo.viewportSize.width - framePixels) / 2).toInt().coerceAtLeast(0)
            if (reduce) strip.scrollToItem(index, -lead) else strip.animateScrollToItem(index, -lead)
        }
        val saveLabel = tr("Save look")
        val unsaveLabel = tr("Remove from Saved")
        LazyRow(
            state = strip,
            contentPadding = PaddingValues(start = Spacing.m, end = Spacing.m, top = if (showsFilm) 15.dp else 2.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            modifier = Modifier.fillMaxWidth().then(
                if (showsFilm) {
                    Modifier.filmBase(p.background, 12.dp, height = 106.dp) { strip.firstVisibleItemIndex * framePixels + strip.firstVisibleItemScrollOffset }
                } else {
                    Modifier
                },
            ),
        ) {
            if (!searching) {
                item(key = StudioSession.NO_LOOK) {
                    LookThumbnail(
                        name = tr("Original photo"),
                        image = session.thumbnails[StudioSession.NO_LOOK],
                        swatch = emptyList(),
                        selected = active == null,
                        premium = false,
                        nameSpacing = if (showsFilm) 20.dp else 6.dp,
                        modifier = Modifier
                            .clickable(role = Role.Button) { if (active != null) session.removeLook() }
                            .semantics { selected = active == null },
                    )
                }
            }
            items(looks, key = { it.id }) { look ->
                val isActive = look.id == active?.lookID
                val favourite = look.id in session.favouriteLookIDs
                val favouriteLabel = if (favourite) unsaveLabel else saveLabel
                LookThumbnail(
                    name = look.name,
                    image = session.thumbnails[look.id],
                    swatch = look.swatch,
                    selected = isActive,
                    premium = look.tier == Tier.member,
                    favourite = favourite,
                    nameSpacing = if (showsFilm) 20.dp else 6.dp,
                    modifier = Modifier
                        .combinedClickable(
                            role = Role.Button,
                            onLongClickLabel = favouriteLabel,
                            onLongClick = { session.toggleFavourite(look.id) },
                            onClick = { if (isActive) session.removeLook() else session.selectLook(look) },
                        )
                        .semantics {
                            customActions = listOf(CustomAccessibilityAction(favouriteLabel) { session.toggleFavourite(look.id); true })
                        },
                )
            }
        }

        if (active != null && activeRecipe != null) {
            LookDial(session, active, activeRecipe, onSavePreset = { savingPreset = true })
        }
    }

    if (savingPreset) {
        val defaultName = tr("My preset")
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { savingPreset = false },
            containerColor = p.surfaceRaised,
            title = { Text(tr("Save preset"), style = AurumType.title, color = p.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    Text(tr("Saves this edit's looks and adjustments so you can use them on any photo."), style = AurumType.body, color = p.textSecondary)
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(60) },
                        label = { Text(tr("Name")) },
                        placeholder = { Text(defaultName) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.accent, unfocusedBorderColor = p.hairline,
                            focusedTextColor = p.textPrimary, unfocusedTextColor = p.textPrimary, cursorColor = p.accent,
                            focusedLabelColor = p.accent,
                        ),
                    )
                }
            },
            confirmButton = {
                TextAction(tr("Save"), {
                    session.saveAsPreset(name.ifBlank { defaultName })
                    savingPreset = false
                })
            },
            dismissButton = { TextAction(tr("Cancel"), { savingPreset = false }, color = p.textSecondary) },
        )
    }
}

/** One setting of the look on the photo, as the dial turns it. */
private class LookControl(val name: String, val value: Double, val isChanged: Boolean, val set: (Double) -> EditDocument)

/** How strong the look is, and what it is made of: one name chosen, one dial. */
@Composable
private fun LookDial(session: StudioSession, active: LookApplication, look: LookRecipe, onSavePreset: () -> Unit) {
    val p = LocalPalette.current
    val base = look.params
    val refine = active.refine
    fun refined(r: RefineOverrides) = session.document.setActiveLookRefine(r)
    val controls = buildList {
        add(LookControl(tr("Intensity"), active.intensity, false) { session.document.setActiveLookIntensity(it) })
        add(LookControl(tr("Grain"), refine.grain ?: base.grain, refine.grain != null) { refined(refine.copy(grain = it)) })
        add(LookControl(tr("Fade"), refine.fade ?: base.fade, refine.fade != null) { refined(refine.copy(fade = it)) })
        add(LookControl(tr("Vignette"), refine.vignette ?: base.vignette, refine.vignette != null) { refined(refine.copy(vignette = it)) })
        add(LookControl(tr("Light leak"), refine.lightLeak ?: base.lightLeak, refine.lightLeak != null) { refined(refine.copy(lightLeak = it)) })
        base.film?.let { film ->
            add(LookControl(tr("Halation"), refine.halation ?: film.halation, refine.halation != null) { refined(refine.copy(halation = it)) })
            add(LookControl(tr("Dust"), refine.dust ?: film.dust, refine.dust != null) { refined(refine.copy(dust = it)) })
        }
    }
    var chosen by rememberSaveable { mutableIntStateOf(0) }
    val control = controls.getOrElse(chosen) { controls.first() }
    Column {
        ControlNames(controls.map { it.name }, controls.indexOf(control), { controls[it].isChanged }) { chosen = it }
        FilmDial(
            control.name, control.value, 0.0..1.0,
            onChange = { session.update(control.set(it)) },
            onFinished = session::end,
            trailing = { IconAction(AurumIcons.bookmark, tr("Save as preset"), onSavePreset, tint = p.textSecondary) },
        )
    }
}
