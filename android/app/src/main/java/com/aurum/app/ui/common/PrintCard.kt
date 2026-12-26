package com.aurum.app.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.aurum.app.ui.theme.LocalPalette

/** A picture as a paper print with an ivory border, as large as fits. Any shape of photo keeps its proportions. */
@Composable
fun PrintCard(
    picture: ImageBitmap,
    modifier: Modifier = Modifier,
    maxWidth: Dp,
    maxHeight: Dp,
    border: Dp = 5.dp,
    colorFilter: ColorFilter? = null,
) {
    val ratio = picture.width.toFloat() / picture.height.coerceAtLeast(1)
    val width = min(maxWidth - border * 2, (maxHeight - border * 2) * ratio)
    Image(
        picture, contentDescription = null, contentScale = ContentScale.Crop, colorFilter = colorFilter,
        modifier = modifier
            .background(LocalPalette.current.textPrimary, RoundedCornerShape(3.dp))
            .padding(border)
            .widthIn(max = width)
            .aspectRatio(ratio),
    )
}
