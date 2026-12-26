package com.aurum.app.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aurum.app.imaging.SamplePhoto
import com.aurum.app.imaging.welcomeLook
import com.aurum.app.l10n.tr
import com.aurum.app.ui.AppViewModel
import com.aurum.app.ui.common.GoldButton
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.film.BeforeAfterStage
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing

/**
 * The first screen: what film does to a photo, and one button that asks for
 * the person's own. The photo opens on its six frames, and the frame they keep
 * is what AURUM learns their taste from.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(model: AppViewModel) {
    val p = LocalPalette.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Large text on a small phone scrolls under a picture that keeps some room.
        val wordsAtMost = maxHeight * 0.72f
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            BeforeAfterStage(
                model.container.gallery, SamplePhoto.yellowCar, model.container.catalog.welcomeLook,
                Modifier.weight(1f).fillMaxWidth(),
            )
            Column(Modifier.heightIn(max = wordsAtMost).verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(
                    tr("Give us a photo,\nwe'll put it on film."), style = AurumType.display, color = p.textPrimary,
                    modifier = Modifier.aurumEntrance(0, distance = 22.dp),
                )
                Text(
                    tr("You'll see six frames. Pick one and you're done."), style = AurumType.body, color = p.textSecondary,
                    modifier = Modifier.aurumEntrance(1),
                )
                Spacer(Modifier.height(Spacing.l))
                GoldButton(tr("Choose a photo"), onClick = { model.startCreating() })
                FlowRow(
                    Modifier.fillMaxWidth().padding(bottom = Spacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        tr("Your photo never leaves your phone."), style = AurumType.caption, color = p.textSecondary,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                    Box(
                        Modifier.heightIn(min = 48.dp).pressClickable(onClick = model::completeOnboarding).padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(tr("Look around first"), style = AurumType.caption, color = p.accent) }
                }
            }
        }
        NoticeLine(model, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}
