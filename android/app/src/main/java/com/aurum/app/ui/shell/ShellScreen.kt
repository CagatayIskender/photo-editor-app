package com.aurum.app.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.aurum.app.l10n.tr
import com.aurum.app.ui.AppViewModel
import com.aurum.app.ui.Tab
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.aurumRiseIn
import com.aurum.app.ui.common.aurumRiseOut
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.MonthlySheet
import java.time.ZoneId
import kotlinx.coroutines.delay

/** Salon and Vault around the button that starts a new photo. */
@Composable
fun ShellScreen(model: AppViewModel) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().background(p.background)) {
        Box(Modifier.weight(1f).statusBarsPadding()) {
            val fade = motion<Float>(220)
            Crossfade(model.tab, animationSpec = fade, label = "tab") { tab ->
                when (tab) {
                    Tab.salon -> SalonScreen(model)
                    Tab.vault -> VaultScreen(model)
                }
            }
            NoticeLine(model, Modifier.align(Alignment.BottomCenter))
        }
        HorizontalDivider(color = p.hairline, thickness = 0.5.dp)
        Row(
            Modifier.fillMaxWidth().background(p.background).navigationBarsPadding().padding(horizontal = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // With large text the tabs keep their whole names and the button takes what is left, on two lines if it must.
            val large = LocalDensity.current.fontScale > 1.3f
            val side = if (large) Modifier.widthIn(min = 56.dp) else Modifier.weight(1f)
            val middle = if (large) Modifier.weight(1f).wrapContentWidth() else Modifier
            TabItem(tr("Salon"), AurumIcons.salon, model.tab == Tab.salon, side) { model.tab = Tab.salon }
            NewPhotoButton(middle.padding(horizontal = if (large) 4.dp else 0.dp, vertical = 6.dp)) { model.startCreating() }
            TabItem(tr("Vault"), AurumIcons.vault, model.tab == Tab.vault, side) { model.tab = Tab.vault }
        }
    }
    ShellPage(model.openPrint, onBack = { model.openPrint = null }) { print ->
        val drafts by model.container.drafts.drafts.collectAsState()
        val videoDrafts by model.container.videoDrafts.drafts.collectAsState()
        val atelierDrafts by model.container.atelierDrafts.drafts.collectAsState()
        val edit = print.record.documentID
        PrintScreen(model, print, canEdit = edit !in model.hidden && (drafts.any { it.id == edit } || videoDrafts.any { it.id == edit } || atelierDrafts.any { it.id == edit }))
    }
    ShellPage(model.openMonth, onBack = model::closeMonth) { month ->
        val prints = model.visiblePrints()
        val sheet = remember(prints, month) { MonthlySheet.of(prints.map { it.record }, month, ZoneId.systemDefault()) }
        if (sheet != null) MonthlySheetScreen(sheet, prints, onClose = model::closeMonth)
    }
    ShellPage(if (model.isHelpOpen) Unit else null, onBack = { model.isHelpOpen = false }) {
        MembershipHelpScreen(model.container, onClose = { model.isHelpOpen = false })
    }
    model.recovery?.let { RecoveryDialog(model, it.missingCount) }
}

@Composable
private fun RecoveryDialog(model: AppViewModel, count: Int?) {
    val p = LocalPalette.current
    val title = when (count) {
        null -> tr("This draft can't be opened right now")
        1 -> tr("1 item is unavailable")
        else -> tr("%lld items are unavailable", count)
    }
    val message = if (count == null) tr("Your draft is unchanged. Try again when the media is available.")
        else tr("You can open a copy with the available items. Your original draft will stay unchanged.")
    AlertDialog(
        onDismissRequest = model::dismissRecovery,
        containerColor = p.surface,
        title = { Text(title, style = AurumType.headline, color = p.textPrimary) },
        text = { Text(message, style = AurumType.body, color = p.textSecondary) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                if (count != null) TextAction(tr("Open a copy"), model::acceptRecovery)
                TextAction(tr("Try again"), model::retryRecovery)
                TextAction(tr("Cancel"), model::dismissRecovery)
            }
        },
    )
}

/** Quiet lines for links and errors, and for things that can be taken back. They leave by themselves or with a tap. */
@Composable
fun NoticeLine(model: AppViewModel, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Column(modifier.padding(Spacing.m), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        PassingLine(model.notice, 4000, onGone = { model.notice = null }) { notice ->
            Text(notice, style = AurumType.body, color = p.textPrimary, modifier = Modifier.clickable { model.notice = null }.padding(Spacing.m))
        }
        PassingLine(model.offer, 8000, onGone = { model.offer = null }) { offer ->
            LineWithAction(offer.text, offer.action) {
                model.offer = null
                offer.onAction()
            }
        }
        UndoLine(model)
    }
}

/** What was just deleted, with the way back. It waits while the app is in the background or something lies over the tabs. */
@Composable
private fun UndoLine(model: AppViewModel) {
    val covered = model.recovery != null || model.openPrint != null || model.openMonth != null || model.isHelpOpen
    PassingLine(model.undoable.ifEmpty { null }, 8000, onGone = model::finishRemoving, waits = covered) { removals ->
        val text = remember(removals) { model.removedText(removals) }
        LineWithAction(text, tr("Undo"), model::undoRemoving)
    }
}

@Composable
private fun LineWithAction(text: String, action: String, onAction: () -> Unit) {
    Row(Modifier.padding(start = Spacing.m, end = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = AurumType.body, color = LocalPalette.current.textPrimary, modifier = Modifier.weight(1f, fill = false).padding(end = Spacing.xs, top = 12.dp, bottom = 12.dp))
        TextAction(action, onAction)
    }
}

/** Shows [content] for [millis], longer when the phone's accessibility settings ask for it. It keeps its last content while it leaves. */
@Composable
private fun <T : Any> PassingLine(content: T?, millis: Long, onGone: () -> Unit, waits: Boolean = false, line: @Composable (T) -> Unit) {
    val p = LocalPalette.current
    val accessibility = LocalAccessibilityManager.current
    var last by remember { mutableStateOf(content) }
    if (content != null) {
        last = content
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(content, waits) {
            if (waits) return@LaunchedEffect
            // Its time starts again when the user comes back to the app.
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                delay(accessibility?.calculateRecommendedTimeoutMillis(millis, containsText = true, containsControls = true) ?: millis)
                onGone()
            }
        }
    }
    AnimatedVisibility(content != null, enter = aurumRiseIn(), exit = aurumRiseOut()) {
        Box(Modifier.clip(RoundedCornerShape(12.dp)).background(p.surfaceRaised).semantics { liveRegion = LiveRegionMode.Polite }) { last?.let { line(it) } }
    }
}

/** A page laid over the tabs while [content] is set. It keeps its last content while it leaves. */
@Composable
private fun <T : Any> ShellPage(content: T?, onBack: () -> Unit, page: @Composable (T) -> Unit) {
    val reduce = LocalReduceMotion.current
    var last by remember { mutableStateOf(content) }
    if (content != null) last = content
    BackHandler(enabled = content != null, onBack = onBack)
    AnimatedVisibility(
        content != null,
        enter = if (reduce) fadeIn(tween(200)) else fadeIn(tween(420, easing = Curves.glide)),
        exit = fadeOut(tween(if (reduce) 200 else 320)),
    ) { last?.let { page(it) } }
}

/** The way into every edit: one tap from anywhere to the photo picker. */
@Composable
private fun NewPhotoButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val hint = tr("Pick a photo to edit")
    Row(
        modifier
            .heightIn(min = 48.dp)
            .pressClickable(onClickLabel = hint, scale = 0.96f, onClick = onClick)
            .clip(RoundedCornerShape(24.dp))
            .background(p.accent)
            .padding(start = 16.dp, end = 20.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(AurumIcons.plus, contentDescription = null, tint = p.onAccent, modifier = Modifier.size(20.dp))
        Text(tr("New photo"), style = AurumType.headline, color = p.onAccent, maxLines = 2)
    }
}

@Composable
private fun TabItem(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, isSelected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val color by animateColorAsState(if (isSelected) p.accent else p.textTertiary, motion(), label = "tab")
    val lift by animateFloatAsState(if (isSelected) 1.08f else 1f, motion(), label = "tabLift")
    Column(
        modifier
            .heightIn(min = 56.dp)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { selected = isSelected }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp).graphicsLayer { scaleX = lift; scaleY = lift })
        Text(title, style = AurumType.caption, color = color, maxLines = 1, softWrap = false)
    }
}
