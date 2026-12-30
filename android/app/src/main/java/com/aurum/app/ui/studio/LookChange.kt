package com.aurum.app.ui.studio

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aurum.app.imaging.filmCollectionID
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.aurumRisingText
import com.aurum.app.ui.common.sweepAway
import com.aurum.app.ui.common.sweepLight
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.LookCatalog
import com.aurum.core.LookRecipe
import kotlinx.coroutines.delay

/**
 * Plays a look change over the photo: the picture that is leaving is swept
 * away behind a line of light once the new one has rendered, and the look's
 * name is set over it for a moment. Sliders and other edits re-render
 * without a sweep.
 */
@Composable
fun LookChangeLayer(session: StudioSession, look: LookRecipe?, modifier: Modifier) {
    val p = LocalPalette.current
    val reduce = LocalReduceMotion.current
    var outgoing by remember(session) { mutableStateOf<ImageBitmap?>(null) }
    var announced by remember(session) { mutableStateOf<LookRecipe?>(null) }
    var towardsStart by remember(session) { mutableStateOf(true) }
    var waiting by remember(session) { mutableStateOf(false) }
    // The layer first appears with the first preview, so that look is not a change.
    var lastLookID by remember(session) { mutableStateOf(look?.id) }
    val sweep = remember(session) { Animatable(1f) }

    LaunchedEffect(session, look?.id) {
        val previous = lastLookID
        if (previous == look?.id) return@LaunchedEffect
        lastLookID = look?.id
        if (!reduce) {
            towardsStart = isForward(previous, look?.id, session.catalog)
            outgoing = session.preview
            sweep.snapTo(0f)
            waiting = true
        }
        announced = look
        // Long enough to read the name and its line.
        delay(2000)
        announced = null
    }
    LaunchedEffect(session, session.preview) {
        if (!waiting) return@LaunchedEffect
        waiting = false
        sweep.animateTo(1f, tween(Curves.settleMillis, easing = Curves.settle))
        outgoing = null
    }

    Box(modifier.clearAndSetSemantics {}) {
        outgoing?.let {
            Image(
                it, contentDescription = null, contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize().sweepAway(towardsStart) { sweep.value },
            )
            Box(Modifier.fillMaxSize().sweepLight(towardsStart, p.accent) { sweep.value })
        }
        AnimatedContent(
            announced,
            // No size animation: the shade behind the name spans the photo from its first frame.
            transitionSpec = { ContentTransform(fadeIn(tween(200)), fadeOut(tween(400)), sizeTransform = null) },
            contentAlignment = Alignment.BottomStart,
            contentKey = { it?.id },
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth(),
            label = "lookName",
        ) { shown ->
            if (shown != null) LookTitleCard(shown, isFilm = shown.collection == session.catalog.filmCollectionID)
        }
    }
}

/** True when [next] comes after [previous], wrapping within a collection as swiping does. */
internal fun isForward(previous: String?, next: String?, catalog: LookCatalog): Boolean {
    if (previous == null || next == null) return next != null
    if (catalog.neighbour(previous, 1)?.id == next) return true
    if (catalog.neighbour(previous, -1)?.id == next) return false
    val ids = catalog.looks.map { it.id }
    return ids.indexOf(next) > ids.indexOf(previous)
}

/** The look's name, set large over the photo. */
@Composable
private fun LookTitleCard(look: LookRecipe, isFilm: Boolean) {
    val p = LocalPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f))))
            .padding(start = Spacing.m, end = Spacing.m, top = 48.dp, bottom = Spacing.m),
    ) {
        if (isFilm) {
            Row(
                Modifier.aurumRisingText(0),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(AurumIcons.film, null, tint = p.accent, modifier = Modifier.size(12.dp))
                Text(tr("Film"), style = AurumType.label, color = p.accent)
            }
        }
        Text(look.name, style = AurumType.display, color = p.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.aurumRisingText(1))
        // Clear of the compare button in the corner.
        if (look.line.isNotEmpty()) Text(trDynamic(look.line), style = AurumType.body, color = p.textPrimary, modifier = Modifier.padding(top = 2.dp, end = 48.dp).aurumRisingText(2))
    }
}
