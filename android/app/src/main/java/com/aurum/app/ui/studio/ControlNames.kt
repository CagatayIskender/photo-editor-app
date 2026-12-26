package com.aurum.app.ui.studio

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.aurum.app.l10n.tr
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.common.rememberTouch
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing

/**
 * What the dial below turns: a row of names with the chosen one in gold and a
 * dot over each that has been changed. [headings] go before the name at their index.
 * A name that is not [isEnabled] is dimmed and cannot be chosen.
 */
@Composable
fun ControlNames(
    names: List<String>, selected: Int, isChanged: (Int) -> Boolean,
    headings: Map<Int, String> = emptyMap(), isEnabled: (Int) -> Boolean = { true },
    onSelect: (Int) -> Unit,
) {
    val p = LocalPalette.current
    val touch = rememberTouch()
    val reduce = LocalReduceMotion.current
    val row = rememberLazyListState()
    val changedLabel = tr("Changed")
    LaunchedEffect(selected) {
        // Keeps the neighbours of the chosen name in reach.
        val place = (selected - 1).coerceAtLeast(0)
        val shown = row.layoutInfo.visibleItemsInfo
        val item = shown.firstOrNull { it.index == selected }
        if (item != null && item.offset > 0 && item.offset + item.size < row.layoutInfo.viewportEndOffset * 0.8f) return@LaunchedEffect
        if (reduce) row.scrollToItem(place) else row.animateScrollToItem(place)
    }
    LazyRow(state = row, contentPadding = PaddingValues(horizontal = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        items(names.size) { i ->
            val isSelected = i == selected
            val changed = isChanged(i)
            val enabled = isEnabled(i)
            val ink by animateColorAsState(if (isSelected) p.accent else p.textSecondary, motion(200), label = "controlName")
            Row(Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.4f }, verticalAlignment = Alignment.CenterVertically) {
                headings[i]?.let {
                    Text(it, style = AurumType.label, color = p.textTertiary, modifier = Modifier.padding(start = Spacing.xs, end = 2.dp).semantics { heading() })
                }
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = enabled, role = Role.Tab) {
                            if (!isSelected) touch.tick()
                            onSelect(i)
                        }
                        .semantics {
                            this.selected = isSelected
                            if (changed) stateDescription = changedLabel
                        }
                        .drawBehind { if (changed) drawCircle(p.accent, 2.dp.toPx(), Offset(size.width / 2, 9.dp.toPx())) }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(names[i], style = AurumType.caption, color = ink, maxLines = 1) }
            }
        }
    }
}
