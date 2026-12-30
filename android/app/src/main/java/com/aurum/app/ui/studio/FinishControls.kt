package com.aurum.app.ui.studio

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.aurum.app.imaging.PhotoDate
import com.aurum.app.l10n.tr
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.SkeletonBlock
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.common.rememberTouch
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.EditDocument
import com.aurum.core.NormalizedRect
import com.aurum.core.PrintFinish
import kotlin.math.roundToInt

@Composable
fun PrintFinish.label(): String = when (this) {
    PrintFinish.plain -> tr("Photo")
    PrintFinish.paper -> tr("Paper")
    PrintFinish.instant -> tr("Instant")
    PrintFinish.film -> tr("Film")
}

/** A photo in its finish, ready to show. */
class FinishProof(val finish: PrintFinish, val picture: ImageBitmap, val window: NormalizedRect)

/** [photo], a small picture of [edit], in the chosen finish. The last one stays until the next is drawn. */
@Composable
fun rememberProof(export: ExportSession, photo: Bitmap?, edit: EditDocument, isMarked: Boolean, finish: PrintFinish = export.finish): State<FinishProof?> =
    produceState<FinishProof?>(null, photo, edit, isMarked, finish, export.hasDate, export.day) {
        if (photo != null) value = export.finished(photo, edit, finish, isMarked).let { FinishProof(finish, it.bitmap.asImageBitmap(), it.window) }
    }

/** One proof and how much of its paper is out: 0 shows the photo alone, 1 the whole print. */
private fun DrawScope.proof(proof: FinishProof, photo: Rect, out: Float) {
    val w = photo.width / proof.window.width.toFloat()
    val h = photo.height / proof.window.height.toFloat()
    val whole = Rect(Offset(photo.left - w * proof.window.x.toFloat(), photo.top - h * proof.window.y.toFloat()), Size(w, h))
    val shown = lerp(photo, whole, out)
    clipRect(shown.left, shown.top, shown.right, shown.bottom) {
        drawImage(
            proof.picture,
            dstOffset = IntOffset(whole.left.roundToInt(), whole.top.roundToInt()), dstSize = IntSize(whole.width.roundToInt(), whole.height.roundToInt()),
            filterQuality = FilterQuality.High,
        )
    }
}

/** Where the photo itself lands when the whole print is as large as fits. */
private fun photoRect(proof: FinishProof, room: Size): Rect {
    val scale = minOf(room.width / proof.picture.width, room.height / proof.picture.height)
    val w = proof.picture.width * scale
    val h = proof.picture.height * scale
    val n = proof.window
    return Rect(
        Offset((room.width - w) / 2 + w * n.x.toFloat(), (room.height - h) / 2 + h * n.y.toFloat()),
        Size(w * n.width.toFloat(), h * n.height.toFloat()),
    )
}

/**
 * The print as it will be saved. When the finish changes, the old paper slips
 * back behind the photo and the new one comes out from under it, while the
 * photo settles into its new place.
 */
@Composable
fun FinishStage(proof: FinishProof?, description: String, modifier: Modifier = Modifier) {
    val reduce = LocalReduceMotion.current
    val progress = remember { Animatable(1f) }
    var before by remember { mutableStateOf<FinishProof?>(null) }
    var now by remember { mutableStateOf<FinishProof?>(null) }
    var start by remember { mutableStateOf<Rect?>(null) }
    val drawn = remember { arrayOfNulls<Rect>(1) }
    LaunchedEffect(proof) {
        val last = now
        if (proof == null || proof === last) return@LaunchedEffect
        val moves = last != null && last.finish != proof.finish && !reduce
        progress.snapTo(if (moves) 0f else 1f)
        before = if (moves) last else null
        start = if (moves) drawn[0] else null
        now = proof
        if (moves) {
            progress.animateTo(1f, tween(Curves.settleMillis, easing = Curves.settle))
            before = null
        }
    }
    Box(modifier.semantics { contentDescription = description }) {
        val shown = now
        if (shown == null) SkeletonBlock(Modifier.fillMaxSize(), 3.dp)
        else Canvas(Modifier.fillMaxSize()) {
            val t = progress.value
            val end = photoRect(shown, size)
            val photo = start?.let { lerp(it, end, t) } ?: end
            drawn[0] = photo
            before?.let { proof(it, photo, (1f - t / 0.5f).coerceIn(0f, 1f)) }
            proof(shown, photo, ((t - 0.15f) / 0.85f).coerceIn(0f, 1f))
        }
    }
}

/** The finishes side by side on the person's own photo. One tap chooses. */
@Composable
fun FinishPicker(export: ExportSession, photo: Bitmap?, edit: EditDocument, isMarked: Boolean, modifier: Modifier = Modifier, height: Dp = 68.dp) {
    val group = tr("Print finish")
    // The tiles need far fewer pixels than the stage.
    val small = remember(photo) {
        photo?.let {
            val scale = 260f / maxOf(it.width, it.height)
            if (scale >= 1f) it else Bitmap.createScaledBitmap(it, maxOf(1, (it.width * scale).toInt()), maxOf(1, (it.height * scale).toInt()), true)
        }
    }
    Row(modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = group }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (finish in PrintFinish.entries) {
            val proof by rememberProof(export, small, edit, isMarked, finish)
            FinishTile(finish.label(), proof?.picture, export.finish == finish, height, Modifier.weight(1f)) { export.choose(finish) }
        }
    }
}

@Composable
private fun FinishTile(name: String, picture: ImageBitmap?, isOn: Boolean, height: Dp, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val touch = rememberTouch()
    val edge by animateColorAsState(if (isOn) p.accent else p.accent.copy(alpha = 0f), motion(), label = "finishEdge")
    val words by animateColorAsState(if (isOn) p.accent else p.textSecondary, motion(), label = "finishWords")
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier.clip(shape)
            .pressClickable(role = Role.RadioButton) { if (!isOn) { touch.tick(); onClick() } }
            .semantics(mergeDescendants = true) { selected = isOn }
            .border(1.5.dp, edge, shape)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
            if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, filterQuality = FilterQuality.High)
        }
        Text(name, style = AurumType.caption, color = words, textAlign = TextAlign.Center, maxLines = 1)
    }
}

/** The date on or off, with the date itself. A photo that has none says so instead of getting a made-up one. */
@Composable
fun DateRow(export: ExportSession, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val touch = rememberTouch()
    val day = export.day
    val canStamp = day != null
    val isOn = export.hasDate && canStamp
    val words = remember(day) { day?.let { PhotoDate.stamp(export.studio.appContext, it).words } }
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(isOn, enabled = canStamp, role = Role.Switch) { touch.tick(); export.stampDate(it) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Column(Modifier.weight(1f)) {
            Text(tr("Date stamp"), style = AurumType.body, color = if (canStamp || !export.knowsDay) p.textPrimary else p.textTertiary)
            Text(
                words ?: if (export.knowsDay) tr("This photo doesn't say when it was taken") else "",
                style = AurumType.caption, color = p.textTertiary,
            )
        }
        Knob(isOn, Modifier.alpha(if (canStamp) 1f else 0.35f))
    }
}

@Composable
private fun Knob(isOn: Boolean, modifier: Modifier) {
    val p = LocalPalette.current
    val track by animateColorAsState(if (isOn) p.accent else p.surfaceRaised, motion(), label = "knobTrack")
    val dot by animateColorAsState(if (isOn) p.onAccent else p.textSecondary, motion(), label = "knobDot")
    val x by animateDpAsState(if (isOn) 23.dp else 3.dp, motion(), label = "knobPlace")
    Box(modifier.size(46.dp, 26.dp).background(track, CircleShape).border(1.dp, if (isOn) track else p.hairline, CircleShape)) {
        Box(Modifier.offset(x = x, y = 3.dp).size(20.dp).background(dot, CircleShape))
    }
}
