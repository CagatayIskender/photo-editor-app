package com.aurum.app.ui.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aurum.app.data.PrintSummary
import com.aurum.app.imaging.SamplePhoto
import com.aurum.app.imaging.filmCollectionID
import com.aurum.app.imaging.filmLooks
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.ui.AppViewModel
import com.aurum.app.ui.VaultSection
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Chip
import com.aurum.app.ui.common.CrownBadge
import com.aurum.app.ui.common.SectionTitle
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.common.aurumShimmer
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.common.rememberTickingListState
import com.aurum.app.ui.film.FilmReelHero
import com.aurum.app.ui.film.FilmStripSection
import com.aurum.app.ui.film.SampleLookTile
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.Entitlement
import com.aurum.core.MonthlySheet
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * The home tab. For someone with work it opens on that work: the edit they
 * left, then their latest prints. A first visit opens on the film reel. Below
 * come the film looks, the other ways to create, and one shelf that shows a
 * collection at a time. Tapping a look opens the photo picker with that look
 * queued, so the photo opens already wearing it.
 */
@Composable
fun SalonScreen(model: AppViewModel) {
    val c = model.container
    val prints = model.visiblePrints()
    val unfinished = model.visibleWork()
    val film = remember { c.catalog.filmLooks }
    val today = LocalDate.now(model.clock)
    val zone = remember { ZoneId.systemDefault() }
    val offered = remember(prints, today, model.seenMonth) {
        MonthlySheet.offered(today)
            ?.takeIf { month -> model.seenMonth?.let { month > it } ?: true }
            ?.let { MonthlySheet.of(prints.map { print -> print.record }, it, zone) }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        item(key = "header") { SalonHeader(model, prints, today, zone) }
        val current = unfinished.firstOrNull()
        when {
            current != null -> item(key = "continue") {
                ContinueHero(model, current, Modifier.padding(horizontal = Spacing.m).aurumEntrance(0, distance = 28.dp))
            }
            prints.isNotEmpty() -> item(key = "latest") {
                LatestPrint(model, prints.first(), Modifier.padding(horizontal = Spacing.m).aurumEntrance(0, distance = 28.dp))
            }
            else -> item(key = "reel") {
                // The featured collection stands in if a catalogue ever ships without film looks.
                val looks = remember { film.ifEmpty { c.catalog.looks(c.config.salonHeroCollection) }.take(8) }
                Box(Modifier.padding(horizontal = Spacing.m).aurumEntrance(0, distance = 28.dp)) {
                    FilmReelHero(looks, c.gallery) { model.startCreating(it.id) }
                }
            }
        }
        // The hero already shows the newest print when nothing is unfinished.
        val recent = if (current == null) prints.drop(1) else prints
        if (recent.isNotEmpty()) {
            item(key = "prints") { Box(Modifier.aurumEntrance(1)) { RecentPrints(model, recent.take(10)) } }
        } else if (unfinished.size > 1) {
            item(key = "waiting") { Box(Modifier.aurumEntrance(1)) { AlsoWaiting(model, unfinished.drop(1).take(10)) } }
        }
        if (offered != null) {
            item(key = "month") {
                MonthCard(offered, prints, Modifier.padding(horizontal = Spacing.m).aurumEntrance(2)) { model.showMonth(offered.month) }
            }
        }
        if (film.isNotEmpty()) {
            item(key = "strip") { FilmStripSection(film, c.gallery) { model.startCreating(it.id) } }
        }
        item(key = "create") { Box(Modifier.aurumEntrance(0, distance = 36.dp)) { CreateGrid(model) } }
        item(key = "drops") { Box(Modifier.aurumEntrance(0, distance = 36.dp)) { DropsCard(model) } }
        item(key = "collections") { Box(Modifier.aurumEntrance(0, distance = 36.dp)) { CollectionShelf(model) } }
    }
}

@Composable
private fun SalonHeader(model: AppViewModel, prints: List<PrintSummary>, today: LocalDate, zone: ZoneId) {
    val p = LocalPalette.current
    val entitlement by model.container.membership.entitlement.collectAsState()
    val month = YearMonth.from(today)
    val count = remember(prints, month) { prints.count { YearMonth.from(it.record.createdAt.atZone(zone)) == month } }
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.m).padding(top = Spacing.m).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("Salon"), style = AurumType.title, color = p.textPrimary, modifier = Modifier.semantics { heading() })
        if (entitlement == Entitlement.member) {
            Spacer(Modifier.width(10.dp))
            CrownBadge(16.dp)
            Spacer(Modifier.width(4.dp))
            Text(tr("Member"), style = AurumType.label, color = p.accent)
        }
        if (count > 0) {
            Box(
                Modifier.weight(1f).padding(start = Spacing.m).heightIn(min = 48.dp).pressClickable { model.showVault(VaultSection.prints) },
                contentAlignment = Alignment.CenterEnd,
            ) { Text(monthName(month) + " · " + printCount(count), style = AurumType.body, color = p.textSecondary, textAlign = TextAlign.End) }
        }
    }
}

/** Video, templates, the camera and the other ways to make something, in one place. */
@Composable
private fun CreateGrid(model: AppViewModel) {
    val entries = listOf(
        CreateEntry("Video", "Clips and photos", AurumIcons.video, model::startVideo),
        CreateEntry("Templates", "Cut to the beat", AurumIcons.clapper, model::openTemplates),
        CreateEntry("Camera", "Shoot in a look", AurumIcons.camera, model::openCamera),
        CreateEntry("Collage", "Photos, composed", AurumIcons.collage, model::openCollage),
        CreateEntry("Carousel", "One photo, many panels", AurumIcons.panels, model::openCarousel),
        CreateEntry("3D Motion", "Depth for a still", AurumIcons.cube, model::openDepthMotion),
    )
    Column(Modifier.padding(horizontal = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        SectionTitle(tr("Create"))
        val titles = entries.map { tr(it.title) }
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        BoxWithConstraints {
            // Fewer beside each other when large text would break a name in the middle of a word.
            val columns = remember(titles, density, maxWidth) {
                val word = with(density) { titles.flatMap { it.split(' ') }.maxOf { measurer.measure(it, tileTitle).size.width }.toDp() }
                (3 downTo 2).firstOrNull { (maxWidth - Spacing.s * (it - 1)) / it >= word + TILE_PADDING * 2 + 1.dp } ?: 1
            }
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                entries.zip(titles).chunked(columns).forEach { row ->
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        row.forEach { (entry, title) -> CreateTile(entry.icon, title, tr(entry.subtitle), Modifier.weight(1f).fillMaxHeight(), entry.open) }
                    }
                }
            }
        }
    }
}

private val tileTitle = AurumType.headline.copy(fontSize = 15.sp)
private val TILE_PADDING = 10.dp

private class CreateEntry(val title: String, val subtitle: String, val icon: ImageVector, val open: () -> Unit)

/** One shelf for every collection: the names on top, the chosen one's looks below. */
@Composable
private fun CollectionShelf(model: AppViewModel) {
    val p = LocalPalette.current
    val c = model.container
    val collections = remember {
        val vibes = c.prefs.vibes
        val chosen = vibes.mapNotNull { id -> c.catalog.collections.firstOrNull { it.id == id } }
        // The film looks are left out: the film strip shows them all.
        (chosen + c.catalog.collections.filter { it.id !in vibes }).filter { it.id != c.catalog.filmCollectionID }
    }
    if (collections.isEmpty()) return
    var selected by rememberSaveable { mutableStateOf(collections.first().id) }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        SectionTitle(tr("Collections"), Modifier.padding(horizontal = Spacing.m))
        LazyRow(state = rememberTickingListState(), contentPadding = PaddingValues(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            items(collections, key = { it.id }) { Chip(trDynamic(it.name), it.id == selected, { selected = it.id }) }
        }
        val fade = motion<Float>()
        AnimatedContent(selected, transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) }, label = "shelf") { id ->
            val position = collections.indexOfFirst { it.id == id }.coerceAtLeast(0)
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(
                    trDynamic(collections[position].tagline), style = AurumType.caption, color = p.textTertiary,
                    modifier = Modifier.padding(horizontal = Spacing.m),
                )
                val hint = tr("Pick a photo to edit with this look")
                LazyRow(state = rememberTickingListState(), contentPadding = PaddingValues(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    items(c.catalog.looks(id), key = { it.id }) { look ->
                        SampleLookTile(
                            c.gallery, SamplePhoto.at(position), look,
                            modifier = Modifier.pressClickable(onClickLabel = hint) { model.startCreating(look.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CreateTile(icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(p.surface)
            .border(1.dp, p.hairline, RoundedCornerShape(14.dp))
            .pressClickable(onClick = onClick)
            .padding(horizontal = TILE_PADDING, vertical = Spacing.s),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = p.accent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(4.dp))
        Text(title, style = tileTitle, color = p.textPrimary)
        Text(subtitle, style = AurumType.caption, color = p.textTertiary)
    }
}

/** The drop now showing, if any. */
@Composable
private fun DropsCard(model: AppViewModel) {
    val p = LocalPalette.current
    val zone = remember { ZoneId.systemDefault() }
    val active = remember { model.container.drops.active(Instant.now()).firstOrNull() } ?: return
    val until = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(zone).format(active.endsAt)
    Column(
        Modifier
            .padding(horizontal = Spacing.m)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(p.surface)
            .border(1.dp, p.hairline, RoundedCornerShape(14.dp))
            .aurumShimmer(intensity = 0.1f)
            .pressClickable(scale = 0.985f) { model.startCreating(active.lookIDs.firstOrNull()) }
            .padding(Spacing.m),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(tr("NOW SHOWING"), style = AurumType.label, color = p.accent)
        Text(trDynamic(active.title), style = AurumType.editorial, color = p.textPrimary)
        val looks = active.lookIDs.size
        val parts = listOfNotNull(
            tr("Until %@", until),
            when { looks == 1 -> tr("1 look"); looks > 1 -> tr("%lld looks", looks); else -> null },
        )
        Text(parts.joinToString(" · "), style = AurumType.caption, color = p.textTertiary)
    }
}
