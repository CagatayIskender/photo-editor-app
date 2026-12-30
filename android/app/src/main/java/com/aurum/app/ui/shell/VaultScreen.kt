package com.aurum.app.ui.shell

import android.content.Intent
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aurum.app.data.PrintSummary
import com.aurum.app.l10n.tr
import com.aurum.app.ui.AppViewModel
import com.aurum.app.ui.VaultSection
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Chip
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.QuietState
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.common.rememberTickingScrollState
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.MonthlySheet
import com.aurum.core.OperationKind
import com.aurum.core.PrintRecord
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** The user's own things: finished prints by month, edits still waiting, and presets to reuse or share. */
@Composable
fun VaultScreen(model: AppViewModel) {
    val p = LocalPalette.current
    val prints = model.visiblePrints()
    val unfinished = model.visibleWork()
    // Someone who has printed nothing yet starts at the edits they left.
    val section = model.vaultSection ?: if (prints.isEmpty() && unfinished.isNotEmpty()) VaultSection.drafts else VaultSection.prints

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = Spacing.m, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Vault"), style = AurumType.title, color = p.textPrimary, modifier = Modifier.weight(1f).semantics { heading() })
                TextAction(tr("Membership and help"), { model.isHelpOpen = true }, color = p.textSecondary)
            }
            // Scrolls when large text makes the three names wider than the screen.
            Row(Modifier.horizontalScroll(rememberTickingScrollState()).padding(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Chip(tr("Prints"), section == VaultSection.prints, { model.vaultSection = VaultSection.prints })
                Chip(tr("Drafts"), section == VaultSection.drafts, { model.vaultSection = VaultSection.drafts })
                Chip(tr("Presets"), section == VaultSection.presets, { model.vaultSection = VaultSection.presets })
            }
        }
        Crossfade(section, animationSpec = motion(260), label = "vault") { shown ->
            when (shown) {
                VaultSection.prints -> Prints(model, prints)
                VaultSection.drafts -> Drafts(model, unfinished)
                VaultSection.presets -> Presets(model)
            }
        }
    }
}

/** Every finished print, newest month first. A month that is over carries its nine-frame print. */
@Composable
private fun Prints(model: AppViewModel, prints: List<PrintSummary>) {
    if (prints.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            QuietState(tr("No prints yet"), tr("Photos you save from AURUM are kept here, month by month."))
        }
        return
    }
    val zone = remember { ZoneId.systemDefault() }
    val today = LocalDate.now(model.clock)
    val months = remember(prints) { prints.groupBy { YearMonth.from(it.record.createdAt.atZone(zone)) } }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp),
        contentPadding = PaddingValues(start = Spacing.m, end = Spacing.m, bottom = Spacing.xl),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        for ((month, monthPrints) in months) {
            item(key = "month-$month", span = { GridItemSpan(maxLineSpan) }) {
                val hasSheet = MonthlySheet.isReady(month, today) && monthPrints.any { it.record.kind != PrintRecord.VIDEO }
                MonthHeader(month, monthPrints.size, if (hasSheet) ({ model.showMonth(month) }) else null)
            }
            itemsIndexed(monthPrints, key = { _, it -> it.record.id }) { index, print ->
                PrintTile(model, print, settlingInPlace().fillMaxWidth().aurumEntrance(index))
            }
        }
    }
}

@Composable
private fun MonthHeader(month: YearMonth, count: Int, onSheet: (() -> Unit)?) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(top = Spacing.xs).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }) {
            Text(monthName(month), style = AurumType.title, color = p.textPrimary)
            Text(printCount(count), style = AurumType.caption, color = p.textSecondary)
        }
        if (onSheet != null) TextAction(tr("Month's print"), onClick = onSheet)
    }
}

/** Edits the user left before printing them. */
@Composable
private fun Drafts(model: AppViewModel, work: List<UnfinishedWork>) {
    if (work.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            QuietState(tr("No drafts yet"), tr("Edits you leave unfinished are kept here."))
        }
        return
    }
    val p = LocalPalette.current
    val deleteLabel = tr("Delete draft")
    val delete: (UnfinishedWork) -> Unit = {
        // Stays here when this was the last one, so "Undo" brings it back in sight.
        model.vaultSection = VaultSection.drafts
        model.removeDraft(it.id)
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp),
        contentPadding = PaddingValues(Spacing.m),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        itemsIndexed(work, key = { _, it -> it.id }) { index, draft ->
            Box(settlingInPlace().aurumEntrance(index)) {
                DraftTile(
                    draft,
                    Modifier
                        .fillMaxWidth()
                        .pressClickable { model.open(draft) }
                        .semantics {
                            customActions = listOf(CustomAccessibilityAction(deleteLabel) { delete(draft); true })
                        },
                )
                // A dark disc keeps the bin readable on a bright photo.
                Box(Modifier.align(Alignment.TopEnd), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(30.dp).background(p.background.copy(alpha = 0.6f), CircleShape))
                    IconAction(AurumIcons.trash, deleteLabel, { delete(draft) })
                }
            }
        }
    }
}

@Composable
private fun Presets(model: AppViewModel) {
    val p = LocalPalette.current
    val c = model.container
    val context = LocalContext.current
    val saved by c.presets.presets.collectAsState()
    val presets = saved.filter { it.id !in model.hidden }
    if (presets.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            QuietState(tr("No presets yet"), tr("Save an edit as a preset in the Studio to reuse it on any photo."))
        }
    } else {
        LazyColumn(contentPadding = PaddingValues(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            itemsIndexed(presets, key = { _, it -> it.id }) { index, preset ->
                val looks = preset.operations.mapNotNull { (it.kind as? OperationKind.Look)?.look?.lookID }
                    .mapNotNull { c.catalog.look(it)?.name }
                val shareTitle = tr("Share %@", preset.name)
                val shareText = tr("A preset made in AURUM")
                Row(
                    settlingInPlace().fillMaxWidth().aurumEntrance(index).clip(RoundedCornerShape(14.dp)).background(p.surface).padding(start = Spacing.m),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(vertical = Spacing.s)) {
                        Text(preset.name, style = AurumType.headline, color = p.textPrimary)
                        Text(
                            if (looks.isEmpty()) tr("Adjustments only") else looks.joinToString(" + "),
                            style = AurumType.caption, color = p.textTertiary,
                        )
                    }
                    Box(
                        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
                            .clickable(role = Role.Button, onClickLabel = tr("Use %@ on a photo", preset.name)) { model.usePreset(preset) }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(tr("Use"), style = AurumType.headline, color = p.accent, maxLines = 1) }
                    IconAction(AurumIcons.share, shareTitle, {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "$shareText\n${model.presetLink(preset)}")
                        }
                        context.startActivity(Intent.createChooser(send, shareTitle))
                    })
                    IconAction(AurumIcons.trash, tr("Delete preset"), { model.removePreset(preset.id) })
                }
            }
        }
    }
}

/** The others close the gap when one is deleted, and make room when it comes back. */
@Composable
private fun LazyGridItemScope.settlingInPlace(): Modifier = if (LocalReduceMotion.current) Modifier else Modifier.animateItem(placementSpec = motion(420))

@Composable
private fun LazyItemScope.settlingInPlace(): Modifier = if (LocalReduceMotion.current) Modifier else Modifier.animateItem(placementSpec = motion(420))
