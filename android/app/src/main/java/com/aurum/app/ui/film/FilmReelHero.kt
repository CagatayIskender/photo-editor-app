package com.aurum.app.ui.film

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.aurum.app.imaging.SampleGallery
import com.aurum.app.imaging.SamplePhoto
import com.aurum.app.l10n.tr
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.CrownBadge
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.GoldButton
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.aurumRisingText
import com.aurum.app.ui.common.captionShade
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.LookRecipe
import com.aurum.core.Tier
import kotlinx.coroutines.delay

private const val DWELL_MILLIS = 5200L
private const val HERO_PIXELS = 900

/**
 * The Salon's opening picture: film looks running through the gate one frame
 * at a time. Each frame is pulled up from below, slows to a stop, then keeps
 * drifting closer until the next. A pause button holds the reel.
 */
@Composable
fun FilmReelHero(looks: List<LookRecipe>, gallery: SampleGallery, modifier: Modifier = Modifier, onWear: (LookRecipe) -> Unit) {
    if (looks.isEmpty()) return
    val p = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    // Counts up forever; the look and the photo are taken from it.
    var turn by rememberSaveable { mutableIntStateOf(0) }
    var paused by rememberSaveable { mutableStateOf(false) }
    val running = looks.size > 1 && !paused && !reduce && lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    val look = looks[turn % looks.size]

    LaunchedEffect(turn, running) {
        if (!running) return@LaunchedEffect
        // Have the next frame ready before it is pulled into the gate.
        gallery.image(SamplePhoto.at(turn + 1), looks[(turn + 1) % looks.size].id, HERO_PIXELS)
        delay(DWELL_MILLIS)
        turn += 1
    }

    var top by remember { mutableFloatStateOf(0f) }
    Box(modifier.fillMaxWidth().height(468.dp).clip(RoundedCornerShape(20.dp)).onGloballyPositioned { top = it.positionInRoot().y }) {
        AnimatedContent(
            targetState = turn,
            transitionSpec = {
                if (reduce) {
                    fadeIn(tween(200)) togetherWith fadeOut(tween(200))
                } else {
                    slideInVertically(tween(Curves.coastMillis, easing = Curves.coast)) { it } togetherWith
                        slideOutVertically(tween(Curves.coastMillis, easing = Curves.coast)) { -it }
                }
            },
            // Slides against the scroll, so the photo seems to sit behind the page.
            modifier = Modifier.fillMaxSize().graphicsLayer { translationY = if (reduce) 0f else (top.coerceAtMost(0f)) * -0.18f },
            label = "reel",
        ) { frame ->
            ReelFrame(gallery, SamplePhoto.at(frame), looks[frame % looks.size], drifts = !reduce)
        }
        Box(
            Modifier.matchParentSize().background(
                // Dark enough under the frame number and the pause button for a white sky behind them.
                Brush.verticalGradient(
                    0f to p.background.copy(alpha = 0.74f), 0.1f to p.background.copy(alpha = 0.62f), 0.3f to Color.Transparent,
                ),
            ),
        )
        val number = "%02d / %02d".format(turn % looks.size + 1, looks.size)
        Text(number, style = AurumType.label, color = p.textPrimary, modifier = Modifier.padding(Spacing.m).clearAndSetSemantics {})
        if (looks.size > 1 && !reduce) {
            IconAction(
                if (paused) AurumIcons.play else AurumIcons.pause,
                if (paused) tr("Play the reel") else tr("Pause the reel"),
                { paused = !paused },
                Modifier.align(Alignment.TopEnd),
            )
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().captionShade(p.background).padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(tr("SHOT ON FILM"), style = AurumType.label, color = p.textPrimary)
            AnimatedContent(
                look,
                transitionSpec = { fadeIn(tween(1)) togetherWith fadeOut(tween(150)) },
                contentKey = { it.id },
                label = "reelName",
            ) { shown ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(
                        shown.name, style = AurumType.display, color = p.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).aurumRisingText(delayMillis = 250),
                    )
                    if (shown.tier == Tier.member) CrownBadge(18.dp)
                }
            }
            Spacer(Modifier.height(2.dp))
            GoldButton(tr("Wear this look"), onClick = { onWear(look) }, compact = true)
        }
    }
}

/** One frame in the gate. It arrives a little close and eases back for as long as it is on screen. */
@Composable
private fun ReelFrame(gallery: SampleGallery, sample: SamplePhoto, look: LookRecipe, drifts: Boolean) {
    val closeness = remember { Animatable(if (drifts) 1.14f else 1f) }
    LaunchedEffect(Unit) { closeness.animateTo(1f, tween(DWELL_MILLIS.toInt() + 1400, easing = Curves.settle)) }
    Box(Modifier.fillMaxSize().clipToBounds()) {
        SampleFrame(
            gallery, sample, look,
            Modifier.fillMaxSize().graphicsLayer { scaleX = closeness.value; scaleY = closeness.value },
            maxPixelSize = HERO_PIXELS,
        )
    }
}
