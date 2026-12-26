package com.aurum.app.ui.studio

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import com.aurum.app.imaging.filmCollectionID
import com.aurum.app.ui.common.filmBase
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Chip
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.LabeledSlider
import com.aurum.app.ui.common.LookThumbnail
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.LookApplication
import com.aurum.core.RefineOverrides
import com.aurum.core.Tier

private const val SAVED = "__saved"
private const val SIX = "__six"

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LooksPanel(session: StudioSession) {
    val p = LocalPalette.current
    val catalog = session.catalog
    val doc = session.document
    val active: LookApplication? = doc.lookApplications.lastOrNull()
    val activeRecipe = active?.let { catalog.look(it.lookID) }
    var collectionID by rememberSaveable { mutableStateOf(activeRecipe?.collection ?: catalog.collections.firstOrNull()?.id ?: "") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var refining by rememberSaveable { mutableStateOf(false) }
    var savingPreset by remember { mutableStateOf(false) }

    val filmID = remember(catalog) { catalog.filmCollectionID }

    val looks = when {
        searching -> if (query.isBlank()) catalog.looks else catalog.search(query)
        collectionID == SAVED -> catalog.looks.filter { it.id in session.favouriteLookIDs }
        else -> catalog.looks(collectionID)
    }

    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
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
        LaunchedEffect(active?.lookID, collectionID) {
            val index = looks.indexOfFirst { it.id == active?.lookID }
            if (index < 0) {
                strip.scrollToItem(0)
                return@LaunchedEffect
            }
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
                            onClick = {
                                if (isActive) refining = !refining
                                else session.selectLook(look)
                            },
                        )
                        .semantics {
                            customActions = listOf(CustomAccessibilityAction(favouriteLabel) { session.toggleFavourite(look.id); true })
                        },
                )
            }
        }

        if (active != null && activeRecipe != null) {
            Column(Modifier.padding(horizontal = Spacing.m)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LabeledSlider(
                        tr("Intensity"),
                        active.intensity.toFloat(),
                        0f..1f,
                        onChange = { session.update(session.document.setActiveLookIntensity(it.toDouble())) },
                        onFinished = session::end,
                        modifier = Modifier.weight(1f),
                    )
                    TextAction(if (refining) tr("Done") else tr("Refine"), { refining = !refining })
                }
                if (refining) {
                    val base = activeRecipe.params
                    val refine = active.refine
                    fun set(r: RefineOverrides) = session.update(session.document.setActiveLookRefine(r))
                    LabeledSlider(tr("Grain"), (refine.grain ?: base.grain).toFloat(), 0f..1f, { set(refine.copy(grain = it.toDouble())) }, session::end)
                    LabeledSlider(tr("Fade"), (refine.fade ?: base.fade).toFloat(), 0f..1f, { set(refine.copy(fade = it.toDouble())) }, session::end)
                    LabeledSlider(tr("Vignette"), (refine.vignette ?: base.vignette).toFloat(), 0f..1f, { set(refine.copy(vignette = it.toDouble())) }, session::end)
                    LabeledSlider(tr("Light leak"), (refine.lightLeak ?: base.lightLeak).toFloat(), 0f..1f, { set(refine.copy(lightLeak = it.toDouble())) }, session::end)
                    base.film?.let { film ->
                        LabeledSlider(tr("Halation"), (refine.halation ?: film.halation).toFloat(), 0f..1f, { set(refine.copy(halation = it.toDouble())) }, session::end)
                        LabeledSlider(tr("Dust"), (refine.dust ?: film.dust).toFloat(), 0f..1f, { set(refine.copy(dust = it.toDouble())) }, session::end)
                    }
                }
                TextAction(tr("Save as preset"), { savingPreset = true }, color = p.textSecondary)
            }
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
