package com.aurum.app.ui.studio

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.aurum.app.imaging.filmCollectionID
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Chip
import com.aurum.app.ui.common.FilmDial
import com.aurum.app.ui.common.FilmStock
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.LookThumbnail
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.aurumRiseIn
import com.aurum.app.ui.common.filmBase
import com.aurum.app.ui.common.isShortScreen
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.rememberTouch
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.EditDocument
import com.aurum.core.LookApplication
import com.aurum.core.LookRecipe
import com.aurum.core.RefineOverrides
import com.aurum.core.Tier
import kotlinx.coroutines.launch

private const val SAVED = StudioSession.SAVED_LOOKS
private const val SIX = "__six"

/** A look's picture, a little upright; low on a short screen. Big enough to tell looks apart, and no bigger: the room is the photo's. */
private val FRAME = DpSize(84.dp, 92.dp)
private val SHORT_FRAME = DpSize(84.dp, 64.dp)
/** A look among the search results, wide enough for its line. */
private val RESULT = DpSize(112.dp, 76.dp)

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
    // The collections give their row to what the look is made of, so the photo keeps its size.
    var wantsRefine by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableIntStateOf(0) }
    val isRefining = wantsRefine && activeRecipe != null
    BackHandler(enabled = isRefining && session.export == null) { session.end(); wantsRefine = false }
    val controls = if (active != null && activeRecipe != null) lookControls(session, active, activeRecipe) else emptyList()
    val control = if (isRefining) controls.getOrElse(chosen) { controls.first() } else controls.firstOrNull()

    val filmID = remember(catalog) { catalog.filmCollectionID }

    val looks = when {
        searching -> if (query.isBlank()) catalog.looks else catalog.search(query)
        else -> session.collectionLooks
    }

    // The rows keep their own distance: each is as tall as a finger needs, which is more than it looks.
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        val rise = aurumRiseIn()
        val leave = fadeOut(motion(120))
        AnimatedContent(isRefining, transitionSpec = { rise togetherWith leave using null }, label = "looksRow") { refining -> if (refining) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconAction(AurumIcons.back, tr("Back to the looks"), { session.end(); wantsRefine = false })
                ControlNames(
                    controls.map { it.name }, controls.indexOf(control).coerceAtLeast(0), { controls.getOrNull(it)?.isChanged == true },
                    modifier = Modifier.weight(1f),
                ) { chosen = it }
                IconAction(AurumIcons.bookmark, tr("Save as preset"), { savingPreset = true }, tint = p.textSecondary)
            }
        } else Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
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
        } }

        // The film collection is laid out on a strip of film.
        val showsFilm = !searching && collectionID == filmID
        val strip = rememberLazyListState()
        val reduce = LocalReduceMotion.current
        val isShort = isShortScreen()
        val frame = if (isShort) SHORT_FRAME else FRAME
        val edge = if (isShort) 9.dp else 15.dp
        val framePixels = with(LocalDensity.current) { (frame.width + Spacing.s).toPx() }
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
        val isSavedEmpty = !searching && collectionID == SAVED && looks.isEmpty()
        LazyRow(
            state = strip,
            contentPadding = PaddingValues(start = Spacing.m, end = Spacing.m, top = edge),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            // As tall with film as without, so the photo above holds still between collections.
            modifier = Modifier.fillMaxWidth().then(
                if (showsFilm) {
                    Modifier.filmBase(p.background, if (isShort) 8.dp else 12.dp) { strip.firstVisibleItemIndex * framePixels + strip.firstVisibleItemScrollOffset }
                } else {
                    Modifier
                },
            ).padding(bottom = edge),
        ) {
            if (!searching) {
                item(key = StudioSession.NO_LOOK) {
                    LookThumbnail(
                        name = tr("Original photo"),
                        image = session.thumbnails[StudioSession.NO_LOOK],
                        swatch = emptyList(),
                        selected = active == null,
                        premium = false,
                        size = frame.width,
                        height = frame.height,
                        nameSpacing = 4.dp,
                        nameColor = if (showsFilm) FilmStock.edgePrint else null,
                        modifier = Modifier
                            .clickable(role = Role.Button) { if (active != null) session.removeLook() }
                            .semantics { selected = active == null },
                    )
                }
            }
            if (isSavedEmpty) {
                item(key = "empty") {
                    Box(Modifier.height(frame.height).widthIn(max = 220.dp).padding(start = Spacing.xs), contentAlignment = Alignment.CenterStart) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                            Icon(AurumIcons.heart, null, tint = p.accent, modifier = Modifier.size(22.dp))
                            Text(tr("Tap the heart on a look you like"), style = AurumType.body, color = p.textSecondary)
                        }
                    }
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
                    size = (if (searching) RESULT else frame).width,
                    height = (if (searching) RESULT else frame).height,
                    nameSpacing = 4.dp,
                    nameColor = if (showsFilm) FilmStock.edgePrint else null,
                    line = if (searching) trDynamic(look.line) else null,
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

        if (activeRecipe != null && control != null) {
            FilmDial(
                control.name, control.value, 0.0..1.0,
                onChange = { session.update(control.set(it)) },
                onFinished = session::end,
                // How strong the look is needs no word but its name.
                title = if (isRefining) control.name else activeRecipe.name,
                leading = { SaveLook(activeRecipe, isSaved = activeRecipe.id in session.favouriteLookIDs) { session.toggleFavourite(activeRecipe.id) } },
                trailing = { RefineButton(isRefining, controls.any { it.isChanged }) { session.end(); wantsRefine = !wantsRefine } },
            )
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

/** The heart that keeps the look on the photo. */
@Composable
private fun SaveLook(look: LookRecipe, isSaved: Boolean, onToggle: () -> Unit) {
    val p = LocalPalette.current
    val touch = rememberTouch()
    val reduce = LocalReduceMotion.current
    val beat = remember(look.id) { Animatable(1f) }
    val scope = rememberCoroutineScope()
    IconAction(
        if (isSaved) AurumIcons.heartFilled else AurumIcons.heart, if (isSaved) tr("Remove from Saved") else tr("Save look"),
        {
            onToggle()
            touch.tick()
            if (!isSaved && !reduce) scope.launch {
                beat.snapTo(0.7f)
                beat.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 420f))
            }
        },
        Modifier.graphicsLayer { scaleX = beat.value; scaleY = beat.value }.semantics { selected = isSaved },
        tint = if (isSaved) p.accent else p.textPrimary,
    )
}

/** Opens what the look is made of. A dot says that something in there has been changed. */
@Composable
private fun RefineButton(isOpen: Boolean, isChanged: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val changedLabel = tr("Changed")
    IconAction(
        AurumIcons.adjust, tr("Refine"), onClick,
        Modifier
            .drawBehind { if (isChanged) drawCircle(p.accent, 2.dp.toPx(), Offset(size.width / 2, 5.dp.toPx())) }
            .semantics { selected = isOpen; if (isChanged) stateDescription = changedLabel },
        tint = if (isOpen) p.accent else p.textPrimary,
    )
}

/** One setting of the look on the photo, as the dial turns it. */
private class LookControl(val name: String, val value: Double, val isChanged: Boolean, val set: (Double) -> EditDocument)

/** How strong the look is, and what it is made of. */
@Composable
private fun lookControls(session: StudioSession, active: LookApplication, look: LookRecipe): List<LookControl> {
    val base = look.params
    val refine = active.refine
    fun refined(r: RefineOverrides) = session.document.setActiveLookRefine(r)
    return buildList {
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
}
