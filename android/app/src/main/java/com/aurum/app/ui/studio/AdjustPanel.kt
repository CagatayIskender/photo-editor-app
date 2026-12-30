package com.aurum.app.ui.studio

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Chip
import com.aurum.app.ui.common.FilmDial
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.aurumRiseIn
import com.aurum.app.ui.common.isSideBySide
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.rememberTickingListState
import com.aurum.app.ui.common.rememberTickingScrollState
import com.aurum.app.ui.common.rememberTouch
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.AdjustmentControl
import com.aurum.core.AdjustmentGroup
import com.aurum.core.AdjustmentSet
import com.aurum.core.ColorCube
import com.aurum.core.ColourTool
import com.aurum.core.CurveChannel
import com.aurum.core.CurveHandles
import com.aurum.core.CurveShape
import com.aurum.core.HSLAdjustments.Band
import com.aurum.core.MixProperty
import com.aurum.core.NormalizedPoint
import com.aurum.core.SplitToning
import com.aurum.core.TonePair
import com.aurum.core.get
import com.aurum.core.strength
import com.aurum.core.with
import com.aurum.core.withHighlightHue
import com.aurum.core.withShadowHue
import com.aurum.core.withStrength

/** Where the person is in Adjust. It outlives the panel, so coming back to it finds things as they were left. */
class FineColour {
    var group by mutableStateOf(AdjustmentGroup.light)
    /** The control on the dial, for each group. */
    val controls = mutableStateMapOf<AdjustmentGroup, AdjustmentControl>()
    /** The fine control that is open. */
    var tool by mutableStateOf<ColourTool?>(null)

    var band by mutableStateOf(Band.orange)
    var property by mutableStateOf(MixProperty.saturation)
    var channel by mutableStateOf(CurveChannel.all)
    var zone by mutableStateOf(CurveHandles.Zone.midtones)
    var tone by mutableStateOf(ToneTab.pairs)

    enum class ToneTab(val titleKey: String) { pairs("Pairs"), shadows("Shadows"), highlights("Highlights"), balance("Balance") }

    /** Where the photo was touched for its colour, and what was found there; null for hardly any colour. */
    class Pick(val point: NormalizedPoint, val band: Band?)
    var pick by mutableStateOf<Pick?>(null)
        private set

    fun picked(point: NormalizedPoint, found: Band?) {
        pick = Pick(point, found)
        if (found != null) band = found
    }
}

private val ColourTool.icon: ImageVector
    get() = when (this) {
        ColourTool.mix -> AurumIcons.mix
        ColourTool.curve -> AurumIcons.curve
        ColourTool.splitTone -> AurumIcons.splitTone
    }

private val CurveShape.icon: ImageVector
    get() = when (this) {
        CurveShape.soft -> AurumIcons.curve
        CurveShape.deep -> AurumIcons.curveDeep
        CurveShape.faded -> AurumIcons.curveFaded
        CurveShape.lifted -> AurumIcons.curveLifted
    }

private fun StudioSession.adjust(change: (AdjustmentSet) -> AdjustmentSet) = update(document.withAdjustments(change(document.adjustments)))
private fun StudioSession.commitAdjustments(change: (AdjustmentSet) -> AdjustmentSet) {
    end()
    commit(document.withAdjustments(change(document.adjustments)))
}

/** The plain controls in four groups, one on the dial at a time, and the doors to the fine ones. */
@Composable
fun AdjustPanel(session: StudioSession) {
    val fine = session.fine
    BackHandler(enabled = fine.tool != null && session.export == null) { session.end(); fine.tool = null }
    val rise = aurumRiseIn()
    val leave = fadeOut(motion(120))
    AnimatedContent(fine.tool, transitionSpec = { rise togetherWith leave using null }, label = "colourTool") { tool ->
        Column(Modifier.fillMaxWidth().padding(vertical = Spacing.xs), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (tool) {
                null -> PlainControls(session)
                ColourTool.mix -> MixControls(session)
                ColourTool.curve -> CurveControls(session)
                ColourTool.splitTone -> ToneControls(session)
            }
        }
    }
}

@Composable
private fun PlainControls(session: StudioSession) {
    val p = LocalPalette.current
    val fine = session.fine
    val adjustments = session.document.adjustments
    val neutral = AdjustmentSet()
    val group = fine.group
    val selected = fine.controls[group] ?: group.controls.first()
    fun changed(control: AdjustmentControl) = adjustments[control] != neutral[control]
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberTickingScrollState()).padding(start = Spacing.xs)) {
            for (g in AdjustmentGroup.entries) {
                GroupName(trDynamic(g.displayName), g == group, g.controls.any(::changed) || g.tools.any { it.isChanged(adjustments) }) { fine.group = g }
            }
        }
        // Beside the photo the row is narrow: there it is shorter, and only when there is something to reset.
        val isNarrow = isSideBySide()
        if (!isNarrow || !adjustments.isNeutral) TextAction(
            if (isNarrow) tr("Reset") else tr("Reset all"), { session.commitAdjustments { AdjustmentSet() } },
            enabled = !adjustments.isNeutral, color = p.textSecondary, maxLines = 1,
        )
    }
    key(group) {
        val tools = group.tools
        ControlNames(
            tools.map { trDynamic(it.displayName) } + group.controls.map { trDynamic(it.displayName) },
            tools.size + group.controls.indexOf(selected),
            isChanged = { if (it < tools.size) tools[it].isChanged(adjustments) else changed(group.controls[it - tools.size]) },
            icon = { tools.getOrNull(it)?.icon },
        ) { if (it < tools.size) fine.tool = tools[it] else fine.controls[group] = group.controls[it - tools.size] }
    }
    FilmDial(
        trDynamic(selected.displayName), adjustments[selected], selected.range,
        onChange = { value -> session.adjust { it.with(selected, value) } },
        onFinished = session::end,
        format = { signed(it, selected.isBipolar) },
    )
}

/** A group of controls: the open one in ivory over a gold line. */
@Composable
private fun GroupName(name: String, isSelected: Boolean, isChanged: Boolean, onSelect: () -> Unit) {
    val p = LocalPalette.current
    val touch = rememberTouch()
    val changedLabel = tr("Changed")
    val ink by animateColorAsState(if (isSelected) p.textPrimary else p.textTertiary, motion(200), label = "group")
    val line by animateFloatAsState(if (isSelected) 1f else 0f, motion(500), label = "groupLine")
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Tab) { if (!isSelected) touch.tick(); onSelect() }
            .semantics {
                selected = isSelected
                if (isChanged) stateDescription = changedLabel
            }
            .drawBehind {
                if (isChanged) drawCircle(p.accent, 2.dp.toPx(), Offset(size.width / 2, 7.dp.toPx()))
                val half = (size.width / 2 - 10.dp.toPx()) * line
                val y = size.height - 10.dp.toPx()
                if (half > 0f) drawLine(p.accent, Offset(size.width / 2 - half, y), Offset(size.width / 2 + half, y), 1.dp.toPx())
            }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(name, style = AurumType.headline, color = ink, maxLines = 1) }
}

/** The way back, the parts of the open control, and its own reset. */
@Composable
private fun ToolHeader(session: StudioSession, tool: ColourTool, names: List<String>, selected: Int, isChanged: (Int) -> Boolean, onSelect: (Int) -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(AurumIcons.back, tr("Back to Adjust"), { session.end(); session.fine.tool = null })
        ControlNames(names, selected, isChanged, modifier = Modifier.weight(1f), onSelect = onSelect)
        TextAction(
            tr("Reset"), { session.commitAdjustments(tool::reset) },
            enabled = tool.isChanged(session.document.adjustments), color = p.textSecondary, maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------- Colour mix

@Composable
private fun MixControls(session: StudioSession) {
    val fine = session.fine
    val hsl = session.document.adjustments.hsl
    val shift = hsl[fine.band]
    ToolHeader(
        session, ColourTool.mix, MixProperty.entries.map { trDynamic(it.displayName) }, fine.property.ordinal,
        isChanged = { MixProperty.entries[it].value(shift) != 0.0 },
    ) { fine.property = MixProperty.entries[it] }
    val p = LocalPalette.current
    val touch = rememberTouch()
    val changedLabel = tr("Changed")
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        // Two rows where eight in one would be too narrow for a finger.
        val inRow = if (maxWidth / Band.entries.size < 39.dp) Band.entries.size / 2 else Band.entries.size
        Column { for (row in Band.entries.chunked(inRow)) Row { for (band in row) {
            val isSelected = band == fine.band
            val changed = band.name in hsl.shifts
            val name = trDynamic(band.displayName)
            val ring by animateFloatAsState(if (isSelected) 1f else 0f, motion(360), label = "band")
            Canvas(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.RadioButton) { if (!isSelected) touch.tick(); fine.band = band }
                    .semantics {
                        contentDescription = name
                        selected = isSelected
                        if (changed) stateDescription = changedLabel
                    },
            ) {
                // As it is now, and beside it as it was.
                drawDisc(ColorCube.sample(band, hsl).colour, if (changed) ColorCube.sample(band).colour else null, 11.dp.toPx())
                if (ring > 0f) drawCircle(p.accent.copy(alpha = ring), 11.dp.toPx() + 4.dp.toPx() * ring, style = Stroke(1.5.dp.toPx()))
                if (changed) drawCircle(p.accent, 2.dp.toPx(), Offset(center.x, 3.dp.toPx()))
            }
        } } }
    }
    val property = fine.property
    val band = fine.band
    // Another property is another wheel: a coasting one must not run on into it.
    key(property) { FilmDial(
        trDynamic(band.displayName), property.value(shift), -1.0..1.0,
        onChange = { value -> session.adjust { it.copy(hsl = it.hsl.with(band, property.set(it.hsl[band], value))) } },
        onFinished = session::end,
        format = { signed(it, true) },
    ) }
}

private val DoubleArray.colour get() = Color(this[0].toFloat(), this[1].toFloat(), this[2].toFloat())

/** A disc of [main], its lower left half in [other] when there is one. */
private fun DrawScope.drawDisc(main: Color, other: Color?, radius: Float) {
    drawCircle(main, radius)
    if (other != null) drawArc(other, 45f, 180f, useCenter = true, topLeft = center - Offset(radius, radius), size = Size(radius * 2, radius * 2))
}

// ---------------------------------------------------------------- Curve

@Composable
private fun CurveControls(session: StudioSession) {
    val fine = session.fine
    val curves = session.document.adjustments.curves
    val channel = fine.channel
    val handles = CurveHandles.of(curves[channel])
    val zone = fine.zone
    ToolHeader(
        session, ColourTool.curve, CurveChannel.entries.map { trDynamic(it.displayName) }, channel.ordinal,
        isChanged = { curves[CurveChannel.entries[it]].isNotEmpty() },
    ) { session.end(); fine.channel = CurveChannel.entries[it] }
    LazyRow(state = rememberTickingListState(), contentPadding = PaddingValues(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        items(CurveShape.entries, key = { it.name }) { shape ->
            Chip(trDynamic(shape.displayName), curves.master == shape.points, {
                fine.channel = CurveChannel.all
                session.commitAdjustments { it.copy(curves = it.curves.copy(master = if (it.curves.master == shape.points) emptyList() else shape.points)) }
            }, icon = shape.icon)
        }
    }
    key(channel) { FilmDial(
        trDynamic(zone.displayName),
        handles.amount(zone), handles.range(zone),
        onChange = { value -> session.adjust { it.copy(curves = it.curves.with(channel, CurveHandles.of(it.curves[channel]).with(zone, value).saved)) } },
        onFinished = { session.settleCurve(channel) },
        neutral = 0.0,
        format = { signed(it, true) },
    ) }
}

/** Ends a change to the curve; one that came back to the straight line is no curve at all. */
internal fun StudioSession.settleCurve(channel: CurveChannel) {
    val curves = document.adjustments.curves
    val settled = CurveHandles.of(curves[channel]).settled
    if (isInteracting && settled != curves[channel]) adjust { it.copy(curves = curves.with(channel, settled)) }
    end()
}

/** Moves [zone] of the curve with a finger on its graph. */
internal fun StudioSession.dragCurve(channel: CurveChannel, zone: CurveHandles.Zone, x: Double, y: Double) =
    adjust { it.copy(curves = it.curves.with(channel, CurveHandles.of(it.curves[channel]).moving(zone, x, y).saved)) }

// ---------------------------------------------------------------- Split tone

@Composable
private fun ToneControls(session: StudioSession) {
    val fine = session.fine
    val toning = session.document.adjustments.splitToning
    fun SplitToning.set(live: Boolean) = if (live) session.adjust { it.copy(splitToning = this) } else session.commitAdjustments { it.copy(splitToning = this) }
    fun now() = session.document.adjustments.splitToning
    val tab = fine.tone
    ToolHeader(
        session, ColourTool.splitTone, FineColour.ToneTab.entries.map { trDynamic(it.titleKey) }, tab.ordinal,
        isChanged = {
            when (FineColour.ToneTab.entries[it]) {
                FineColour.ToneTab.pairs -> false
                FineColour.ToneTab.shadows -> toning.shadowSaturation > 0
                FineColour.ToneTab.highlights -> toning.highlightSaturation > 0
                FineColour.ToneTab.balance -> toning.balance != 0.0
            }
        },
    ) { session.end(); fine.tone = FineColour.ToneTab.entries[it] }
    val strength = tr("Strength")
    key(tab) { when (tab) {
        FineColour.ToneTab.pairs -> {
            Pairs(toning) { pair -> (if (pair.isIn(toning)) SplitToning() else pair.toning).copy(balance = toning.balance).set(live = false) }
            FilmDial(strength, toning.strength, 0.0..1.0, { now().withStrength(it).set(live = true) }, session::end)
        }
        FineColour.ToneTab.shadows -> {
            HueStrip(tr("Shadow colour"), toning.shadowHue, toning.shadowSaturation, { now().withShadowHue(it).set(live = true) }, session::end)
            FilmDial(strength, toning.shadowSaturation, 0.0..1.0, { now().copy(shadowSaturation = it).set(live = true) }, session::end)
        }
        FineColour.ToneTab.highlights -> {
            HueStrip(tr("Highlight colour"), toning.highlightHue, toning.highlightSaturation, { now().withHighlightHue(it).set(live = true) }, session::end)
            FilmDial(strength, toning.highlightSaturation, 0.0..1.0, { now().copy(highlightSaturation = it).set(live = true) }, session::end)
        }
        FineColour.ToneTab.balance -> {
            BalanceBar(toning)
            FilmDial(trDynamic(tab.titleKey), toning.balance, -1.0..1.0, { now().copy(balance = it).set(live = true) }, session::end, format = { signed(it, true) })
        }
    } }
}

@Composable
private fun Pairs(toning: SplitToning, onPick: (TonePair) -> Unit) {
    val p = LocalPalette.current
    val touch = rememberTouch()
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.s)) {
        for (pair in TonePair.entries) {
            val isSelected = pair.isIn(toning)
            val name = trDynamic(pair.displayName)
            val ring by animateFloatAsState(if (isSelected) 1f else 0f, motion(360), label = "pair")
            Canvas(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.RadioButton) { touch.tick(); onPick(pair) }
                    .semantics { contentDescription = name; selected = isSelected },
            ) {
                drawDisc(ColorCube.swatch(pair.toning.highlightHue, 0.62, 0.7).colour, ColorCube.swatch(pair.toning.shadowHue, 0.5, 0.32).colour, 15.dp.toPx())
                if (ring > 0f) drawCircle(p.accent.copy(alpha = ring), 15.dp.toPx() + 4.dp.toPx() * ring, style = Stroke(1.5.dp.toPx()))
            }
        }
    }
}

/** Every hue in a row. The ring sits on the chosen one, and is hollow while the tint has no strength. */
@Composable
private fun HueStrip(label: String, hue: Double, saturation: Double, onChange: (Double) -> Unit, onFinished: () -> Unit) {
    val p = LocalPalette.current
    val touch = rememberTouch()
    val change by rememberUpdatedState(onChange)
    val finished by rememberUpdatedState(onFinished)
    val nearest = Band.entries.maxBy { ColorCube.weight(hue, it) }
    val name = trDynamic(nearest.displayName)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .systemGestureExclusion()
            .semantics {
                contentDescription = label
                stateDescription = name
                progressBarRangeInfo = ProgressBarRangeInfo(hue.toFloat(), 0f..359f, 35)
                setProgress { change(it.toDouble().coerceIn(0.0, 359.0)); finished(); true }
            }
            .pointerInput(Unit) {
                var last = -1
                fun place(x: Float) {
                    val inset = STRIP_INSET.toPx()
                    val at = ((x - inset) / (size.width - inset * 2)).coerceIn(0f, 1f) * 359
                    val degrees = Math.round(at)
                    if (degrees == last) return
                    if (degrees / 15 != last / 15) touch.tick()
                    last = degrees
                    change(degrees.toDouble())
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    last = -1
                    var over = 0f
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { c, _ -> c.consume(); over = c.position.x }
                    if (drag != null) {
                        place(over)
                        horizontalDrag(drag.id) { place(it.position.x); it.consume() }
                        finished()
                    } else if (currentEvent.changes.none { it.pressed || it.isConsumed }) {
                        place(down.position.x)
                        finished()
                    }
                }
            },
    ) {
        val inset = STRIP_INSET.toPx()
        val track = 14.dp.toPx()
        val width = size.width - inset * 2
        drawRoundRect(
            Brush.horizontalGradient((0..12).map { ColorCube.swatch(it * 30.0).colour }, inset, inset + width),
            Offset(inset - track / 2, center.y - track / 2), Size(width + track, track), CornerRadius(track / 2),
            alpha = if (saturation > 0) 1f else 0.55f,
        )
        val x = inset + width * (hue / 359).toFloat().coerceIn(0f, 1f)
        val at = Offset(x, center.y)
        drawCircle(p.background, 13.dp.toPx(), at)
        if (saturation > 0) drawCircle(ColorCube.swatch(hue).colour, 10.dp.toPx(), at)
        drawCircle(if (saturation > 0) p.textPrimary else p.textTertiary, 12.dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
    }
}

private val STRIP_INSET = 28.dp

/** From the darkest part of the photo to the lightest: how far each tint reaches. */
@Composable
private fun BalanceBar(toning: SplitToning) {
    val p = LocalPalette.current
    val pivot by animateFloatAsState((0.5 + toning.balance * 0.25).toFloat(), motion(200), label = "pivot")
    Canvas(Modifier.fillMaxWidth().height(48.dp)) {
        val inset = STRIP_INSET.toPx()
        val track = 14.dp.toPx()
        val width = size.width - inset * 2
        val area = Rect(inset, center.y - track / 2, inset + width, center.y + track / 2)
        fun tint(hue: Double, saturation: Double, lightness: Double) = ColorCube.swatch(hue, if (saturation > 0) 0.2 + saturation * 0.7 else 0.0, lightness).colour
        val grey = Color(0.45f, 0.45f, 0.45f)
        drawRoundRect(
            Brush.horizontalGradient(
                0f to tint(toning.shadowHue, toning.shadowSaturation, 0.22),
                pivot to grey,
                1f to tint(toning.highlightHue, toning.highlightSaturation, 0.78),
                startX = area.left, endX = area.right,
            ),
            area.topLeft, area.size, CornerRadius(track / 2),
        )
        val x = area.left + width * pivot
        drawLine(p.textPrimary, Offset(x, center.y - 13.dp.toPx()), Offset(x, center.y + 13.dp.toPx()), 1.5.dp.toPx())
    }
}
