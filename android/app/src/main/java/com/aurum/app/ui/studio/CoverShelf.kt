package com.aurum.app.ui.studio

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aurum.app.l10n.tr
import com.aurum.app.l10n.trDynamic
import com.aurum.app.ui.common.pressable
import com.aurum.app.ui.common.rememberTouch
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.core.LookCovers
import com.aurum.core.LookRecipe
import kotlin.math.abs

private val GAP = 10.dp
/** The six frames stand first on the shelf, before the collections. */
const val SIX = "__six"

/** The shelf's covers in order: the six frames, then every collection. */
fun coverIDs(session: StudioSession): List<String> = listOf(SIX) + session.catalog.collections.map { it.id }

/** The cover nearest the middle of the shelf. */
fun LazyListState.frontIndex(): Int {
    val info = layoutInfo
    val middle = (info.viewportStartOffset + info.viewportEndOffset) / 2
    return info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - middle) }?.index ?: firstVisibleItemIndex
}

/**
 * The collections as film posters of the person's own photo, one at the front
 * and its neighbours a step behind. A tap opens the collection; [onOpen] also
 * says where the poster stood, from the middle of the shelf in pixels.
 */
@Composable
fun CoverShelf(session: StudioSession, shelf: LazyListState, posterHeight: Dp, worn: LookRecipe?, modifier: Modifier = Modifier, onOpen: (String, Float) -> Unit) {
    val p = LocalPalette.current
    val touch = rememberTouch()
    val reduce = LocalReduceMotion.current
    val posterWidth = posterHeight / 1.5f
    val ids = remember(session.catalog) { coverIDs(session) }
    // Cropping or retouching the photo changes what the covers should show.
    LaunchedEffect(session.document.crop, session.touchesShown) { session.developCovers() }
    BoxWithConstraints(modifier.fillMaxWidth().height(posterHeight)) {
        val side = ((maxWidth - posterWidth) / 2).coerceAtLeast(0.dp)
        LazyRow(
            state = shelf,
            flingBehavior = rememberSnapFlingBehavior(shelf),
            contentPadding = PaddingValues(horizontal = side),
            horizontalArrangement = Arrangement.spacedBy(GAP),
        ) {
            itemsIndexed(ids, key = { _, id -> id }) { index, id ->
                val collection = session.catalog.collections.firstOrNull { it.id == id }
                val isWorn = worn != null && worn.collection == id
                val title = if (collection == null) tr("Six frames") else trDynamic(collection.name)
                val count = if (collection == null) null else tr("%lld looks", session.catalog.looks(id).size)
                val credit = if (isWorn) worn!!.name else count ?: tr("For this photo")
                val spoken = listOfNotNull(title, count, worn?.name?.takeIf { isWorn }).joinToString(", ")
                val interaction = remember { MutableInteractionSource() }
                fun open() {
                    touch.tick()
                    val item = shelf.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                    val middle = (shelf.layoutInfo.viewportStartOffset + shelf.layoutInfo.viewportEndOffset) / 2f
                    onOpen(id, if (item == null) 0f else item.offset + item.size / 2f - middle)
                }
                Box(
                    Modifier
                        .graphicsLayer {
                            // How far from the front, in posters: read while drawing, so a scroll never recomposes.
                            val info = shelf.layoutInfo
                            val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return@graphicsLayer
                            val away = (item.offset + item.size / 2f - (info.viewportStartOffset + info.viewportEndOffset) / 2f) / (item.size + GAP.toPx())
                            val back = abs(away).coerceAtMost(1f)
                            val scale = if (reduce) 1f else 1f - 0.09f * back
                            scaleX = scale
                            scaleY = scale
                            // Those behind close up, so the gaps stay even.
                            translationX = if (reduce) 0f else -away.coerceIn(-1f, 1f) * item.size * 0.045f
                            alpha = 1f - 0.28f * back
                        }
                        .pressable(interaction, 0.97f)
                        .clickable(interaction, indication = null, role = Role.Button, onClick = ::open)
                        .clearAndSetSemantics {
                            contentDescription = spoken
                            role = Role.Button
                            selected = isWorn
                            onClick { open(); true }
                        },
                ) {
                    CollectionCover(id, title, credit, isWorn, pictures(session, id), posterWidth)
                    if (isWorn) Box(Modifier.matchParentSize().border(2.dp, p.accent, RoundedCornerShape(posterWidth * 0.03f)))
                }
            }
        }
    }
}

@Composable
private fun pictures(session: StudioSession, id: String) = if (id == SIX) {
    // The very frames chosen for this photo, when there are any.
    val sheet = session.lookSheet
    val frames = sheet?.looks.orEmpty().map { sheet?.frame(it.id) }
    if (frames.size == 6 && frames.all { it != null }) frames else LookCovers.sixLooks(session.catalog).map { session.covers[it.id] }
} else {
    LookCovers.looks(id, session.catalog).map { session.covers[it.id] }
}
