package com.aurum.app.ui.studio

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aurum.app.imaging.Backdrop
import com.aurum.app.l10n.tr
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Chip
import com.aurum.app.ui.common.CrownBadge
import com.aurum.app.ui.common.DevelopingImage
import com.aurum.app.ui.common.FilmDial
import com.aurum.app.ui.common.GoldProgressRing
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.common.aurumShimmer
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.common.rememberTouch
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing
import com.aurum.app.ui.theme.hex
import com.aurum.core.AutoFix
import com.aurum.core.AutoSuggestion
import com.aurum.core.AutoSuggestions
import com.aurum.core.PhotoTouch
import com.aurum.core.SceneAnalysis
import com.aurum.core.render.OnDevicePixels
import com.aurum.core.touch
import com.aurum.core.withTouch
import com.aurum.core.withoutTouch
import kotlin.math.abs

/**
 * What this photo could do with, each shown on the photo itself. A tap makes
 * the fix and another takes it off; where a fix has a strength, the dial
 * below turns it. Everything set here is an ordinary edit, found again in its
 * own tool.
 */
@Composable
fun FixesPanel(session: StudioSession) {
    val p = LocalPalette.current
    val found = session.analysis
    LaunchedEffect(session) { session.analyse() }
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.s).animateContentSize(motion()), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        if (found == null) Looking() else Fixes(session, found)
        if (session.didTouchFail) {
            Text(
                tr("That didn't work on this photo. Please try another."), style = AurumType.caption, color = p.textSecondary, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.m).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** The strip before anything is known, in the shape it will have. */
@Composable
private fun Looking() {
    val p = LocalPalette.current
    Row(Modifier.padding(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        repeat(3) { Box(Modifier.size(PICTURE).clip(RoundedCornerShape(10.dp)).background(p.surfaceRaised).aurumShimmer(true, intensity = 0.12f, durationMillis = 2200)) }
    }
    Text(
        tr("Looking at your photo…"), style = AurumType.caption, color = p.textSecondary,
        modifier = Modifier.padding(horizontal = Spacing.m, vertical = Spacing.xs).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun Fixes(session: StudioSession, found: SceneAnalysis) {
    val doc = session.document
    val suggested = AutoSuggestions.rank(found)
    val kinds = buildList {
        addAll(suggested.map { it.kind })
        if (found.faces.isNotEmpty()) add(AutoSuggestion.Kind.brightenFaces)
        if (session.hasPerson) add(AutoSuggestion.Kind.blurBackground)
    }.distinct()
    val backdrop = doc.touch(PhotoTouch.Kind.background)
    // The fix whose setting is out: the one touched last, while it is on.
    var held by rememberSaveable { mutableStateOf<String?>(null) }

    LazyRow(contentPadding = PaddingValues(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        items(kinds, key = { it.name }) { kind ->
            val isOn = AutoFix.isOn(kind, doc, found)
            FixTile(
                title(kind, found), session.fixPictures[kind], isOn,
                isWorking = isOn && session.isTouching && held == kind.name,
                isPremium = kind == AutoSuggestion.Kind.smoothSkin,
                modifier = Modifier.aurumEntrance(kinds.indexOf(kind), distance = 10.dp),
            ) {
                session.turn(kind, !isOn)
                held = kind.name.takeIf { !isOn }
            }
        }
        if (session.hasPerson) {
            item(key = "background") {
                FixTile(
                    tr("Background"), null, backdrop != null, isWorking = backdrop != null && session.isTouching && held == "background", isPremium = false,
                    icon = AurumIcons.layers, modifier = Modifier.aurumEntrance(kinds.size, distance = 10.dp),
                ) {
                    val next = if (backdrop != null) doc.withoutTouch(PhotoTouch.Kind.background) else doc.withTouch(PhotoTouch(PhotoTouch.Kind.background, background = Backdrop.ivory.name))
                    session.commit(next)
                    held = "background".takeIf { backdrop == null }
                }
            }
        }
    }

    val light = doc.touch(PhotoTouch.Kind.light)
    val blur = doc.touch(PhotoTouch.Kind.blur)
    when {
        held == AutoSuggestion.Kind.blurBackground.name && blur != null -> TouchDial(session, tr("Blur amount"), blur)
        held == AutoSuggestion.Kind.brightenFaces.name && light != null -> {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.m),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalAlignment = Alignment.CenterVertically,
            ) {
                for (d in OnDevicePixels.LightDirection.entries) {
                    Chip(title(d), light.direction == d.name, { session.commit(doc.withTouch(light.copy(direction = d.name))) })
                }
            }
            TouchDial(session, tr("Light intensity"), light)
        }
        held == "background" && backdrop != null -> Backdrops(session, backdrop)
        else -> Hint(held, found)
    }
}

/** Turns how strong [touch] is; the photo follows the finger. */
@Composable
private fun TouchDial(session: StudioSession, label: String, touch: PhotoTouch) {
    FilmDial(
        label, touch.amount, 0.05..1.0,
        onChange = { session.update(session.document.withTouch(touch.copy(amount = it))) },
        onFinished = session::end,
    )
}

@Composable
private fun Hint(held: String?, found: SceneAnalysis) {
    val p = LocalPalette.current
    val text = when (held) {
        AutoSuggestion.Kind.straighten.name -> tr("Fine-tune it in Crop.")
        AutoSuggestion.Kind.enhance.name, AutoSuggestion.Kind.balanceColour.name -> tr("Fine-tune it in Adjust.")
        AutoSuggestion.Kind.smoothSkin.name -> tr("Retouch is for members. Try it freely; you'll be asked only when you export.")
        else -> if (AutoSuggestions.rank(found).size > 1) {
            tr("Tap to make a fix, tap again to undo it. It all happens on your phone.")
        } else {
            tr("This photo needs little. Tap to make a fix, tap again to undo it.")
        }
    }
    Text(text, style = AurumType.caption, color = p.textTertiary, modifier = Modifier.padding(horizontal = Spacing.m, vertical = Spacing.xs))
}

private val PICTURE = 92.dp

/** The photo in miniature with the fix made, and what the fix is called. */
@Composable
private fun FixTile(
    title: String, picture: ImageBitmap?, isOn: Boolean, isWorking: Boolean, isPremium: Boolean,
    modifier: Modifier = Modifier, icon: ImageVector? = null, onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val touch = rememberTouch()
    val edge by animateDpAsState(if (isOn) 2.dp else 1.dp, motion(), label = "fixEdge")
    val edgeColour by animateColorAsState(if (isOn) p.accent else p.hairline, motion(), label = "fixEdgeColour")
    Column(
        modifier
            .width(PICTURE)
            .pressClickable(role = Role.Switch) {
                touch.confirm()
                onClick()
            }
            .semantics(mergeDescendants = true) { toggleableState = ToggleableState(isOn) },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(PICTURE).clip(RoundedCornerShape(10.dp)).background(p.surfaceRaised).border(edge, edgeColour, RoundedCornerShape(10.dp))) {
            if (picture != null) DevelopingImage(picture, Modifier.matchParentSize())
            if (icon != null) Icon(icon, null, tint = p.accent, modifier = Modifier.size(24.dp).align(Alignment.Center))
            if (isPremium) {
                Box(Modifier.align(Alignment.TopEnd).padding(4.dp).clip(CircleShape).background(p.background.copy(alpha = 0.7f)).padding(3.dp)) { CrownBadge(11.dp) }
            }
            when {
                isWorking -> Box(Modifier.matchParentSize().background(p.background.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) { GoldProgressRing(null, size = 24.dp) }
                isOn -> Box(Modifier.align(Alignment.BottomEnd).padding(5.dp).size(20.dp).clip(CircleShape).background(p.accent), contentAlignment = Alignment.Center) {
                    Icon(AurumIcons.check, null, tint = p.background, modifier = Modifier.size(14.dp))
                }
            }
        }
        Text(title, style = AurumType.caption, color = if (isOn) p.accent else p.textSecondary, textAlign = TextAlign.Center, maxLines = 2, minLines = 2)
    }
}

/** What goes behind the person: a plain colour, or a photo of their own. */
@Composable
private fun Backdrops(session: StudioSession, touch: PhotoTouch) {
    val p = LocalPalette.current
    fun put(name: String, photo: String? = null) = session.commit(session.document.withTouch(PhotoTouch(PhotoTouch.Kind.background, background = name, photo = photo)))
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Kept readable, so the edit can be opened again later. Not every picker grants it.
        runCatching { session.appContext.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        put(PhotoTouch.PHOTO, uri.toString())
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        for (choice in Backdrop.entries) Swatch(tr(choice.titleKey), choice.swatch, null, touch.background == choice.name) { put(choice.name) }
        Swatch(tr("Your photo"), listOf("#3A3A3C", "#1C1C1E"), AurumIcons.camera, touch.background == PhotoTouch.PHOTO) {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }
}

@Composable
private fun Swatch(title: String, colours: List<String>, icon: ImageVector?, isSelected: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val edge by animateDpAsState(if (isSelected) 2.dp else 1.dp, motion(), label = "swatchEdge")
    Column(
        Modifier.pressClickable(role = Role.RadioButton, onClick = onClick).semantics(mergeDescendants = true) { selected = isSelected },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(Brush.verticalGradient(colours.map(::hex)))
                .border(edge, if (isSelected) p.accent else p.hairline, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) { if (icon != null) Icon(icon, null, tint = p.textPrimary, modifier = Modifier.size(18.dp)) }
        Text(title, style = AurumType.caption, color = if (isSelected) p.accent else p.textSecondary, maxLines = 1)
    }
}

@Composable
private fun title(d: OnDevicePixels.LightDirection): String = when (d) {
    OnDevicePixels.LightDirection.front -> tr("Front")
    OnDevicePixels.LightDirection.left -> tr("Left")
    OnDevicePixels.LightDirection.right -> tr("Right")
    OnDevicePixels.LightDirection.above -> tr("Above")
}

/** What a fix is called, such as "Straighten 2.3°". */
@Composable
private fun title(kind: AutoSuggestion.Kind, found: SceneAnalysis): String = when (kind) {
    AutoSuggestion.Kind.fixRedEye -> tr("Fix red eye")
    AutoSuggestion.Kind.straighten -> tr("Straighten %@°", "%.1f".format(abs(found.horizonDegrees ?: 0.0)))
    AutoSuggestion.Kind.brightenFaces -> tr("Brighten faces")
    AutoSuggestion.Kind.blurBackground -> tr("Blur background")
    AutoSuggestion.Kind.balanceColour -> tr("Balance colour")
    AutoSuggestion.Kind.smoothSkin -> tr("Smooth skin")
    AutoSuggestion.Kind.enhance -> tr("Enhance")
}
