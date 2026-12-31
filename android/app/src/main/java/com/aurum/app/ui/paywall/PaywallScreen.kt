package com.aurum.app.ui.paywall

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.aurum.app.AppContainer
import com.aurum.app.billing.MembershipPlan
import com.aurum.app.billing.PlanPeriod
import com.aurum.app.billing.RestoreOutcome
import com.aurum.app.billing.TrialState
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.reminders.TrialReminder
import com.aurum.app.ui.common.AmbientGlow
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.CrownBadge
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.DevelopingImage
import com.aurum.app.ui.common.GoldButton
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.PrintCard
import com.aurum.app.ui.common.SkeletonBlock
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.common.aurumRiseIn
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.BrandConfig
import com.aurum.core.Entitlement
import com.aurum.core.PaywallCompletion
import com.aurum.core.PurchaseOutcome
import com.aurum.core.TrialTimeline
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class PaywallMessage { unavailable, unreachable, pending, failed, nothingFound, restoreFailed }

/** What the user was finishing when membership came up, so the page is about their photo. */
class PaywallSubject(
    /** Their photo as it would be saved with membership. */
    val picture: ImageBitmap?,
    /** One sentence, already in the user's language. */
    val headline: String,
    /** The free way to finish, always on screen. */
    val freeWay: PaywallFreeWay? = null,
)

class PaywallFreeWay(val picture: ImageBitmap?, val lookName: String, val onUse: () -> Unit)

/**
 * Membership, shown only when saving. Prices, trials and the purchase itself
 * come from [com.aurum.app.billing.MembershipStore]; the trial is laid out
 * day by day from the length the store gives, and a reminder is promised only
 * when notifications allow it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PaywallScreen(container: AppContainer, onClose: () -> Unit, onMember: () -> Unit, subject: PaywallSubject? = null) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config = container.config
    var plans by remember { mutableStateOf<List<MembershipPlan>?>(null) }
    var selected by remember { mutableStateOf<MembershipPlan?>(null) }
    var message by remember { mutableStateOf<PaywallMessage?>(null) }
    var busy by remember { mutableStateOf(false) }

    // Read again on return, in case notifications were switched on in Settings.
    fun reminderPermission() = container.trialReminder.permission(
        canExplain = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.findActivity()?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true,
    )
    var reminder by remember { mutableStateOf(reminderPermission()) }
    LifecycleResumeEffect(Unit) {
        reminder = reminderPermission()
        onPauseOrDispose { }
    }
    val entitlement by container.membership.entitlement.collectAsState()
    var trialRequested by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val completion = remember { PaywallCompletion() }
    fun dismiss() {
        completion.dismiss()
        onClose()
    }
    BackHandler(enabled = !completion.finished) { dismiss() }
    val askForNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { asking = false }

    // One exit for checkout, restore and later approvals. Wait for the immediate result
    // to decide on the reminder, and for the activity to resume before opening a picker.
    LifecycleResumeEffect(entitlement, busy, asking) {
        val store = container.membership
        if (trialRequested && !completion.finished && !busy && !asking &&
            store.entitlement.value == Entitlement.member && store.trial.value is TrialState.Active &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && reminderPermission() == TrialReminder.Permission.canAsk
        ) {
            trialRequested = false
            asking = true
            container.prefs.hasAskedForNotifications = true
            askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (completion.complete(store.entitlement.value, busy, asking)) {
            onMember()
        }
        onPauseOrDispose { }
    }

    // Goes up with every "Try again".
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        container.membership.plans()
            .onSuccess { list ->
                plans = list
                selected = list.firstOrNull { it.period.name == config.highlightedPlan } ?: list.firstOrNull()
                if (list.isEmpty()) message = PaywallMessage.unavailable
            }
            .onFailure {
                plans = emptyList()
                message = PaywallMessage.unreachable
            }
    }

    val plan = selected
    val trial = plan?.trialDays?.takeIf { it > 0 }
    val buy: () -> Unit = {
        val activity = context.findActivity()
        if (activity != null && plan != null && !busy && !asking && !completion.finished) {
            busy = true
            message = null
            trialRequested = trial != null && trial >= TrialTimeline.MIN_DAYS_FOR_REMINDER
            scope.launch {
                val outcome = container.membership.purchase(activity, plan)
                trialRequested = trialRequested && (outcome == PurchaseOutcome.Pending ||
                    outcome is PurchaseOutcome.Purchased && outcome.startedTrial)
                message = when (outcome) {
                    PurchaseOutcome.Pending -> PaywallMessage.pending
                    PurchaseOutcome.Unavailable -> PaywallMessage.unreachable
                    PurchaseOutcome.Failed -> PaywallMessage.failed
                    PurchaseOutcome.Cancelled, is PurchaseOutcome.Purchased -> null
                }
                busy = false
            }
        }
    }

    Box(Modifier.fillMaxSize().background(p.background)) {
        AmbientGlow(intensity = 0.6f)
        Column(Modifier.align(Alignment.TopCenter).widthIn(max = 560.dp).fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs), horizontalArrangement = Arrangement.End) {
                IconAction(AurumIcons.close, tr("Close"), ::dismiss)
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                PaywallHeader(container, subject)

                val list = plans
                AnimatedVisibility(plan != null, enter = aurumRiseIn(), exit = fadeOut(motion())) {
                    if (plan != null) {
                        TrialSteps(plan, trial, reminder, onOpenSettings = { context.openNotificationSettings() })
                    }
                }
                if (list == null) {
                    SkeletonBlock(Modifier.fillMaxWidth().height(168.dp), 14.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        repeat(2) { SkeletonBlock(Modifier.weight(1f).height(84.dp), 14.dp) }
                    }
                } else if (list.isNotEmpty()) {
                    Row(Modifier.height(IntrinsicSize.Max).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        list.forEachIndexed { index, item ->
                            PlanCard(item, item == plan, Modifier.weight(1f).fillMaxHeight().aurumEntrance(index + 3)) { selected = item }
                        }
                    }
                }

                message?.let {
                    Text(messageText(it), style = AurumType.caption, color = p.textSecondary, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }

                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (list != null && list.isEmpty()) {
                        GoldButton(tr("Try again"), busy = busy, onClick = {
                            message = null
                            plans = null
                            attempt += 1
                        })
                    } else {
                        plan?.let { BilledPrice(it, trial, container.brand.membershipName) }
                        GoldButton(tr("Join"), enabled = plan != null, busy = busy, sheen = true, onClick = buy)
                    }
                    // With a free way to finish on screen, that card already says it.
                    if (plan != null && subject?.freeWay == null) {
                        Text(
                            tr("AURUM works without membership too: free looks, saved up to 2048 px with a small mark."),
                            style = AurumType.caption, color = p.textSecondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.Center) {
                        TextAction(tr("Restore"), {
                            busy = true
                            message = null
                            scope.launch {
                                when (container.membership.restore()) {
                                    RestoreOutcome.restored -> Unit
                                    RestoreOutcome.nothingFound -> message = PaywallMessage.nothingFound
                                    RestoreOutcome.failed -> message = PaywallMessage.restoreFailed
                                }
                                busy = false
                            }
                        }, color = p.textSecondary, enabled = !busy)
                        LegalLinks(container.brand.links)
                    }
                }
            }
            // Outside the scroll, so the way out without paying never has to be looked for.
            subject?.freeWay?.let { FreeWayCard(it, enabled = !busy, Modifier.padding(horizontal = Spacing.l).padding(top = Spacing.xs, bottom = Spacing.m)) }
        }
    }
}

/**
 * What will be charged, when, how often and how to stop it, right above the
 * button that agrees to it, so nobody reaches the button without passing it.
 * Both stores want the billed amount to be the clearest price on the page, so
 * it is the largest one and the free days are said below it, smaller.
 */
@Composable
private fun BilledPrice(plan: MembershipPlan, trial: Int?, membershipName: String) {
    val p = LocalPalette.current
    val locale = LocalConfiguration.current.locales[0]
    val yearly = plan.period == PlanPeriod.yearly
    val firstPayment = remember(plan, locale) {
        trial?.let { TrialTimeline(Instant.now(), it, ZoneId.systemDefault()).endsAt.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMMM", locale)) }
    }
    Column(
        Modifier.fillMaxWidth().padding(bottom = Spacing.xs).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "$membershipName, ${(if (yearly) tr("Yearly") else tr("Weekly")).lowercase(locale)}",
            style = AurumType.caption, color = p.textSecondary, textAlign = TextAlign.Center,
        )
        Text(
            if (yearly) tr("%@ / year", plan.displayPrice) else tr("%@ / week", plan.displayPrice),
            style = AurumType.headline.copy(fontSize = 30.sp, lineHeight = 38.sp), color = p.textPrimary, textAlign = TextAlign.Center,
        )
        Text(
            if (trial != null && firstPayment != null) tr("First %lld days free. First payment on %@.", trial, firstPayment) else tr("The first payment is today."),
            style = AurumType.body, color = p.textPrimary, textAlign = TextAlign.Center,
        )
        Text(
            if (yearly) tr("Renews every year. Cancel anytime in Google Play.") else tr("Renews every week. Cancel anytime in Google Play."),
            style = AurumType.caption, color = p.textSecondary, textAlign = TextAlign.Center,
        )
    }
}

/** The user's own print beside the promise, or the plain headline and benefits when there is no photo. */
@Composable
private fun PaywallHeader(container: AppContainer, subject: PaywallSubject?) {
    val p = LocalPalette.current
    val picture = subject?.picture
    if (subject != null && picture != null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            PrintCard(picture, Modifier.aurumEntrance(0, distance = 22.dp), maxWidth = 124.dp, maxHeight = 148.dp)
            Column(Modifier.weight(1f).aurumEntrance(1), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(subject.headline, style = AurumType.title.copy(fontSize = 23.sp, lineHeight = 29.sp), color = p.textPrimary, modifier = Modifier.semantics { heading() })
                Text(
                    tr("All %lld looks, without the 2048 px limit or the mark.", container.catalog.looks.size),
                    style = AurumType.body.copy(fontSize = 13.sp, lineHeight = 19.sp), color = p.textSecondary,
                )
            }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        CrownBadge(22.dp)
        Text(
            subject?.headline ?: trDynamic(container.config.paywallHeadline),
            style = AurumType.display, color = p.textPrimary, modifier = Modifier.aurumEntrance(0, distance = 22.dp).semantics { heading() },
        )
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            container.config.paywallBenefits.forEachIndexed { index, benefit ->
                Row(Modifier.aurumEntrance(index + 1), verticalAlignment = Alignment.CenterVertically) {
                    Icon(AurumIcons.check, null, tint = p.accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(Spacing.xs))
                    Text(trDynamic(benefit), style = AurumType.body, color = p.textPrimary)
                }
            }
        }
    }
}

private class TrialStep(val title: String, val date: String?, val text: String, val action: Pair<String, () -> Unit>? = null, val muted: Boolean = false)

/** The trial, day by day. The gold line runs down from today and slows to a stop. */
@Composable
private fun TrialSteps(plan: MembershipPlan, trial: Int?, reminder: TrialReminder.Permission, onOpenSettings: () -> Unit) {
    val p = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val locale = LocalConfiguration.current.locales[0]
    val timeline = remember(plan) { trial?.let { TrialTimeline(Instant.now(), it, ZoneId.systemDefault()) } }
    val format = remember(locale) { DateTimeFormatter.ofPattern("d MMMM", locale) }
    fun date(at: Instant) = at.atZone(ZoneId.systemDefault()).format(format)

    val steps = if (timeline == null) {
        listOf(TrialStep(tr("Today"), null, tr("Membership starts and is charged right away. Cancel anytime; it stays open until the end of the paid period.")))
    } else buildList {
        add(TrialStep(tr("Today"), null, tr("Everything opens. Nothing is charged.")))
        val at = timeline.reminderAt
        val day = timeline.reminderDay
        if (at != null && day != null) {
            val title = tr("Day %lld", day)
            add(
                when (reminder) {
                    TrialReminder.Permission.granted -> TrialStep(title, date(at), tr("We remind you two days before it ends."))
                    TrialReminder.Permission.canAsk -> TrialStep(title, date(at), tr("We remind you two days before it ends, if you allow notifications."))
                    TrialReminder.Permission.refused -> TrialStep(
                        title, date(at), tr("Notifications are off, so we can't remind you. Two days left to decide."),
                        action = tr("Turn on notifications") to onOpenSettings, muted = true,
                    )
                },
            )
        }
        add(TrialStep(tr("Day %lld", timeline.days), date(timeline.endsAt), tr("Membership starts and %@ is charged. Cancel before then and you pay nothing.", plan.displayPrice)))
    }

    val run = remember(steps.size) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(steps.size) { run.animateTo(1f, tween(Curves.coastMillis, delayMillis = 250, easing = Curves.settle)) }
    Column {
        steps.forEachIndexed { index, step ->
            val last = index == steps.lastIndex
            Row(
                Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val x = 8.dp.toPx()
                        val y = 11.dp.toPx()
                        val reached = run.value * steps.size - index
                        if (!last) {
                            drawLine(p.hairline, Offset(x, y), Offset(x, size.height + y), 2.dp.toPx())
                            val length = size.height * reached.coerceIn(0f, 1f)
                            drawLine(p.accent.copy(alpha = if (index == 0) 1f else 0.55f), Offset(x, y), Offset(x, y + length), 2.dp.toPx())
                        }
                        val dot = ((reached + 0.4f) * 2f).coerceIn(0f, 1f)
                        drawCircle(p.background, 8.dp.toPx(), Offset(x, y))
                        if (step.muted) drawCircle(p.textTertiary, 5.dp.toPx() * dot, Offset(x, y), style = Stroke(1.5.dp.toPx()))
                        else drawCircle(p.accent, 6.dp.toPx() * dot, Offset(x, y))
                    }
                    .semantics(mergeDescendants = true) {}
                    .padding(start = 32.dp, bottom = if (last) 0.dp else 14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(step.title, style = AurumType.headline, color = p.textPrimary)
                        step.date?.let { Text(it, style = AurumType.caption, color = p.textTertiary) }
                    }
                    Text(step.text, style = AurumType.body.copy(fontSize = 14.sp, lineHeight = 20.sp), color = p.textSecondary)
                    step.action?.let { (label, open) -> TextAction(label, open, Modifier.offset(x = (-10).dp)) }
                }
            }
        }
    }
}

@Composable
private fun messageText(message: PaywallMessage): String = when (message) {
    PaywallMessage.unavailable -> tr("Membership isn't available right now.")
    PaywallMessage.unreachable -> tr("Couldn't reach Google Play. Check your connection and try again.")
    PaywallMessage.pending -> tr("Your purchase is waiting for approval. We'll unlock membership as soon as it's approved.")
    PaywallMessage.failed -> tr("The purchase didn't go through. You haven't been charged.")
    PaywallMessage.nothingFound -> tr("No membership was found for this Google account.")
    PaywallMessage.restoreFailed -> tr("Couldn't restore purchases. Please try again.")
}

@Composable
private fun PlanCard(plan: MembershipPlan, isSelected: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(14.dp)
    val border by animateDpAsState(if (isSelected) 1.5.dp else 1.dp, motion(), label = "planBorder")
    val borderColor by animateColorAsState(if (isSelected) p.accent else p.hairline, motion(), label = "planColor")
    val yearly = plan.period == PlanPeriod.yearly
    Column(
        modifier
            .clip(shape)
            .background(p.surface)
            .border(border, borderColor, shape)
            .pressClickable(role = Role.RadioButton, scale = 0.985f, onClick = onSelect)
            .semantics(mergeDescendants = true) { selected = isSelected }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(if (yearly) tr("Yearly") else tr("Weekly"), style = AurumType.caption, color = if (isSelected) p.accent else p.textSecondary)
        Text(if (yearly) tr("%@ / year", plan.displayPrice) else tr("%@ / week", plan.displayPrice), style = AurumType.headline, color = p.textPrimary)
        val detail = plan.pricePerWeek?.let { tr("%@ a week", it) } ?: if ((plan.trialDays ?: 0) == 0) tr("No free trial") else null
        detail?.let { Text(it, style = AurumType.caption, color = p.textTertiary) }
    }
}

/** Saving with the closest free look: as easy to find as the purchase. */
@Composable
private fun FreeWayCard(way: PaywallFreeWay, enabled: Boolean, modifier: Modifier) {
    val p = LocalPalette.current
    Row(
        modifier
            .fillMaxWidth()
            .pressClickable(enabled = enabled, scale = 0.985f, onClick = way.onUse)
            .clip(RoundedCornerShape(14.dp))
            .background(p.surface)
            .semantics(mergeDescendants = true) {}
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(width = 48.dp, height = 60.dp).clip(RoundedCornerShape(3.dp)).background(p.surfaceRaised)) {
            way.picture?.let { DevelopingImage(it, Modifier.fillMaxSize()) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(tr("Save with %@", way.lookName), style = AurumType.headline, color = p.textPrimary)
            Text(tr("The closest free look"), style = AurumType.caption, color = p.textSecondary)
        }
        Icon(AurumIcons.forward, null, tint = p.accent, modifier = Modifier.size(18.dp))
    }
}

private fun Context.openNotificationSettings() {
    runCatching {
        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Terms and Privacy, as far as they exist. */
@Composable
internal fun LegalLinks(links: BrandConfig.Links) {
    val p = LocalPalette.current
    val context = LocalContext.current
    links.termsUrl?.let { TextAction(tr("Terms"), { context.openUrl(it) }, color = p.textSecondary) }
    links.privacyUrl?.let { TextAction(tr("Privacy"), { context.openUrl(it) }, color = p.textSecondary) }
}

internal fun Context.openUrl(url: String) {
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
