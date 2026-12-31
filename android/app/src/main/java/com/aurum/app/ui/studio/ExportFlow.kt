package com.aurum.app.ui.studio

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.GoldButton
import com.aurum.app.ui.common.GoldProgressRing
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.OutlineButton
import com.aurum.app.ui.common.PrintCard
import com.aurum.app.ui.common.SkeletonBlock
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.paywall.PaywallFreeWay
import com.aurum.app.ui.paywall.PaywallScreen
import com.aurum.app.ui.paywall.PaywallSubject
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.EditDocument
import com.aurum.core.ExportDecision
import com.aurum.core.ExportGate
import com.aurum.core.PremiumItem
import com.aurum.core.PrintFinish

/**
 * Export: the gate (member items in a free edit), the export sheet, and the
 * paywall. The paywall is reachable only from here, as on iOS.
 */
@Composable
fun ExportFlow(export: ExportSession, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val container = export.studio.container
    val membership = container.brand.membershipName
    val state = export.state
    val entitlement by container.membership.entitlement.collectAsState()
    LaunchedEffect(export, entitlement, state) { export.prepare(entitlement) }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) export.save(export.awaitingPermission ?: export.document) else export.permissionRefused()
        export.awaitingPermission = null
    }

    fun save(edit: EditDocument) {
        val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            export.paywall = null
            export.awaitingPermission = edit
            permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            export.save(edit)
        }
    }

    BackHandler {
        when {
            export.paywall != null -> export.paywall = null
            export.isBusy -> (export.state as? ExportSession.State.Saved)?.roll?.stop()
            else -> onDismiss()
        }
    }

    export.paywall?.let { reason ->
        val alternative = export.alternative
        PaywallScreen(
            container,
            onClose = { export.paywall = null },
            onMember = export::joined,
            subject = when (reason) {
                ExportSession.Paywall.roll -> {
                    val saved = state as? ExportSession.State.Saved
                    val look = saved?.roll?.document?.lookApplications?.lastOrNull()?.let { container.catalog.look(it.lookID) }
                    PaywallSubject(
                        picture = remember(saved) { (export.proof ?: saved?.print?.thumbnail)?.asImageBitmap() },
                        headline = if (look != null) tr("The whole roll in %@.", look.name) else tr("The whole roll at once."),
                    )
                }
                else -> PaywallSubject(
                    picture = export.picture,
                    headline = if (reason == ExportSession.Paywall.look && alternative != null) tr("Keep %@ on this photo.", alternative.replaced.name)
                    else tr("Keep this photo exactly as you made it."),
                    freeWay = alternative?.let { PaywallFreeWay(export.alternativePicture, it.look.name) { save(it.document) } },
                )
            },
        )
        return
    }

    if (state is ExportSession.State.Saved) {
        SavedScreen(export, state, onDismiss)
        return
    }

    val decision = export.decision
    val gate = (decision as? ExportDecision.RequiresMembership)?.takeIf { state == ExportSession.State.Ready }
    val print = gate == null && (state == ExportSession.State.Ready || state == ExportSession.State.Working)

    // Scrim; tapping it closes unless an export is running.
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(p.background.copy(alpha = 0.6f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                if (state != ExportSession.State.Working) onDismiss()
            }
            .statusBarsPadding(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        // On a phone held sideways the print stands beside the controls.
        val isWide = maxWidth > maxHeight && maxHeight < 520.dp
        val stage = if (isWide) (maxHeight - 96.dp).coerceAtLeast(120.dp) else (maxHeight * if (maxHeight < 700.dp) 0.32f else 0.4f).coerceIn(130.dp, 380.dp)
        Column(
            Modifier
                .widthIn(max = if (isWide) Dp.Unspecified else 560.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(p.surface)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .aurumEntrance(distance = 48.dp)
                .animateContentSize(motion())
                .navigationBarsPadding(),
        ) {
            if (gate != null) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    GateContent(
                        export, gate.items, membership,
                        onJoin = { export.paywall = ExportSession.Paywall.look },
                        onFree = { save(export.alternative?.document ?: ExportGate.strippingPremium(export.document, container.catalog)) },
                        onClose = onDismiss,
                    )
                }
                return@Column
            }
            Row(Modifier.padding(start = Spacing.l, end = Spacing.s, top = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Export"), style = AurumType.title, color = p.textPrimary, modifier = Modifier.weight(1f).heightIn(min = 48.dp).wrapContentHeight().semantics { heading() })
                if (state != ExportSession.State.Working) IconAction(AurumIcons.close, tr("Close"), onDismiss)
            }
            when {
                print && isWide -> Row(Modifier.padding(horizontal = Spacing.l), horizontalArrangement = Arrangement.spacedBy(Spacing.l), verticalAlignment = Alignment.CenterVertically) {
                    Stage(export, Modifier.weight(0.8f).height(stage).padding(bottom = Spacing.m))
                    Column(Modifier.weight(1f).height(stage)) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { FinishChoices(export, 44.dp) }
                        SaveArea(export, allowed(decision), Modifier.padding(vertical = Spacing.s)) { save(export.document) }
                    }
                }
                print -> {
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l)) {
                        Stage(export, Modifier.fillMaxWidth().height(stage))
                        FinishChoices(export, 60.dp, Modifier.padding(top = Spacing.m))
                    }
                    SaveArea(export, allowed(decision), Modifier.padding(horizontal = Spacing.l).padding(top = Spacing.s, bottom = Spacing.s)) { save(export.document) }
                }
                else -> Column(Modifier.padding(start = Spacing.l, end = Spacing.l, bottom = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    val problem = when (state) {
                        ExportSession.State.PermissionDenied -> tr("AURUM needs permission to add photos. You can allow it in Settings.")
                        ExportSession.State.MissingBackground -> tr("The background photo is no longer available. Choose another one.")
                        else -> tr("The export didn't finish. Please try again.")
                    }
                    Text(problem, style = AurumType.body, color = p.textSecondary)
                    if (state == ExportSession.State.MissingBackground) GoldButton(tr("Close"), onClick = onDismiss)
                    else GoldButton(tr("Try again"), onClick = export::tryAgain)
                }
            }
        }
    }
}

private fun allowed(decision: ExportDecision) = decision as? ExportDecision.Allowed

/** The photo as it will be saved. */
@Composable
private fun Stage(export: ExportSession, modifier: Modifier) = key(export.plan) {
    val proof by rememberProof(export, export.proof, export.plan.document, export.isMarked)
    FinishStage(proof, if (export.finish == PrintFinish.plain) tr("Your photo") else tr("Your photo: %@", export.finish.label()), modifier)
}

@Composable
private fun FinishChoices(export: ExportSession, tileHeight: Dp, modifier: Modifier = Modifier) {
    val busy = export.state == ExportSession.State.Working
    val fade by animateFloatAsState(if (busy) 0.35f else 1f, motion(), label = "choices")
    Column(modifier.alpha(fade), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        key(export.plan) { FinishPicker(export, export.proof, export.plan.document, export.isMarked, height = tileHeight) }
        DateRow(export)
    }
}

@Composable
private fun SaveArea(export: ExportSession, allowed: ExportDecision.Allowed?, modifier: Modifier, onSave: () -> Unit) {
    val p = LocalPalette.current
    val container = export.studio.container
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (export.state == ExportSession.State.Working) {
            Row(Modifier.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                GoldProgressRing(null, size = 28.dp)
                Text(tr("Finishing your photo…"), style = AurumType.body, color = p.textSecondary, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        } else {
            GoldButton(tr("Save"), onClick = onSave, sheen = true)
        }
        if (allowed == null) return@Column
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(
                when {
                    allowed.watermark -> tr("Free export: up to %lld px with a small %@ mark", allowed.maxPixelSize ?: 0, container.brand.watermarkText)
                    export.exporter.keepsFullSize(export.document.source.pixelSize) -> tr("Full resolution, no watermark")
                    else -> tr("The largest size this phone can make, no watermark")
                },
                style = AurumType.caption, color = p.textTertiary, modifier = Modifier.weight(1f),
            )
            if (allowed.watermark && export.state == ExportSession.State.Ready) TextAction(tr("Remove mark"), { export.paywall = ExportSession.Paywall.mark })
        }
    }
}

/** The name of a member item as the user knows it. */
@Composable
private fun PremiumItem.label(): String = when (this) {
    is PremiumItem.Look -> name // look names are brand content
    is PremiumItem.Sticker -> tr("Members' sticker")
    else -> trDynamic(displayName)
}

/** Both ways to finish, side by side on the user's own photo when a free look can stand in. */
@Composable
private fun GateContent(export: ExportSession, items: List<PremiumItem>, membership: String, onJoin: () -> Unit, onFree: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val alternative = export.alternative
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (alternative != null) tr("%@ is a member look", alternative.replaced.name) else tr("This edit uses member items"),
            style = AurumType.headline, color = p.textPrimary, modifier = Modifier.weight(1f).semantics { heading() },
        )
        IconAction(AurumIcons.close, tr("Close"), onClose)
    }
    if (alternative != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            GatePrint(export, export.picture, export.document, false, alternative.replaced.name, tr("For members"), Modifier.weight(1f), 0)
            GatePrint(export, export.alternativePicture, alternative.document, true, alternative.look.name, tr("Closest free look"), Modifier.weight(1f), 2)
        }
        if (alternative.leftOut.isNotEmpty()) {
            val names = alternative.leftOut.map { it.label() }.joinToString(", ")
            Text(tr("Saving for free also leaves out: %@", names), style = AurumType.caption, color = p.textSecondary)
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (item in items) Text("· ${item.label()}", style = AurumType.body, color = p.textPrimary)
        }
    }
    // Whichever way it is saved, it is saved in this finish.
    val shown = remember(export.picture) { export.picture?.asAndroidBitmap() }
    Column {
        FinishPicker(export, shown, export.document, isMarked = false, height = 48.dp)
        DateRow(export)
    }
    GoldButton(tr("Join %@", membership), onClick = onJoin)
    OutlineButton(
        if (alternative != null) tr("Save with the closest free look") else tr("Export without them"),
        onClick = onFree, modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun GatePrint(export: ExportSession, picture: ImageBitmap?, edit: EditDocument, isMarked: Boolean, name: String, caption: String, modifier: Modifier, index: Int) {
    val p = LocalPalette.current
    val proof by rememberProof(export, remember(picture) { picture?.asAndroidBitmap() }, edit, isMarked)
    Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.BottomCenter) {
            val print = proof
            if (print != null) PrintCard(print.picture, Modifier.aurumEntrance(index, distance = 24.dp), maxWidth = maxWidth, maxHeight = maxHeight, window = print.window.takeIf { print.finish != PrintFinish.plain })
            else SkeletonBlock(Modifier.fillMaxSize(), 3.dp)
        }
        Text(name, style = AurumType.headline, color = p.textPrimary, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        Text(caption, style = AurumType.caption, color = p.textTertiary, textAlign = TextAlign.Center)
    }
}
