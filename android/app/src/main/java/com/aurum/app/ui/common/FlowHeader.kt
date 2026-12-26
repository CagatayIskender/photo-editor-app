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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aurum.app.l10n.tr
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing

/** Above this text size, a sentence and its buttons no longer fit side by side on a phone. */
const val LARGE_TYPE = 1.3f

/**
 * The one header of every screen that makes something: close on the left, the
 * screen's name beside it, and the way to finish on the right.
 */
@Composable
fun FlowHeader(title: String, onClose: () -> Unit, modifier: Modifier = Modifier, action: @Composable RowScope.() -> Unit = {}) {
    val p = LocalPalette.current
    // A long name in a large type size takes a second line and gets smaller before it is cut off.
    val lines = if (LocalDensity.current.fontScale > LARGE_TYPE) 2 else 1
    var scale by remember(title) { mutableFloatStateOf(1f) }
    var fits by remember(title) { mutableFloatStateOf(0f) }
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = Spacing.xs, end = Spacing.m),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconAction(AurumIcons.close, tr("Close"), onClose)
        Text(
            title,
            style = AurumType.title.copy(fontSize = 22.sp * scale, lineHeight = 28.sp * scale),
            color = p.textPrimary, maxLines = lines, softWrap = lines > 1, overflow = TextOverflow.Ellipsis,
            onTextLayout = {
                val splitsWord = it.lineCount > 1 && !title[it.getLineEnd(0) - 1].isWhitespace()
                if ((it.hasVisualOverflow || splitsWord) && scale > 0.55f) scale *= 0.94f else fits = 1f
            },
            modifier = Modifier.weight(1f).drawWithContent { if (fits > 0f) drawContent() }.semantics { heading() },
        )
        action()
    }
}
