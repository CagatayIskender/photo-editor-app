package com.aurum.app.ui.studio

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.aurum.app.l10n.tr
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.CrownBadge
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.DevelopingImage
import com.aurum.app.ui.common.GoldButton
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.SkeletonBlock
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.common.filmBase
import com.aurum.app.ui.common.isSideBySide
import com.aurum.app.ui.common.rememberTouch
import com.aurum.app.ui.common.sidePanelWidth
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.LookPicks
import com.aurum.core.LookRecipe
import com.aurum.core.Tier
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val FRAME_CORNER = 3.dp
private val CROWN = 12.dp

/**
 * Six frames of the person's own photo on a strip of film. Tap one to bring
 * it up large, swipe between them there, and keep the one that is right.
 * Holding a frame shows the photo as it was taken.
 *
 * [state] is null while the photo is still being opened; [aspect] (width over
 * height) lays out the empty frames meanwhile.
 */
@Composable
fun ContactSheet(
    state: LookSheetState?,
    aspect: Double,
    lookCount: Int,
    onKeep: (LookRecipe) -> Unit,
    onShowAll: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val touch = rememberTouch()
    val scope = rememberCoroutineScope()
    var openIndex by remember(state) { mutableStateOf<Int?>(null) }
    val rise = remember(state) { Animatable(0f) }
    val cells = remember(state) { mutableStateMapOf<Int, Rect>() }
    var root by remember { mutableStateOf(Offset.Zero) }

    fun putBack() {
        scope.launch {
            rise.animateTo(0f, tween(if (reduce) 140 else 460, easing = Curves.glide))
            openIndex = null
        }
    }

    Box(modifier.fillMaxSize().background(p.background).onGloballyPositioned { root = it.positionInRoot() }) {
        val header: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                IconAction(AurumIcons.close, tr("Close"), onClose)
                Text(tr("Six frames of this photo"), style = AurumType.body, color = p.textSecondary, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextAction(tr("All %lld", lookCount), onShowAll)
            }
        }
        val question: @Composable () -> Unit = {
            Column(Modifier.padding(horizontal = Spacing.m).padding(top = Spacing.xs, bottom = Spacing.m)) {
                Text(tr("Which one is yours?"), style = AurumType.title, color = p.textPrimary, modifier = Modifier.semantics { heading() }.aurumEntrance(0))
                Spacer(Modifier.height(4.dp))
                Text(tr("Tap to enlarge. Keep the one you like."), style = AurumType.body, color = p.textSecondary, modifier = Modifier.aurumEntrance(1))
            }
        }
        val frames: @Composable (Modifier) -> Unit = { place ->
            Frames(
                state, aspect, openIndex, place,
                onPlaced = { i, r -> cells[i] = r.translate(-root) },
                onOpen = { i ->
                    if (openIndex == null) {
                        touch.tick()
                        openIndex = i
                        scope.launch { rise.animateTo(1f, if (reduce) tween(160) else tween(620, easing = Curves.settle)) }
                    }
                },
            )
        }
        val footer: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth().padding(start = Spacing.m, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Hold a frame to see the original"), style = AurumType.body, color = p.textSecondary, modifier = Modifier.weight(1f))
                TextAction(tr("Six more"), { touch.tick(); state?.deal() }, enabled = state != null && state.looks.isNotEmpty())
            }
        }
        val inside = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).graphicsLayer { alpha = 1f - rise.value }
        if (isSideBySide()) {
            Row(inside) {
                frames(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.width(sidePanelWidth()).fillMaxHeight()) {
                    header()
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) { question() }
                    footer()
                }
            }
        } else {
            Column(inside) {
                header()
                question()
                frames(Modifier.weight(1f).fillMaxWidth())
                footer()
            }
        }
        val index = openIndex
        if (state != null && index != null && state.looks.isNotEmpty()) {
            Enlarged(state, index, cells, { rise.value }, onIndex = { openIndex = it }, onKeep = { touch.confirm(); onKeep(it) }, onBack = ::putBack)
            BackHandler(onBack = ::putBack)
        }
    }
}

/** The six cells on film. */
@Composable
private fun Frames(state: LookSheetState?, aspect: Double, openIndex: Int?, modifier: Modifier, onPlaced: (Int, Rect) -> Unit, onOpen: (Int) -> Unit) {
    val p = LocalPalette.current
    BoxWithConstraints(
        modifier.filmBase(p.background, 14.dp) { 0f }.padding(horizontal = Spacing.m, vertical = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        val gapX = 10.dp
        val gapY = 6.dp
        val looks = state?.looks.orEmpty()
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        fun captionHeight(lines: Int) = with(density) { AurumType.caption.lineHeight.toDp() } * lines + 14.dp
        fun layout(lines: Int) = LookPicks.layout(
            aspect, maxWidth.value.toDouble(), maxHeight.value.toDouble(), gapX.value.toDouble(), gapY.value.toDouble(), captionHeight(lines).value.toDouble(),
        )
        // The names get a second line only where one of them needs it, as with large text; the photos keep the rest.
        val lines = remember(looks.toList(), maxWidth, maxHeight, density, aspect) {
            val room = layout(1).frameWidth.dp
            val isTight = looks.any { look ->
                val name = with(density) { measurer.measure(look.name, AurumType.caption, maxLines = 1).size.width.toDp() }
                name + (if (look.tier == Tier.member) CROWN else 0.dp) > room
            }
            if (isTight) 2 else 1
        }
        val caption = captionHeight(lines)
        val layout = layout(lines)
        Column(verticalArrangement = Arrangement.spacedBy(gapY)) {
            repeat(layout.rows) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gapX)) {
                    repeat(layout.columns) { column ->
                        val i = row * layout.columns + column
                        val look = looks.getOrNull(i)
                        Column(Modifier.width(layout.frameWidth.dp)) {
                            val size = Modifier.size(layout.frameWidth.dp, layout.frameHeight.dp)
                            if (state == null || look == null) {
                                SkeletonBlock(size, FRAME_CORNER)
                                Spacer(Modifier.height(caption))
                            } else {
                                SheetFrame(state, look, size.onGloballyPositioned { onPlaced(i, it.boundsInRoot()) }, hidden = openIndex == i) { onOpen(i) }
                                Row(Modifier.height(caption).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(look.name, style = AurumType.caption, color = p.textPrimary, maxLines = lines, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    if (look.tier == Tier.member) CrownBadge(CROWN)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetFrame(state: LookSheetState, look: LookRecipe, modifier: Modifier, hidden: Boolean, onOpen: () -> Unit) {
    val name = if (look.tier == Tier.member) tr("%@, members only", look.name) else look.name
    var holding by remember(look.id) { mutableStateOf(false) }
    val picture = state.frame(look.id)
    Box(
        modifier
            .graphicsLayer { alpha = if (hidden) 0f else 1f }
            .clip(RoundedCornerShape(FRAME_CORNER))
            .semantics(mergeDescendants = true) {
                contentDescription = name
                role = Role.Button
                onClick { onOpen(); true }
            }
            .pointerInput(look.id) {
                detectTapGestures(
                    onPress = { tryAwaitRelease(); holding = false },
                    onLongPress = { holding = true },
                    onTap = { onOpen() },
                )
            },
    ) {
        if (picture == null) SkeletonBlock(Modifier.fillMaxSize(), FRAME_CORNER) else DevelopingImage(picture, Modifier.fillMaxSize())
        if (holding) state.original?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

/** One frame grown to the width of the screen, with the other five a swipe away. */
@Composable
private fun Enlarged(
    state: LookSheetState,
    startIndex: Int,
    cells: Map<Int, Rect>,
    rise: () -> Float,
    onIndex: (Int) -> Unit,
    onKeep: (LookRecipe) -> Unit,
    onBack: () -> Unit,
) {
    val p = LocalPalette.current
    val looks = state.looks
    val pager = rememberPagerState(startIndex) { looks.size }
    val current = looks[pager.settledPage.coerceIn(looks.indices)]
    var holding by remember { mutableStateOf(false) }
    LaunchedEffect(pager.settledPage) {
        onIndex(pager.settledPage)
        state.enlarge(looks[pager.settledPage].id)
    }
    val header: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs).graphicsLayer { alpha = rise() }, verticalAlignment = Alignment.CenterVertically) {
            IconAction(AurumIcons.back, tr("Back to the six frames"), onBack)
            Text("${pager.currentPage + 1} / ${looks.size}", style = AurumType.body, color = p.textSecondary, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            Spacer(Modifier.size(48.dp))
        }
    }
    var area by remember { mutableStateOf(Rect.Zero) }
    val page: @Composable (Modifier) -> Unit = { place ->
        Box(place.onGloballyPositioned { area = it.boundsInRoot() }) {
            // The frame grows out of its place on the sheet; once up, it is a page like the others.
            HorizontalPager(pager, Modifier.fillMaxSize().graphicsLayer { alpha = if (rise() >= 1f) 1f else 0f }, beyondViewportPageCount = 1) { page ->
                val picture = state.print(looks[page].id)
                Box(
                    Modifier.fillMaxSize().padding(horizontal = Spacing.m, vertical = Spacing.xs).pointerInput(page) {
                        detectTapGestures(onPress = { tryAwaitRelease(); holding = false }, onLongPress = { holding = true }, onTap = { onBack() })
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Photo(if (holding) state.original ?: picture else picture)
                }
            }
            val cell = cells[pager.settledPage]
            val picture = state.print(current.id)
            if (cell != null && picture != null && area.width > 0) Growing(picture, cell, area, state.aspect, rise)
        }
    }
    val choice: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = if (isSideBySide()) Spacing.m else Spacing.l, vertical = Spacing.m).graphicsLayer { alpha = rise() },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(looks[pager.currentPage].name, style = AurumType.title, color = p.textPrimary, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            Row(Modifier.heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (looks[pager.currentPage].tier == Tier.member) {
                    CrownBadge(12.dp)
                    Text(tr("Members only"), style = AurumType.caption, color = p.textSecondary)
                } else {
                    Text(tr("Swipe to compare"), style = AurumType.caption, color = p.textSecondary)
                }
            }
            Spacer(Modifier.height(Spacing.s))
            GoldButton(tr("Keep this frame"), { onKeep(looks[pager.currentPage]) })
        }
    }
    val inside = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
    if (isSideBySide()) {
        Row(inside) {
            page(Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.width(sidePanelWidth()).fillMaxHeight()) {
                header()
                Spacer(Modifier.weight(1f))
                choice()
            }
        }
    } else {
        Column(inside) {
            header()
            page(Modifier.weight(1f).fillMaxWidth())
            choice()
        }
    }
}

/** The whole photo, fitted. */
@Composable
private fun Photo(picture: ImageBitmap?) {
    if (picture == null) return
    Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
}

/** Carries a frame between its cell on the sheet and its place on the page. Gone once it has arrived. */
@Composable
private fun Growing(picture: ImageBitmap, cell: Rect, area: Rect, aspect: Double, rise: () -> Float) {
    val density = LocalDensity.current
    val inset = with(density) { Rect(Spacing.m.toPx(), Spacing.xs.toPx(), area.width - Spacing.m.toPx(), area.height - Spacing.xs.toPx()) }
    val width = minOf(inset.width, (inset.height * aspect).toFloat())
    val height = (width / aspect).toFloat()
    val end = Rect(Offset(inset.center.x - width / 2, inset.center.y - height / 2), androidx.compose.ui.geometry.Size(width, height))
    val start = cell.translate(-area.topLeft)
    val t = rise()
    if (t >= 1f) return
    val reduce = LocalReduceMotion.current
    fun at(a: Float, b: Float) = if (reduce) b else a + (b - a) * t
    val rect = Rect(at(start.left, end.left), at(start.top, end.top), at(start.right, end.right), at(start.bottom, end.bottom))
    Image(
        picture, null, contentScale = ContentScale.Crop,
        modifier = Modifier
            .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
            .size(with(density) { rect.width.toDp() }, with(density) { rect.height.toDp() })
            .graphicsLayer { if (reduce) alpha = t }
            .clip(RoundedCornerShape(FRAME_CORNER)),
    )
}
