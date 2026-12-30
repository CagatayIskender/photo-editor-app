package com.aurum.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aurum.app.imaging.OverlayPainter
import com.aurum.app.l10n.tr
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing
import com.aurum.app.ui.theme.hex
import com.aurum.core.OverlayFont
import com.aurum.core.TextOverlay
import com.aurum.core.TextStyle as OverlayTextStyle

/** The colours offered for text. */
val TEXT_COLOURS = listOf("#F4EFE6", "#C9A86A", "#0B0B0C", "#B9A28A", "#8C2F39", "#3D5A6C")

private val TEXT_STYLES = listOf(
    OverlayTextStyle.plain to "Plain",
    OverlayTextStyle.shadow to "Shadow",
    OverlayTextStyle.outline to "Outline",
    OverlayTextStyle.glow to "Glow",
    OverlayTextStyle.gradient to "Gilded",
    OverlayTextStyle.box to "Label",
)

/** The fonts for [text], each written in itself. */
@Composable
fun FontChoices(text: TextOverlay, onChange: (TextOverlay) -> Unit) {
    LazyRow(state = rememberTickingListState(), contentPadding = PaddingValues(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        items(OverlayFont.all, key = { it.id }) { font ->
            val family = OverlayPainter.FONT_RESOURCES[font.resourceName]?.let {
                FontFamily(Font(it, style = if (font.isItalic) FontStyle.Italic else FontStyle.Normal))
            }
            val label = tr("Font %@", font.displayName)
            Chip(
                font.displayName,
                text.fontID == font.id,
                { onChange(text.copy(fontID = font.id)) },
                Modifier.semantics { contentDescription = label },
                fontFamilyStyle = TextStyle(fontFamily = family ?: FontFamily.Serif, fontSize = 15.sp),
            )
        }
    }
}

/** The colours for [text], as dots with a full-size touch area. */
@Composable
fun ColourChoices(text: TextOverlay, onChange: (TextOverlay) -> Unit) {
    val p = LocalPalette.current
    LazyRow(state = rememberTickingListState(), contentPadding = PaddingValues(horizontal = Spacing.xs)) {
        items(TEXT_COLOURS, key = { it }) { colour ->
            val isSelected = text.colorHex.equals(colour, ignoreCase = true)
            val label = tr("Colour %@", colour)
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.RadioButton) { onChange(text.copy(colorHex = colour)) }
                    .semantics { contentDescription = label; selected = isSelected },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(hex(colour))
                        .border(if (isSelected) 2.dp else 1.dp, if (isSelected) p.accent else p.hairline, CircleShape),
                )
            }
        }
    }
}

/** The treatments for [text]: shadow, outline, label… */
@Composable
fun StyleChoices(text: TextOverlay, onChange: (TextOverlay) -> Unit) {
    LazyRow(state = rememberTickingListState(), contentPadding = PaddingValues(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        items(TEXT_STYLES, key = { it.first.name }) { (style, name) ->
            Chip(tr(name), text.style == style, { onChange(text.copy(style = style)) })
        }
    }
}
