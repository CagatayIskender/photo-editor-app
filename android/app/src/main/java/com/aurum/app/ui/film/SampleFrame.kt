package com.aurum.app.ui.film

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.aurum.app.imaging.SampleGallery
import com.aurum.app.imaging.SamplePhoto
import com.aurum.app.ui.common.DevelopingImage
import com.aurum.app.ui.common.LookThumbnail
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.hex
import com.aurum.core.LookRecipe
import com.aurum.core.Tier

/** A sample photo wearing [lookID], or null until it is rendered. */
@Composable
fun rememberSample(gallery: SampleGallery, sample: SamplePhoto, lookID: String?, maxPixelSize: Int): ImageBitmap? {
    val image by produceState(gallery.cached(sample, lookID, maxPixelSize), sample, lookID, maxPixelSize) {
        value = gallery.image(sample, lookID, maxPixelSize)
    }
    return image
}

/**
 * A sample photo wearing a look. It shows the look's colours at once and the
 * picture develops over them when the render is ready. A null [look] shows
 * the photo untouched.
 */
@Composable
fun SampleFrame(gallery: SampleGallery, sample: SamplePhoto, look: LookRecipe?, modifier: Modifier = Modifier, maxPixelSize: Int = 480) {
    val p = LocalPalette.current
    val swatch = look?.swatch?.map(::hex)?.takeIf { it.size >= 2 } ?: listOf(p.surfaceRaised, p.surface)
    val image = rememberSample(gallery, sample, look?.id, maxPixelSize)
    Box(modifier.clipToBounds().background(Brush.linearGradient(swatch))) {
        if (image != null) DevelopingImage(image, Modifier.matchParentSize())
    }
}

/** A look in a Salon row: its name under a sample photo wearing it. */
@Composable
fun SampleLookTile(gallery: SampleGallery, sample: SamplePhoto, look: LookRecipe, modifier: Modifier = Modifier, size: Dp = 84.dp) {
    LookThumbnail(
        name = look.name,
        image = rememberSample(gallery, sample, look.id, 240),
        swatch = look.swatch,
        selected = false,
        premium = look.tier == Tier.member,
        modifier = modifier,
        size = size,
    )
}
