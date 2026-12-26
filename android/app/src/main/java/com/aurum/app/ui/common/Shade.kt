package com.aurum.app.ui.common

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Darkens the foot of a picture under the words on it. The shade is as tall as
 * the words and fades out [lead] above them, so it still covers them when large
 * text makes them taller. At their first line it is dark enough for ivory text
 * on a white photo.
 */
fun Modifier.captionShade(color: Color, lead: Dp = 72.dp): Modifier = drawBehind {
    val top = lead.toPx()
    val rest = size.height - top
    drawRect(
        Brush.verticalGradient(
            0f to Color.Transparent,
            top / size.height to color.copy(alpha = 0.62f),
            (top + rest * 0.45f) / size.height to color.copy(alpha = 0.74f),
            1f to color.copy(alpha = 0.95f),
        ),
    )
}.padding(top = lead)
