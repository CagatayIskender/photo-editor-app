package com.aurum.app.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aurum.app.data.PrintSummary
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.ui.AppViewModel
import com.aurum.app.ui.VaultSection
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.GoldButton
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.captionShade
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.common.rememberTickingListState
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.app.ui.video.VideoIcons
import com.aurum.app.ui.video.timecode
import com.aurum.core.MonthlySheet
import com.aurum.core.PrintRecord

/** What a print is called: its look, or what kind of picture it is. */
@Composable
fun printTitle(model: AppViewModel, record: PrintRecord): String =
    record.lookID?.let { model.container.catalog.look(it)?.name } ?: when (record.kind) {
        PrintRecord.COLLAGE -> tr("Collage")
        PrintRecord.CAROUSEL -> tr("Carousel")
        PrintRecord.VIDEO -> tr("Video")
        else -> tr("Untitled edit")
    }

/** What an unfinished edit is called. Template names are translated; look names are the same everywhere. */
@Composable
fun workTitle(work: UnfinishedWork): String = when (work.kind) {
    WorkKind.photo -> work.title ?: tr("Untitled edit")
    WorkKind.video -> work.title?.let { trDynamic(it) } ?: tr("Video")
    WorkKind.collage -> tr("Collage")
    WorkKind.carousel -> tr("Carousel")
    WorkKind.depthMotion -> tr("3D Motion")
}

/** A video's length on its picture. */
@Composable
fun DurationMark(seconds: Double, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(
        modifier.clip(CircleShape).background(p.background.copy(alpha = 0.66f)).padding(start = 6.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(VideoIcons.play, null, tint = p.textPrimary, modifier = Modifier.size(11.dp))
        Text(timecode(seconds), style = AurumType.caption, color = p.textPrimary, maxLines = 1)
    }
}

/** The edit the user left, large, with one way back into it. */
@Composable
fun ContinueHero(model: AppViewModel, work: UnfinishedWork, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val title = workTitle(work)
    // Drafts saved by earlier versions are too small for this size.
    LaunchedEffect(work.id) { if (work.kind == WorkKind.photo) model.container.drafts.sharpen(work.id) }
    Box(
        modifier.fillMaxWidth().heightIn(min = 360.dp).clip(RoundedCornerShape(18.dp))
            .pressClickable(onClickLabel = tr("Continue"), scale = 0.985f) { model.open(work) },
    ) {
        StoredPicture(work.thumbnail, 720, null, Modifier.matchParentSize().settling(), version = work.pictureMadeAt)
        WordsAndAction(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().captionShade(p.background).padding(20.dp), Alignment.Bottom,
            action = { GoldButton(tr("Continue"), onClick = { model.open(work) }, compact = true) },
        ) { words ->
            Column(words, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val left = when (work.kind) {
                    WorkKind.photo -> tr("The frame you left")
                    WorkKind.video -> tr("The video you left")
                    else -> tr("The work you left")
                }
                Text(left, style = AurumType.body, color = p.textPrimary)
                Text(title, style = AurumType.display, color = p.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            }
        }
        work.duration?.let { DurationMark(it, Modifier.align(Alignment.TopStart).padding(Spacing.s)) }
    }
}

/** With nothing unfinished, the newest print stands here on its paper. */
@Composable
fun LatestPrint(model: AppViewModel, print: PrintSummary, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val look = print.record.lookID?.let { model.container.catalog.look(it) }
    val title = printTitle(model, print.record)
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(p.textPrimary).padding(10.dp)) {
        val shape = print.record.photoRatio.coerceIn(1f, 1.6f)
        StoredPicture(
            print.thumbnail, 720, tr("Print, %@", title),
            Modifier.fillMaxWidth().aspectRatio(shape).pressClickable(scale = 0.99f) { model.openPrint = print },
            window = print.record.window,
        )
        WordsAndAction(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 14.dp, bottom = 8.dp), Alignment.CenterVertically,
            action = { if (look != null) GoldButton(tr("Use it again"), onClick = { model.startCreating(look.id) }, compact = true) },
        ) { words ->
            Column(words) {
                Text(tr("Your latest print"), style = AurumType.caption, color = onPaperQuiet)
                Text(title, style = AurumType.title, color = p.onAccent, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            }
        }
    }
}

/** Words with their button beside them, or below them once large text would squeeze them. */
@Composable
private fun WordsAndAction(modifier: Modifier, alignment: Alignment.Vertical, action: @Composable () -> Unit, words: @Composable (Modifier) -> Unit) {
    if (LocalDensity.current.fontScale > 1.3f) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            words(Modifier)
            action()
        }
    } else {
        Row(modifier, verticalAlignment = alignment, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            words(Modifier.weight(1f))
            action()
        }
    }
}

/** Bronze that stays readable on the ivory print. */
private val onPaperQuiet = Color(0xFF7A5C22)

@Composable
fun RecentPrints(model: AppViewModel, prints: List<PrintSummary>) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    ShelfHeader(tr("Recent prints")) { model.showVault(VaultSection.prints) }
    LazyRow(state = rememberTickingListState(), contentPadding = PaddingValues(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        items(prints, key = { it.record.id }) { PrintTile(model, it, Modifier.width(82.dp)) }
    }
}

/** The rest of the unfinished edits, for someone who has not printed yet. */
@Composable
fun AlsoWaiting(model: AppViewModel, work: List<UnfinishedWork>) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    ShelfHeader(tr("Also waiting")) { model.showVault(VaultSection.drafts) }
    LazyRow(state = rememberTickingListState(), contentPadding = PaddingValues(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        items(work, key = { it.id }) { DraftTile(it, Modifier.width(104.dp).pressClickable { model.open(it) }) }
    }
}

@Composable
private fun ShelfHeader(title: String, onVault: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(start = Spacing.m, end = 6.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = AurumType.title, color = p.textPrimary, modifier = Modifier.weight(1f).semantics { heading() })
        TextAction(tr("Vault"), onClick = onVault)
    }
}

/** A finished print, square-cornered like paper. */
@Composable
fun PrintTile(model: AppViewModel, print: PrintSummary, modifier: Modifier = Modifier) {
    StoredPicture(print.thumbnail, 240, tr("Print, %@", printTitle(model, print.record)), modifier.aspectRatio(0.8f).pressClickable { model.openPrint = print }, window = print.record.window)
}

/** An unfinished edit's picture and title. */
@Composable
fun DraftTile(work: UnfinishedWork, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val title = workTitle(work)
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            StoredPicture(work.thumbnail, 320, tr("Draft, %@", title), Modifier.fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(10.dp)), version = work.pictureMadeAt)
            work.duration?.let { DurationMark(it, Modifier.align(Alignment.BottomStart).padding(6.dp)) }
        }
        Text(title, style = AurumType.caption, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Offers the month's print once the month is over, until it has been opened. */
@Composable
fun MonthCard(sheet: MonthlySheet, prints: List<PrintSummary>, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val p = LocalPalette.current
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.surface).pressClickable(scale = 0.985f, onClick = onOpen).padding(Spacing.m),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        MonthlySheetPicture(sheet, prints, Modifier.width(92.dp).graphicsLayer { rotationZ = -3f })
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("Your %@ print is ready", monthName(sheet.month)), style = AurumType.title, color = p.textPrimary)
            Text(sheetLine(sheet), style = AurumType.body, color = p.textSecondary)
            Text(tr("See it and share it"), style = AurumType.headline, color = p.accent, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** Arrives a little close and eases back to rest. */
@Composable
private fun Modifier.settling(): Modifier {
    val reduce = LocalReduceMotion.current
    val closeness = remember { Animatable(if (reduce) 1f else 1.1f) }
    LaunchedEffect(Unit) { closeness.animateTo(1f, tween(3200, easing = Curves.settle)) }
    return graphicsLayer { scaleX = closeness.value; scaleY = closeness.value }
}
