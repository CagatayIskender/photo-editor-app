package com.aurum.app.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aurum.app.AppContainer
import com.aurum.app.BuildConfig
import com.aurum.app.billing.RestoreOutcome
import com.aurum.app.billing.TrialState
import com.aurum.app.l10n.tr
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.CrownBadge
import com.aurum.app.ui.common.GoldButton
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.OutlineButton
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.paywall.LegalLinks
import com.aurum.app.ui.paywall.PaywallScreen
import com.aurum.app.ui.paywall.openUrl
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.Entitlement
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/** Where someone sees their membership, cancels it, brings it back, and finds short answers. */
@Composable
fun MembershipHelpScreen(container: AppContainer, onClose: () -> Unit) {
    val p = LocalPalette.current
    var showPaywall by rememberSaveable { mutableStateOf(false) }
    // It may have been cancelled or bought somewhere else since the app was opened.
    LaunchedEffect(Unit) { container.membership.refresh() }
    Box(Modifier.fillMaxSize().background(p.background)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs), horizontalArrangement = Arrangement.End) {
                IconAction(AurumIcons.close, tr("Close"), onClose)
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(Spacing.l),
            ) {
                Text(tr("Membership and help"), style = AurumType.title, color = p.textPrimary, modifier = Modifier.semantics { heading() })
                MembershipCard(container, Modifier.aurumEntrance(0)) { showPaywall = true }
                Answers(Modifier.aurumEntrance(1))
                Contact(container, Modifier.aurumEntrance(2))
            }
        }
        if (showPaywall) {
            BackHandler { showPaywall = false }
            PaywallScreen(container, onClose = { showPaywall = false }, onMember = { showPaywall = false })
        }
    }
}

/** What the user has now, and everything that can be done about it. */
@Composable
private fun MembershipCard(container: AppContainer, modifier: Modifier, onJoin: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entitlement by container.membership.entitlement.collectAsState()
    val trial by container.membership.trial.collectAsState()
    val isMember = entitlement == Entitlement.member
    var isRestoring by remember { mutableStateOf(false) }
    var restored by remember { mutableStateOf<RestoreOutcome?>(null) }

    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.surface).padding(Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                if (isMember) CrownBadge(18.dp)
                Text(if (isMember) tr("You're a member") else tr("You're not a member"), style = AurumType.headline, color = p.textPrimary)
            }
            Text(
                when {
                    !isMember -> tr("Editing is free. Membership opens every look and saves without the 2048 px limit or the mark.")
                    else -> (trial as? TrialState.Active)?.let { trialLine(it) } ?: tr("Every look and tool is open.")
                },
                style = AurumType.body, color = p.textSecondary,
            )
        }
        if (!isMember) GoldButton(tr("See membership"), onClick = onJoin)
        // Also for someone the app does not know as a member: the store may know better.
        val packageName = context.packageName
        OutlineButton(
            tr("Manage or cancel in Google Play"),
            onClick = { context.openUrl("https://play.google.com/store/account/subscriptions?package=$packageName") },
            modifier = Modifier.fillMaxWidth(),
        )
        TextAction(tr("Restore purchases"), {
            isRestoring = true
            restored = null
            scope.launch {
                restored = container.membership.restore()
                isRestoring = false
            }
        }, Modifier.align(Alignment.CenterHorizontally), enabled = !isRestoring)
        restored?.let {
            Text(
                when (it) {
                    RestoreOutcome.restored -> tr("Your membership is back.")
                    RestoreOutcome.nothingFound -> tr("No membership was found for this Google account.")
                    RestoreOutcome.failed -> tr("Couldn't restore purchases. Please try again.")
                },
                style = AurumType.body, color = p.textSecondary, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
private fun trialLine(trial: TrialState.Active): String {
    val locale = LocalConfiguration.current.locales[0]
    val day = remember(trial, locale) { formatDay(trial.endsAt, DateTimeFormatter.ofPattern("d MMMM", locale)) }
    return if (trial.renews) tr("Your free trial ends on %@. Membership starts then unless you cancel.", day)
    else tr("Your free trial ends on %@. It is cancelled, so you won't be charged.", day)
}

private fun formatDay(at: Instant, format: DateTimeFormatter) = at.atZone(ZoneId.systemDefault()).format(format)

@Composable
private fun Answers(modifier: Modifier) {
    val p = LocalPalette.current
    val answers = listOf(
        tr("How do I cancel?") to tr("Open Google Play with the button above and cancel there. Membership stays open until the end of the paid period."),
        tr("I'm a member but the app doesn't know") to tr("Sign in to Google Play with the account you bought it with, then tap “Restore purchases”."),
        tr("Where are my photos?") to tr("Photos are edited on your phone; AURUM has no server. Finished ones are saved to your gallery."),
        tr("If I remove a print from the Vault, is the photo deleted?") to tr("No. Saved photos and videos stay in your gallery. If removing a print will also delete its editable project, AURUM asks first. You can undo the removal for a short time."),
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        answers.forEach { (question, answer) ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(question, style = AurumType.headline, color = p.textPrimary, modifier = Modifier.semantics { heading() })
                Text(answer, style = AurumType.body, color = p.textSecondary)
            }
        }
    }
}

/** A way to write, the legal pages and the version. The first two show once Brand/brand.json has them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Contact(container: AppContainer, modifier: Modifier) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val links = container.brand.links
    Column(modifier.fillMaxWidth()) {
        links.supportUrl?.let { url ->
            OutlineButton(tr("Write to us"), onClick = { context.openUrl(url) }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(Spacing.xs))
        }
        // Lines up the words, not their touch areas, with the text above.
        FlowRow(Modifier.offset(x = (-10).dp)) { LegalLinks(links) }
        Text("${container.brand.appName} ${BuildConfig.VERSION_NAME}", style = AurumType.caption, color = p.textTertiary)
    }
}
