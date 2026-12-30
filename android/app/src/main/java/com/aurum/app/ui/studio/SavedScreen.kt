package com.aurum.app.ui.studio

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.aurum.app.l10n.tr
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.DevelopingImage
import com.aurum.app.ui.common.DrawnCheckmark
import com.aurum.app.ui.common.GoldButton
import com.aurum.app.ui.common.GoldProgressRing
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.OutlineButton
import com.aurum.app.ui.common.PrintCard
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.common.filmBase
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.PrintFinish
import com.aurum.core.Roll
import java.util.UUID

private val frameWidth = 96.dp
private val frameHeight = 120.dp
private val stripEdge = 20.dp
private val frameGap = 5.dp

/**
 * After a save: the fresh print, and the offer to give the rest of the roll
 * the same look. New prints come out of the slot one after another.
 */
@Composable
fun SavedScreen(export: ExportSession, saved: ExportSession.State.Saved, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val container = export.studio.container
    val roll = saved.roll
    val firstPrint = remember(saved) { RollSession.Print(UUID.randomUUID(), saved.print.thumbnail.asImageBitmap(), saved.print.window) }
    val entitlement by container.membership.entitlement.collectAsState()
    val limited = remember(entitlement) { Roll.limit(entitlement) != null }

    val room = roll.room()
    val many = rememberLauncherForActivityResult(
        // The contract needs a maximum above one; a single photo has its own picker.
        remember(room) { if (room == null) ActivityResultContracts.PickMultipleVisualMedia() else ActivityResultContracts.PickMultipleVisualMedia(room.coerceAtLeast(2)) },
    ) { roll.add(it) }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { roll.add(listOf(it)) } }
    val choose = {
        val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        if (room == 1) one.launch(request) else many.launch(request)
    }

    DisposableEffect(roll.isPrinting) {
        view.keepScreenOn = roll.isPrinting
        onDispose { view.keepScreenOn = false }
    }

    val chosen = roll.count(RollFrame.Status.chosen)
    val printed = roll.count(RollFrame.Status.printed)
    val failed = roll.count(RollFrame.Status.failed)
    val isFinished = !roll.isPrinting && chosen == 0 && printed + failed > 0

    BoxWithConstraints(Modifier.fillMaxSize().background(p.background).safeDrawingPadding()) {
        // What the words, the strip and the buttons leave free.
        val stageHeight = (maxHeight - 510.dp).coerceIn(150.dp, 460.dp)
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = Spacing.xs, end = Spacing.l), verticalAlignment = Alignment.CenterVertically) {
                IconAction(AurumIcons.close, tr("Close"), onDismiss, Modifier.alpha(if (roll.isPrinting) 0f else 1f), enabled = !roll.isPrinting)
                Spacer(Modifier.weight(1f))
                DrawnCheckmark(18.dp)
                Spacer(Modifier.width(Spacing.xs))
                Text(tr("Saved to Photos"), style = AurumType.body, color = p.textSecondary, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                PrintStage(roll.latest ?: firstPrint, Modifier.fillMaxWidth().height(stageHeight).padding(horizontal = Spacing.l))
                if (roll.canContinue) {
                    RollHeader(export, roll, isFinished, chosen, printed, failed, Modifier.padding(horizontal = Spacing.l).padding(top = Spacing.l, bottom = Spacing.m))
                    RollStrip(roll, showsPlus = !roll.isPrinting && room != 0, emptySlots = if (roll.frames.isEmpty()) room ?: 4 else 0, onAdd = choose)
                    if (limited && !roll.isPrinting) {
                        TextAction(
                            tr("%lld frames free, no limit with membership", Roll.FREE_FRAMES),
                            { export.paywall = ExportSession.Paywall.roll }, Modifier.padding(horizontal = Spacing.l - 10.dp).padding(top = 4.dp), maxLines = 2,
                        )
                    }
                }
            }
            Column(Modifier.padding(horizontal = Spacing.l).padding(top = Spacing.s, bottom = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                val shareTitle = tr("Share")
                when {
                    roll.isPrinting -> OutlineButton(if (roll.isStopping) tr("Finishing this frame…") else tr("Stop"), roll::stop, Modifier.fillMaxWidth())
                    else -> {
                        when {
                            !roll.canContinue -> GoldButton(tr("Done"), onClick = onDismiss)
                            isFinished && failed > 0 -> GoldButton(tr("Try again"), onClick = roll::retryFailed)
                            isFinished -> GoldButton(tr("Done"), onClick = onDismiss)
                            roll.frames.isEmpty() -> GoldButton(tr("Choose photos"), onClick = choose, sheen = true)
                            else -> GoldButton(tr("Print %lld", chosen), onClick = roll::print, enabled = chosen > 0, sheen = true)
                        }
                        OutlineButton(shareTitle, { context.share(listOf(saved.print.uri) + roll.frames.mapNotNull { it.saved }, shareTitle) }, Modifier.fillMaxWidth(), icon = AurumIcons.share)
                    }
                }
            }
        }
    }
}

/** The newest print slides out of the slot over the one before it, which fades away. */
@Composable
private fun PrintStage(print: RollSession.Print, modifier: Modifier) {
    val reduce = LocalReduceMotion.current
    val shown = remember { arrayOf<RollSession.Print?>(null, null) }
    if (shown[1]?.id != print.id) {
        shown[0] = shown[1]
        shown[1] = print
    }
    BoxWithConstraints(modifier, contentAlignment = Alignment.TopCenter) {
        shown[0]?.let { before ->
            key(before.id) {
                val leave = remember { Animatable(if (reduce) 0f else 1f) }
                LaunchedEffect(Unit) { leave.animateTo(0f, tween(Curves.settleMillis, delayMillis = 350, easing = Curves.settle)) }
                PrintCard(
                    before.picture, Modifier.padding(top = 6.dp).graphicsLayer { alpha = leave.value },
                    maxWidth = maxWidth, maxHeight = maxHeight - 6.dp, border = 7.dp, window = before.window,
                )
            }
        }
        key(print.id) { FreshPrint(print.picture, Modifier.fillMaxSize(), print.window) }
    }
}

@Composable
private fun RollHeader(export: ExportSession, roll: RollSession, isFinished: Boolean, chosen: Int, printed: Int, failed: Int, modifier: Modifier) {
    val p = LocalPalette.current
    val look = remember(roll) { roll.document.lookApplications.lastOrNull()?.let { export.studio.catalog.look(it.lookID)?.name } }
    val title = when {
        roll.isPrinting -> tr("Printing %lld of %lld", (roll.done + 1).coerceAtMost(roll.total), roll.total)
        isFinished && printed > 0 -> tr("%lld more saved to Photos", printed)
        isFinished -> tr("Those photos couldn't be printed")
        chosen > 0 -> tr("%lld more in the same look", chosen)
        else -> tr("Carry on in the same look")
    }
    val detail = when {
        roll.isPrinting -> tr("Finished prints are already in Photos.")
        failed > 0 -> tr("%lld couldn't be opened or saved. The others are safe.", failed)
        isFinished -> tr("They are all in the AURUM album.")
        look != null && roll.finishing.finish != PrintFinish.plain -> tr("Choose the rest of the roll and it all turns %@, in the same finish.", look)
        look != null -> tr("Choose the rest of the roll and it all turns %@.", look)
        else -> tr("Choose the rest of the roll and it all gets the same settings.")
    }
    Column(modifier.aurumEntrance(2).semantics(mergeDescendants = true) { heading(); liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = AurumType.title, color = p.textPrimary)
        Text(detail, style = AurumType.body, color = p.textSecondary)
    }
}

/** The roll on its film: chosen frames, the one being printed, and room for more. */
@Composable
private fun RollStrip(roll: RollSession, showsPlus: Boolean, emptySlots: Int, onAdd: () -> Unit) {
    val p = LocalPalette.current
    val state = rememberLazyListState()
    val pitch = with(LocalDensity.current) { (frameWidth + frameGap * 2).toPx() }
    val printing = roll.frames.indexOfFirst { it.status == RollFrame.Status.printing }
    LaunchedEffect(printing) { if (printing > 0) state.animateScrollToItem(printing - 1) }
    LazyRow(
        state = state,
        contentPadding = PaddingValues(horizontal = Spacing.l - frameGap),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .aurumEntrance(3)
            .fillMaxWidth()
            .height(frameHeight + stripEdge * 2)
            .filmBase(p.background, stripEdge) { state.firstVisibleItemIndex * pitch + state.firstVisibleItemScrollOffset },
    ) {
        itemsIndexed(roll.frames, key = { _, frame -> frame.id }) { index, frame ->
            RollFrameView(frame, index + 1, enabled = !roll.isPrinting) { roll.toggle(frame) }
        }
        if (showsPlus) {
            items(maxOf(1, emptySlots)) { index ->
                val label = tr("Choose photos")
                Box(
                    Modifier
                        .padding(horizontal = frameGap)
                        .size(frameWidth, frameHeight)
                        .pressClickable(onClick = onAdd)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.Black.copy(alpha = 0.35f))
                        .border(1.dp, p.accent.copy(alpha = if (index == 0) 0.7f else 0.22f), RoundedCornerShape(3.dp))
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AurumIcons.plus, null, tint = p.accent.copy(alpha = if (index == 0) 1f else 0.35f), modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}

@Composable
private fun RollFrameView(frame: RollFrame, number: Int, enabled: Boolean, onToggle: () -> Unit) {
    val p = LocalPalette.current
    val status = frame.status
    val fade by animateFloatAsState(
        when (status) {
            RollFrame.Status.skipped, RollFrame.Status.failed -> 0.35f
            RollFrame.Status.waiting -> 0.6f
            else -> 1f
        },
        motion(), label = "frameFade",
    )
    val ring by animateColorAsState(if (status == RollFrame.Status.printing) p.accent else Color.Transparent, motion(), label = "frameRing")
    val label = tr("Frame %lld", number)
    val spoken = when (status) {
        RollFrame.Status.chosen -> tr("Selected")
        RollFrame.Status.skipped -> tr("Not selected")
        RollFrame.Status.waiting -> tr("Waiting")
        RollFrame.Status.printing -> tr("Printing")
        RollFrame.Status.printed -> tr("Saved to Photos")
        RollFrame.Status.failed -> tr("Not saved")
    }
    val canToggle = enabled && (status == RollFrame.Status.chosen || status == RollFrame.Status.skipped)
    Box(
        Modifier
            .padding(horizontal = frameGap)
            .size(frameWidth, frameHeight)
            .pressClickable(role = Role.Checkbox, enabled = canToggle, onClick = onToggle)
            .clip(RoundedCornerShape(3.dp))
            .background(Color.Black.copy(alpha = 0.35f))
            .border(1.5.dp, ring, RoundedCornerShape(3.dp))
            .semantics { contentDescription = label; stateDescription = spoken },
    ) {
        if (frame.isUnreadable) Icon(AurumIcons.photo, null, tint = p.textTertiary, modifier = Modifier.align(Alignment.Center).size(24.dp))
        frame.picture?.let { DevelopingImage(it, Modifier.fillMaxWidth().fillMaxHeight().alpha(fade)) }
        Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp), contentAlignment = Alignment.Center) {
            when (status) {
                RollFrame.Status.chosen, RollFrame.Status.printed -> Box(Modifier.size(20.dp).background(p.accent, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(AurumIcons.check, null, tint = p.onAccent, modifier = Modifier.size(13.dp))
                }
                RollFrame.Status.skipped -> Box(Modifier.size(20.dp).border(1.5.dp, p.accent, CircleShape))
                RollFrame.Status.printing -> GoldProgressRing(null, 22.dp)
                RollFrame.Status.failed -> Box(Modifier.size(20.dp).background(p.textPrimary, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(AurumIcons.close, null, tint = p.background, modifier = Modifier.size(12.dp))
                }
                RollFrame.Status.waiting -> Unit
            }
        }
    }
}

/** Opens the share sheet with one or several saved photos. */
private fun Context.share(uris: List<Uri>, title: String) {
    val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    send.type = "image/jpeg"
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(send, title))
}
