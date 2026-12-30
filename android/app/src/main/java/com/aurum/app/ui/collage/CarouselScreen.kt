package com.aurum.app.ui.collage

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.aurum.app.collage.CarouselSession
import com.aurum.app.l10n.tr
import com.aurum.app.ui.AppViewModel
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Chip
import com.aurum.app.ui.common.DrawnCheckmark
import com.aurum.app.ui.common.GoldButton
import com.aurum.app.ui.common.GoldProgressRing
import com.aurum.app.ui.common.LARGE_TYPE
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.common.aurumPopIn
import com.aurum.app.ui.common.aurumPopOut
import com.aurum.app.ui.common.aurumRiseIn
import com.aurum.app.ui.common.aurumRiseOut
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.common.pressable
import com.aurum.app.ui.common.rememberTickingListState
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.Entitlement
import kotlin.math.max
import kotlin.math.roundToInt

/** Carousel: one wide photo, cut into panels that swipe as one image. */
@Composable
fun CarouselScreen(model: AppViewModel, session: CarouselSession) {
    val context = LocalContext.current
    val container = model.container
    val entitlement by container.membership.entitlement.collectAsState()
    val haptic = LocalHapticFeedback.current

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) session.choosePhoto(uri)
    }
    val pick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    // Android 8 and 9 need a storage permission to add to the photo library.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) session.export(container.membership.entitlement.value) else session.permissionDenied()
    }
    val saveAll = {
        val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) else session.export(entitlement)
    }

    val largeType = LocalDensity.current.fontScale > LARGE_TYPE
    AtelierScaffold(
        title = tr("Carousel"), session = session, prefs = container.prefs,
        onClose = model::closeFlow,
        action = {
            GoldButton(
                tr("Save"),
                onClick = saveAll,
                compact = true,
                enabled = session.canExport,
                busy = session.phase is CarouselSession.Phase.Exporting,
            )
        },
        picture = { place -> Column(
            place.padding(vertical = Spacing.s),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            val photo = session.preview
            if (photo == null) {
                Source(session, onPick = pick, Modifier.weight(1f).padding(horizontal = Spacing.m))
            } else {
                CutFrame(photo, session, Modifier.padding(horizontal = Spacing.m))
                PanelStrip(photo, session.panelRects, Modifier.weight(1f))
            }
            if (!largeType) Status(session, entitlement, Modifier.padding(horizontal = Spacing.m))
        } },
    ) {
        AtelierControls {
            Row(Modifier.padding(horizontal = Spacing.m), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Panels"), style = AurumType.label, color = LocalPalette.current.textTertiary, modifier = Modifier.weight(1f))
                Stepper(
                    value = session.count,
                    range = CarouselSession.MIN_PANELS..CarouselSession.MAX_PANELS,
                    label = tr("Panels"),
                    onChange = {
                        session.updateCount(it)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    },
                )
            }
            WithActions(
                Modifier.padding(start = Spacing.m, end = 6.dp),
                text = {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        CarouselSession.aspects.forEach { aspect ->
                            Chip(aspect.label, selected = session.aspect == aspect, onClick = { session.updateAspect(aspect) })
                        }
                    }
                },
            ) {
                TextAction(tr("Change photo"), { pick() }, enabled = session.phase !is CarouselSession.Phase.Exporting)
            }
            // Large type leaves the room above to the panels.
            if (largeType) Status(session, entitlement, Modifier.padding(horizontal = Spacing.m))
        }
    }
}

/** The picker prompt before a photo is chosen, and a progress ring while it loads. */
@Composable
private fun Source(session: CarouselSession, onPick: () -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    if (session.phase is CarouselSession.Phase.Loading) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { GoldProgressRing(progress = null, size = 40.dp) }
        return
    }
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .fillMaxWidth()
            .aurumEntrance(0)
            .pressClickable(onClickLabel = tr("Choose a photo"), scale = 0.985f, onClick = onPick)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(p.surfaceRaised, p.surface)))
            .border(1.dp, p.hairline, shape),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.CenterVertically),
    ) {
        Icon(AurumIcons.panels, contentDescription = null, tint = p.accent, modifier = Modifier.size(28.dp))
        Text(
            tr("Choose a wide photo to begin"),
            style = AurumType.editorial, color = p.textSecondary, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = Spacing.l),
        )
    }
}

/**
 * The whole photo with the part that is cut marked in gold. Dragging slides
 * the mark along the side where the photo has room to spare.
 */
@Composable
private fun CutFrame(photo: ImageBitmap, session: CarouselSession, modifier: Modifier) {
    val p = LocalPalette.current
    val haptic = LocalHapticFeedback.current
    val rects = session.panelRects
    if (rects.isEmpty()) return
    val strip = Rect(rects.first()).apply { union(rects.last()) }
    val spareX = photo.width - strip.width()
    val spareY = photo.height - strip.height()
    val canSlide = max(spareX, spareY) > 1
    val label = tr("Part of the photo to cut")
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(
            Modifier
                .heightIn(max = 132.dp)
                .aspectRatio(photo.width.toFloat() / photo.height, matchHeightConstraintsFirst = photo.width < photo.height * 2)
                .semantics {
                    contentDescription = label
                    if (canSlide) {
                        progressBarRangeInfo = ProgressBarRangeInfo(session.position.toFloat(), 0f..1f)
                        setProgress { session.slide(it.toDouble()); session.keep(withPicture = false); true }
                    }
                }
                .pointerInput(photo, spareX, spareY) {
                    if (!canSlide) return@pointerInput
                    detectDragGestures(
                        onDragStart = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                        onDragEnd = { session.keep(withPicture = false) },
                    ) { change, drag ->
                        change.consume()
                        val moved = if (spareX > spareY) drag.x * photo.width / size.width / spareX else drag.y * photo.height / size.height / spareY
                        session.slide(session.position + moved)
                    }
                },
        ) {
            val s = size.width / photo.width
            drawImage(photo, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium)
            val at = Offset(strip.left * s, strip.top * s)
            val part = Size(strip.width() * s, strip.height() * s)
            clipRect(at.x, at.y, at.x + part.width, at.y + part.height, ClipOp.Difference) { drawRect(p.background.copy(alpha = 0.72f)) }
            for (rect in rects.drop(1)) drawLine(p.accent.copy(alpha = 0.8f), Offset(rect.left * s, at.y), Offset(rect.left * s, at.y + part.height), 1.dp.toPx())
            val line = 1.5.dp.toPx()
            drawRect(p.accent, at + Offset(line / 2, line / 2), Size(part.width - line, part.height - line), style = Stroke(line))
        }
        if (canSlide) Text(tr("Slide the gold frame to choose the part to cut."), style = AurumType.caption, color = p.textTertiary, textAlign = TextAlign.Center)
    }
}

/** The panels as they will be posted, each as large as the space allows with a glimpse of the next. */
@Composable
private fun PanelStrip(photo: ImageBitmap, rects: List<Rect>, modifier: Modifier) {
    val p = LocalPalette.current
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val first = rects.firstOrNull() ?: return@BoxWithConstraints
        val shape = first.width().toFloat() / first.height()
        val width = minOf(maxHeight * shape, maxWidth * 0.82f)
        val isNarrow = width < 60.dp * LocalDensity.current.fontScale
        LazyRow(
            Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = Spacing.m),
            state = rememberTickingListState(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            itemsIndexed(rects) { index, rect ->
                val description = tr("Panel %lld of %lld", index + 1, rects.size)
                Box(
                    Modifier
                        .aurumEntrance(index, 10.dp)
                        .size(width, width / shape)
                        .semantics { contentDescription = description; role = Role.Image },
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawImage(
                            photo, IntOffset(rect.left, rect.top), IntSize(rect.width(), rect.height()),
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium,
                        )
                    }
                    Text(
                        if (isNarrow) "${index + 1}" else "${index + 1}/${rects.size}",
                        style = AurumType.label, color = p.textPrimary, maxLines = 1, softWrap = false,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Status(session: CarouselSession, entitlement: Entitlement, modifier: Modifier) {
    val p = LocalPalette.current
    val rise = aurumRiseIn() togetherWith aurumRiseOut()
    val pop = aurumPopIn() togetherWith aurumPopOut()
    val kind = when (val phase = session.phase) {
        is CarouselSession.Phase.Exporting -> "exporting"
        is CarouselSession.Phase.Saved -> "saved"
        is CarouselSession.Phase.Failed -> "failed:${phase.message}"
        else -> if (session.preview != null) "hint" else "none"
    }
    AnimatedContent(
        targetState = kind,
        transitionSpec = { if (targetState == "saved") pop else rise },
        label = "carouselStatus",
        modifier = modifier.fillMaxWidth().heightIn(min = 40.dp),
    ) { target ->
        // Counts change while exporting, so they are read live rather than from the animated key.
        val phase = session.phase
        when {
            target == "exporting" && phase is CarouselSession.Phase.Exporting -> Row(
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                GoldProgressRing(progress = phase.done.toFloat() / maxOf(phase.total, 1), size = 26.dp)
                Text(tr("Saving %lld of %lld…", phase.done, phase.total), style = AurumType.caption, color = p.textSecondary)
            }
            target == "saved" && phase is CarouselSession.Phase.Saved -> Row(
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                DrawnCheckmark(size = 20.dp)
                Text(tr("%lld panels saved to Photos, in order.", phase.count), style = AurumType.caption, color = p.accent)
            }
            target.startsWith("failed:") -> Text(target.removePrefix("failed:"), style = AurumType.caption, color = p.textSecondary)
            target == "hint" -> Text(
                if (entitlement == Entitlement.free) {
                    tr("Post the panels in order and they swipe as one photo. Free exports carry a small mark on the last panel.")
                } else {
                    tr("Post the panels in order and they swipe as one photo.")
                },
                style = AurumType.caption, color = p.textTertiary,
            )
            else -> Unit
        }
    }
}

/** A minus / count / plus control, with 48 dp targets. */
@Composable
private fun Stepper(value: Int, range: IntRange, label: String, onChange: (Int) -> Unit) {
    val p = LocalPalette.current
    val fewer = tr("Fewer panels")
    val more = tr("More panels")
    Row(
        Modifier.semantics(mergeDescendants = false) { stateDescription = value.toString() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepperButton("−", fewer, enabled = value > range.first) { onChange(value - 1) }
        Text(
            value.toString(),
            style = AurumType.headline, color = p.textPrimary, textAlign = TextAlign.Center,
            modifier = Modifier.width(36.dp).semantics { contentDescription = label },
        )
        StepperButton("+", more, enabled = value < range.last) { onChange(value + 1) }
    }
}

@Composable
private fun StepperButton(glyph: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(48.dp)
            .pressable(interaction)
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, style = AurumType.title, color = if (enabled) p.accent else p.textTertiary.copy(alpha = 0.5f))
    }
}
