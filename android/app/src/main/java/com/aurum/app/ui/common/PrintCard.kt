package com.aurum.app.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.core.NormalizedRect
import kotlin.math.roundToInt

@Composable
private fun Finished(picture: ImageBitmap, window: NormalizedRect, modifier: Modifier, maxWidth: Dp, maxHeight: Dp, colorFilter: ColorFilter?) {
    val ratio = picture.width.toFloat() / picture.height.coerceAtLeast(1)
    Canvas(modifier.width(min(maxWidth, maxHeight * ratio)).aspectRatio(ratio)) {
        val whole = IntSize(size.width.roundToInt(), size.height.roundToInt())
        drawImage(picture, dstSize = whole, filterQuality = FilterQuality.High)
        if (colorFilter != null) {
            val left = size.width * window.x.toFloat()
            val top = size.height * window.y.toFloat()
            clipRect(left, top, left + size.width * window.width.toFloat(), top + size.height * window.height.toFloat()) {
                drawImage(picture, dstSize = whole, colorFilter = colorFilter, filterQuality = FilterQuality.High)
            }
        }
    }
}

/** A picture as a paper print with an ivory border, as large as fits. Any shape of photo keeps its proportions. */
@Composable
fun PrintCard(
    picture: ImageBitmap,
    modifier: Modifier = Modifier,
    maxWidth: Dp,
    maxHeight: Dp,
    border: Dp = 5.dp,
    colorFilter: ColorFilter? = null,
    /** Where the photo is, when [picture] already has its own paper or film. It then gets no border, and [colorFilter] keeps to the photo. */
    window: NormalizedRect? = null,
) {
    if (window != null) {
        Finished(picture, window, modifier, maxWidth, maxHeight, colorFilter)
        return
    }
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
