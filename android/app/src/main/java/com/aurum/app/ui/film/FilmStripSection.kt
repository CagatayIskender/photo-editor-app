package com.aurum.app.ui.film

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aurum.app.imaging.SampleGallery
import com.aurum.app.imaging.SamplePhoto
import com.aurum.app.l10n.tr
import com.aurum.app.ui.common.CrownBadge
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.FilmStock
import com.aurum.app.ui.common.filmBase
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.LookRecipe
import com.aurum.core.Tier

private val pictureWidth = 148.dp
private val pictureHeight = 185.dp
private val edge = 20.dp
private val gap = 5.dp
private val slack = 28.dp

/**
 * Every film look on one strip of film. The strip runs in from the side the
 * first time it is seen and coasts to a stop; tapping a frame opens the
 * picker with that look queued.
 */
@Composable
fun FilmStripSection(looks: List<LookRecipe>, gallery: SampleGallery, modifier: Modifier = Modifier, onPick: (LookRecipe) -> Unit) {
    if (looks.isEmpty()) return
    val p = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val density = LocalDensity.current
    val state = rememberLazyListState()
    var hasRun by rememberSaveable { mutableStateOf(false) }
    val run = remember { Animatable(if (hasRun || reduce) 0f else 640f) }
    LaunchedEffect(Unit) {
        run.animateTo(0f, tween(Curves.coastMillis + 300, easing = Curves.coast))
        hasRun = true
    }
    val framePixels = with(density) { (pictureWidth + gap * 2).toPx() }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Column(Modifier.padding(horizontal = Spacing.m).semantics(mergeDescendants = true) { heading() }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("The film room"), style = AurumType.title, color = p.textPrimary)
            Text(tr("Grain, soft light and the colour of a real roll. Tap a frame to wear it."), style = AurumType.body, color = p.textSecondary)
        }
        val hint = tr("Pick a photo to edit with this look")
        LazyRow(
            state = state,
            contentPadding = PaddingValues(horizontal = Spacing.m),
            modifier = Modifier
                .fillMaxWidth()
                .height(pictureHeight + edge * 2)
                .graphicsLayer { translationX = run.value.dp.toPx() }
                .filmBase(p.background, edge) { state.firstVisibleItemIndex * framePixels + state.firstVisibleItemScrollOffset },
        ) {
            itemsIndexed(looks, key = { _, it -> it.id }) { index, look ->
                StripFrame(look, SamplePhoto.at(index), index + 1, gallery, Modifier.pressClickable(onClickLabel = hint, scale = 0.98f) { onPick(look) })
            }
        }
    }
}

/** One frame: the photo, with the look's name and frame number printed along its foot. */
@Composable
private fun StripFrame(look: LookRecipe, sample: SamplePhoto, number: Int, gallery: SampleGallery, modifier: Modifier) {
    val p = LocalPalette.current
    val reduce = LocalReduceMotion.current
    var left by remember { mutableFloatStateOf(0f) }
    val label = if (look.tier == Tier.member) tr("%@, members only", look.name) else look.name
    Box(modifier.fillMaxHeight().padding(horizontal = gap).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(pictureWidth, pictureHeight).clip(RoundedCornerShape(3.dp)).onGloballyPositioned { left = it.positionInRoot().x }) {
            // The picture lags the strip a little as it is pulled along.
            SampleFrame(
                gallery, sample, look,
                Modifier
                    .requiredWidth(pictureWidth + slack)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val travel = (left / (pictureWidth.toPx() * 2.4f)).coerceIn(-0.5f, 1.5f) - 0.5f
                        translationX = if (reduce) 0f else -travel * slack.toPx() / 2
                    },
                maxPixelSize = 560,
            )
            Row(
                Modifier
                    .align(Alignment.BottomStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
                    .padding(start = 8.dp, end = 8.dp, top = 26.dp, bottom = 7.dp)
                    .clearAndSetSemantics {},
            ) {
                Text(look.name, style = AurumType.caption, color = p.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("${number}A", style = AurumType.label, color = FilmStock.edgePrint)
            }
            if (look.tier == Tier.member) {
                Box(Modifier.align(Alignment.TopEnd).padding(6.dp).clip(CircleShape).background(p.background.copy(alpha = 0.7f)).padding(4.dp)) { CrownBadge(12.dp) }
            }
        }
    }
}
