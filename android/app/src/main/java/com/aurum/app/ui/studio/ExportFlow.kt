package com.aurum.app.ui.studio

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.DrawnCheckmark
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
            export.state != ExportSession.State.Working -> onDismiss()
        }
    }

    export.paywall?.let { reason ->
        val alternative = export.alternative
        PaywallScreen(
            container,
            onClose = { export.paywall = null },
            onMember = export::joined,
            subject = PaywallSubject(
                picture = export.picture,
                headline = if (reason == ExportSession.Paywall.look && alternative != null) tr("Keep %@ on this photo.", alternative.replaced.name)
                else tr("Keep this photo exactly as you made it."),
                freeWay = alternative?.let { PaywallFreeWay(export.alternativePicture, it.look.name) { save(it.document) } },
            ),
        )
        return
    }

    // Scrim; tapping it closes unless an export is running.
    Box(
        Modifier
            .fillMaxSize()
            .background(p.background.copy(alpha = 0.6f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                if (state != ExportSession.State.Working) onDismiss()
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(p.surface)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .aurumEntrance(distance = 48.dp)
                .animateContentSize(motion())
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            val decision = export.decision
            if (decision is ExportDecision.RequiresMembership && state == ExportSession.State.Ready) {
                GateContent(
                    export, decision.items, membership,
                    onJoin = { export.paywall = ExportSession.Paywall.look },
                    onFree = { save(export.alternative?.document ?: ExportGate.strippingPremium(export.document, container.catalog)) },
                    onClose = onDismiss,
                )
                return@Column
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Export"), style = AurumType.title, color = p.textPrimary, modifier = Modifier.weight(1f).semantics { heading() })
                if (state != ExportSession.State.Working) IconAction(AurumIcons.close, tr("Close"), onDismiss)
            }
            when (state) {
                ExportSession.State.Ready -> {
                    val allowed = decision as? ExportDecision.Allowed ?: return@Column
                    Text(
                        when {
                            allowed.watermark -> tr("Free export: up to %lld px with a small %@ mark", allowed.maxPixelSize ?: 0, container.brand.watermarkText)
                            export.exporter.keepsFullSize(export.document.source.pixelSize) -> tr("Full resolution, no watermark")
                            else -> tr("The largest size this phone can make, no watermark")
                        },
                        style = AurumType.caption, color = p.textTertiary,
                    )
                    GoldButton(tr("Save"), onClick = { save(export.document) }, sheen = true)
                    if (allowed.watermark) TextAction(tr("Remove mark"), { export.paywall = ExportSession.Paywall.mark })
                }
                ExportSession.State.Working -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    GoldProgressRing(null, size = 28.dp)
                    Text(tr("Finishing your photo…"), style = AurumType.body, color = p.textSecondary, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                is ExportSession.State.Saved -> {
                    val picture = remember(state) { state.print.thumbnail.asImageBitmap() }
                    FreshPrint(picture, Modifier.fillMaxWidth().height(190.dp))
                    Row(
                        Modifier.align(Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        DrawnCheckmark(24.dp)
                        Text(tr("Saved to Photos"), style = AurumType.headline, color = p.textPrimary, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                    val shareTitle = tr("Share")
                    OutlineButton(shareTitle, onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "image/jpeg"
                            putExtra(Intent.EXTRA_STREAM, state.print.uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(send, shareTitle))
                    }, modifier = Modifier.fillMaxWidth(), icon = AurumIcons.share)
                    GoldButton(tr("Done"), onClick = onDismiss)
                }
                ExportSession.State.Failed -> {
                    Text(tr("The export didn't finish. Please try again."), style = AurumType.body, color = p.textSecondary)
                    GoldButton(tr("Try again"), onClick = export::tryAgain)
                }
                ExportSession.State.PermissionDenied -> {
                    Text(tr("AURUM needs permission to add photos. You can allow it in Settings."), style = AurumType.body, color = p.textSecondary)
                    GoldButton(tr("Try again"), onClick = export::tryAgain)
                }
            }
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
            GatePrint(export.picture, alternative.replaced.name, tr("For members"), Modifier.weight(1f), 0)
            GatePrint(export.alternativePicture, alternative.look.name, tr("Closest free look"), Modifier.weight(1f), 2)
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
    GoldButton(tr("Join %@", membership), onClick = onJoin)
    OutlineButton(
        if (alternative != null) tr("Save with the closest free look") else tr("Export without them"),
        onClick = onFree, modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun GatePrint(picture: ImageBitmap?, name: String, caption: String, modifier: Modifier, index: Int) {
    val p = LocalPalette.current
    Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(196.dp), contentAlignment = Alignment.BottomCenter) {
            if (picture != null) PrintCard(picture, Modifier.aurumEntrance(index, distance = 24.dp), maxWidth = maxWidth, maxHeight = maxHeight)
            else SkeletonBlock(Modifier.fillMaxSize(), 3.dp)
        }
        Text(name, style = AurumType.headline, color = p.textPrimary, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        Text(caption, style = AurumType.caption, color = p.textTertiary, textAlign = TextAlign.Center)
    }
}
