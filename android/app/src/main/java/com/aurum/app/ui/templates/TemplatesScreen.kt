package com.aurum.app.ui.templates

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.ui.AppViewModel
import com.aurum.app.ui.Screen
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.BusyVeil
import com.aurum.app.ui.common.CrownBadge
import com.aurum.app.ui.common.FlowHeader
import com.aurum.app.ui.common.GoldButton
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.common.aurumSheetIn
import com.aurum.app.ui.common.aurumSheetOut
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.paywall.PaywallScreen
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing
import com.aurum.app.ui.video.selectionNotice
import com.aurum.app.ui.video.timecode
import com.aurum.app.video.MediaProbe
import com.aurum.app.video.VideoContent
import com.aurum.core.BeatGrid
import com.aurum.core.Entitlement
import com.aurum.core.MusicSelection
import com.aurum.core.MusicSource
import com.aurum.core.Seconds
import com.aurum.core.TemplateBuilder
import com.aurum.core.TemplateDefinition
import com.aurum.core.Tier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One-tap video templates (iOS `TemplatesView`). Pick one, pick its photos
 * and clips, and the edit is built on the beat and opened in the editor.
 */
@Composable
fun TemplatesScreen(model: AppViewModel) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val content = remember { VideoContent.get(context) }
    val catalog = model.container.catalog
    val templates = content.templates
    var chosenID by rememberSaveable { mutableStateOf<String?>(null) }
    val chosen = templates.firstOrNull { it.id == chosenID }
    var pickRequest by remember { mutableStateOf(0) }
    var building by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val clock = rememberPreviewClock()

    val entitlement by model.container.membership.entitlement.collectAsState()
    /** A members' template a free user has opened, until they choose how to go on. */
    var offered by remember { mutableStateOf<TemplateDefinition?>(null) }
    var showsMembership by remember { mutableStateOf(false) }

    BackHandler {
        when {
            showsMembership -> showsMembership = false
            offered != null -> offered = null
            else -> model.closeFlow()
        }
    }

    /** The template's default track, if it ships with the app. */
    fun music(template: TemplateDefinition): MusicSelection? {
        val id = template.musicTrackID ?: return null
        val track = content.music.firstOrNull { it.id == id } ?: return null
        return MusicSelection(MusicSource.Library(track.id), track.title, beats = track.beats)
    }

    fun build(uris: List<Uri>) {
        val template = chosen ?: return
        if (uris.isEmpty()) return
        building = true
        scope.launch {
            val picked = withContext(Dispatchers.IO) { MediaProbe.probeAll(context, uris) }
            building = false
            if (model.screen != Screen.Templates) return@launch
            val notice = context.selectionNotice(picked)
            if (picked.unreadable) {
                failure = notice
                return@launch
            }
            val project = runCatching { TemplateBuilder.build(template, picked.items.map { it.templateMedia }, music(template)) }
                .getOrElse {
                    failure = context.tr("Try again")
                    return@launch
                }
            model.openVideo(project, notice)
        }
    }

    // The system picker caps the selection at the template's slot count. Fewer is fine: the builder reuses them in order.
    val maxItems = (chosen?.mediaCount ?: 2).coerceAtLeast(2)
    val many = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(maxItems)) { build(it) }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> build(listOfNotNull(uri)) }
    // Launched after recomposition, so the multiple picker carries this template's limit.
    LaunchedEffect(pickRequest) {
        val template = chosen ?: return@LaunchedEffect
        if (pickRequest == 0) return@LaunchedEffect
        val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
        if (template.mediaCount <= 1) one.launch(request) else many.launch(request)
    }

    fun pickMedia(template: TemplateDefinition) {
        offered = null
        chosenID = template.id
        pickRequest++
    }

    Box(Modifier.fillMaxSize().background(p.background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            FlowHeader(tr("Templates"), onClose = model::closeFlow)
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 160.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(Spacing.m),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        tr("Choose a template, add your photos and clips, and AURUM cuts them to the beat."),
                        style = AurumType.body, color = p.textSecondary, modifier = Modifier.aurumEntrance(0, distance = 8.dp).padding(bottom = Spacing.xs),
                    )
                }
                if (templates.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(Modifier.fillMaxWidth().padding(Spacing.xl), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            Icon(AurumIcons.sparkle, null, tint = p.textTertiary, modifier = Modifier.size(28.dp))
                            Text(tr("No templates yet."), style = AurumType.body, color = p.textTertiary)
                        }
                    }
                }
                itemsIndexed(templates, key = { _, t -> t.id }) { index, template ->
                    val swatch = template.lookID?.let { catalog.look(it)?.swatch }.orEmpty()
                    TemplateCard(
                        template,
                        preview = { TemplatePreviewPicture(template, model.container.gallery, previewPhotos(index), swatch, clock, it) },
                        Modifier.aurumEntrance(index + 1, distance = 16.dp).pressClickable(enabled = !building) {
                            // Said before any work goes into it, not when the video is done.
                            if (template.tier == Tier.member && entitlement == Entitlement.free) offered = template else pickMedia(template)
                        },
                    )
                }
            }
        }
        // Kept while it slides away, after the choice is made.
        val lastOffered = remember { arrayOfNulls<TemplateDefinition>(1) }
        offered?.let { lastOffered[0] = it }
        AnimatedVisibility(offered != null, enter = fadeIn(motion()), exit = fadeOut(motion())) {
            Box(
                Modifier.fillMaxSize().background(p.background.copy(alpha = 0.72f))
                    .clickable(interactionSource = null, indication = null, onClickLabel = tr("Close")) { offered = null },
            )
        }
        AnimatedVisibility(offered != null, Modifier.align(Alignment.BottomCenter), enter = aurumSheetIn(), exit = aurumSheetOut()) {
            lastOffered[0]?.let { template ->
                MemberTemplateNote(trDynamic(template.name), onTry = { pickMedia(template) }, onMembership = { showsMembership = true })
            }
        }
        if (building) BusyVeil(null)
        AnimatedVisibility(showsMembership, enter = aurumSheetIn(), exit = aurumSheetOut()) {
            PaywallScreen(
                model.container,
                onClose = { showsMembership = false },
                onMember = {
                    showsMembership = false
                    offered?.let(::pickMedia)
                },
            )
        }
    }

    failure?.let { message ->
        AlertDialog(
            onDismissRequest = { failure = null },
            containerColor = p.surface,
            title = { Text(tr("Couldn't build the video"), style = AurumType.headline, color = p.textPrimary) },
            text = { Text(message, style = AurumType.body, color = p.textSecondary) },
            confirmButton = { TextAction(tr("Done"), { failure = null }) },
        )
    }
}

/** Says in one sentence that a template is for members, and lets the user go on either way. */
@Composable
private fun MemberTemplateNote(name: String, onTry: () -> Unit, onMembership: () -> Unit) {
    val p = LocalPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .background(p.surface)
            .pointerInput(Unit) { detectTapGestures { } }
            .navigationBarsPadding()
            .padding(horizontal = Spacing.l, vertical = Spacing.l),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        CrownBadge(22.dp)
        Text(
            tr("“%@” is for members. Try it freely; membership is asked for only when you save.", name),
            style = AurumType.editorial, color = p.textPrimary, textAlign = TextAlign.Center,
            modifier = Modifier.padding(bottom = Spacing.xs).semantics { liveRegion = LiveRegionMode.Polite },
        )
        GoldButton(tr("Try it anyway"), onClick = onTry)
        TextAction(tr("See membership"), onMembership)
    }
}

/** "5 photos or clips", for a card. */
@Composable
private fun mediaCountText(count: Int): String = if (count == 1) tr("1 photo or clip") else tr("%lld photos or clips", count)

/** Total length at the template's own tempo. */
private fun length(template: TemplateDefinition): Seconds {
    val beat = BeatGrid(template.bpm).beatLength
    return template.slots.sumOf { it.beats * beat } + (template.intro?.duration ?: 0.0) + (template.outro?.duration ?: 0.0)
}

/** A template's card: the template itself playing, then its name, tagline, slot count and length, and the crown for members. */
@Composable
private fun TemplateCard(template: TemplateDefinition, preview: @Composable (Modifier) -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val count = mediaCountText(template.mediaCount)
    val name = trDynamic(template.name)
    val tagline = trDynamic(template.tagline)
    val base = "$name, $tagline, $count"
    val label = if (template.tier == Tier.member) tr("%@, members only", base) else base
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(0.62f)
            .shadow(10.dp, shape, ambientColor = Color.Black.copy(alpha = 0.28f), spotColor = Color.Black.copy(alpha = 0.28f))
            .clip(shape)
            .border(1.dp, Brush.linearGradient(listOf(p.accent.copy(alpha = 0.45f), p.hairline)), shape)
            .clearAndSetSemantics { contentDescription = label },
    ) {
        preview(Modifier.matchParentSize())
        // Dark enough under the words on any photo.
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.36f to Color.Transparent, 0.7f to p.background.copy(alpha = 0.7f), 1f to p.background.copy(alpha = 0.92f))))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(Spacing.s), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(name, style = AurumType.editorial, color = p.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(tagline, style = AurumType.caption, color = p.textPrimary.copy(alpha = 0.86f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                // The length always shows in full; a long count gives way.
                Text(count, style = AurumType.caption, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text("·", style = AurumType.caption, color = p.textSecondary, maxLines = 1, softWrap = false)
                Text(timecode(length(template)), style = AurumType.caption, color = p.textSecondary, maxLines = 1, softWrap = false)
            }
        }
        if (template.tier == Tier.member) Box(Modifier.align(Alignment.TopEnd).padding(Spacing.xs)) { CrownBadge(22.dp) }
    }
}
