package com.aurum.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aurum.app.l10n.tr
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing

/**
 * The one header of every screen that makes something: close on the left, the
 * screen's name beside it, and the way to finish on the right.
 */
@Composable
fun FlowHeader(title: String, onClose: () -> Unit, modifier: Modifier = Modifier, action: @Composable RowScope.() -> Unit = {}) {
    val p = LocalPalette.current
    // A long name in a large type size gets smaller before it is cut off.
    var scale by remember(title) { mutableFloatStateOf(1f) }
    var fits by remember(title) { mutableFloatStateOf(0f) }
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = Spacing.xs, end = Spacing.m),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconAction(AurumIcons.close, tr("Close"), onClose)
        Text(
            title,
            style = AurumType.title.copy(fontSize = 22.sp * scale, lineHeight = 28.sp),
            color = p.textPrimary, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (it.hasVisualOverflow && scale > 0.7f) scale *= 0.94f else fits = 1f },
            modifier = Modifier.weight(1f).drawWithContent { if (fits > 0f) drawContent() }.semantics { heading() },
        )
        action()
    }
}
