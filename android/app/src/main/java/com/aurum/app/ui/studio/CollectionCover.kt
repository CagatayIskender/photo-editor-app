package com.aurum.app.ui.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.aurum.app.R
import com.aurum.app.l10n.capitals
import com.aurum.app.ui.common.DevelopingImage
import com.aurum.app.ui.common.FilmStock
import com.aurum.app.ui.common.SkeletonBlock
import com.aurum.app.ui.theme.AurumFonts
import com.aurum.app.ui.theme.LocalPalette

private val Bodoni = FontFamily(Font(R.font.bodoni_moda_medium))
private val Cormorant = FontFamily(Font(R.font.cormorant_garamond_medium_italic))
private val Ivory = Color(0xFFF4EFE6)
private val Ink = Color(0xFF16171A)

/**
 * A collection as a film poster: the person's own photo in the look that says
 * most about it, lettered and framed in the manner of the collection. The
 * drawing is in hundredths of the poster's width, so it is the same at any size.
 *
 * Matches `CollectionCover.swift`: change both together.
 */
@Composable
fun CollectionCover(
    id: String,
    title: String,
    /** What stands under the title: how many looks there are, or the one the photo wears. */
    credit: String,
    isWorn: Boolean,
    pictures: List<ImageBitmap?>,
    width: Dp,
) {
    val u = width / 100
    val art = CoverArt(title, credit, isWorn, width)
    Box(Modifier.size(width, width * 1.5f).clip(RoundedCornerShape(u * 3)).background(Color.Black)) {
        when (id) {
            "__six" -> {
                Column(Modifier.fillMaxSize().film(u).padding(horizontal = u * 12).padding(top = u * 4), verticalArrangement = Arrangement.spacedBy(u * 2.5f)) {
                    for (row in 0..2) Row(horizontalArrangement = Arrangement.spacedBy(u * 2.5f)) {
                        for (column in 0..1) Picture(pictures.getOrNull(row * 2 + column), Modifier.weight(1f).height(u * 31).clip(RoundedCornerShape(u)))
                    }
                }
                art.Billing(Modifier.align(Alignment.BottomCenter).padding(horizontal = u * 13).padding(bottom = u * 7), Lettering(AurumFonts.display, 15f, lines = 1), FilmStock.edgePrint, Alignment.CenterHorizontally)
            }
            // A frame between its perforations, with light in the film.
            "film-analog" -> {
                Box(Modifier.fillMaxSize().film(u).padding(horizontal = u * 11)) {
                    Picture(pictures.firstOrNull(), Modifier.fillMaxSize())
                    Shade(0.5f)
                }
                art.Billing(Modifier.align(Alignment.BottomStart).padding(horizontal = u * 16).padding(bottom = u * 8), Lettering(AurumFonts.display, 21f), Ivory)
            }
            // A still in widescreen, with the title where the subtitles go.
            "cinematic" -> {
                Picture(pictures.firstOrNull(), Modifier.fillMaxWidth().padding(top = u * 14).height(u * 86))
                art.Billing(
                    Modifier.align(Alignment.BottomCenter).padding(horizontal = u * 7).padding(bottom = u * 13),
                    Lettering(AurumFonts.roman, 15f, spacing = 0.16f, lines = 1, isCapitals = true), Ivory, Alignment.CenterHorizontally,
                )
            }
            "noir" -> {
                Picture(pictures.firstOrNull(), Modifier.fillMaxSize())
                Shade(0.6f)
                art.Billing(Modifier.align(Alignment.BottomStart).padding(horizontal = u * 9).padding(bottom = u * 9), Lettering(Bodoni, 40f), Color.White)
            }
            // Sinks into its own mist.
            "haze" -> {
                Picture(pictures.firstOrNull(), Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.42f to MIST.copy(alpha = 0f), 0.68f to MIST.copy(alpha = 0.82f), 0.8f to MIST)))
                art.Billing(Modifier.align(Alignment.BottomCenter).padding(horizontal = u * 8).padding(bottom = u * 9), Lettering(Cormorant, 24f, isItalic = true), Ink, Alignment.CenterHorizontally)
            }
            "glow" -> {
                Picture(pictures.firstOrNull(), Modifier.fillMaxSize())
                Shade(0.55f)
                Box(Modifier.fillMaxSize().drawBehind {
                    val at = Offset(size.width * 0.5f, size.height * 0.86f)
                    drawCircle(Brush.radialGradient(listOf(Color(0x73FFB45A), Color.Transparent), at, size.width * 0.62f), size.width * 0.62f, at)
                })
                art.Billing(Modifier.align(Alignment.BottomCenter).padding(horizontal = u * 8).padding(bottom = u * 9), Lettering(AurumFonts.display, 22f, isItalic = true), Color(0xFFFFEFD2), Alignment.CenterHorizontally)
            }
            // On a picture tube, its colours out of register.
            "retro" -> {
                Box(Modifier.fillMaxSize().padding(u * 3).clip(RoundedCornerShape(u * 9))) {
                    Picture(pictures.firstOrNull(), Modifier.fillMaxSize())
                    Shade(0.6f)
                    Box(Modifier.fillMaxSize().drawBehind {
                        val line = size.width * 0.012f
                        var y = 0f
                        while (y < size.height) {
                            drawRect(Color.Black.copy(alpha = 0.22f), Offset(0f, y), Size(size.width, line))
                            y += line * 2
                        }
                    })
                }
                val place = Modifier.align(Alignment.BottomStart).padding(horizontal = u * 12).padding(bottom = u * 11)
                val letters = Lettering(AurumFonts.text, 21f, weight = FontWeight.SemiBold)
                art.Title(Modifier.offset(x = -u * 1.1f).then(place), letters, Color(0xB3FF3B4E))
                art.Title(Modifier.offset(x = u * 1.1f).then(place), letters, Color(0xB338D6FF))
                art.Billing(place, letters, Ivory)
            }
            // A travel poster: a picture above, sun-bleached paper below.
            "riviera" -> {
                Box(Modifier.fillMaxSize().background(PAPER).padding(u * 6)) {
                    Picture(pictures.firstOrNull(), Modifier.fillMaxWidth().height(u * 90))
                }
                art.Billing(
                    Modifier.align(Alignment.BottomCenter).padding(horizontal = u * 7).padding(bottom = u * 9),
                    Lettering(AurumFonts.roman, 20f, spacing = 0.08f, lines = 1, isCapitals = true), Color(0xFF17506B), Alignment.CenterHorizontally,
                )
            }
            "nocturne" -> {
                Picture(pictures.firstOrNull(), Modifier.fillMaxSize())
                Shade(0.75f, Color(0xFF0A0A1E))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x8C0A0A1E), 0.4f to Color(0x000A0A1E))))
                // A thin moon.
                Box(Modifier.fillMaxSize().drawBehind {
                    val moon = Path().apply {
                        addOval(Rect(Offset(size.width * 0.8f, size.width * 0.19f), size.width * 0.085f))
                    }
                    val bite = Path().apply {
                        addOval(Rect(Offset(size.width * 0.765f, size.width * 0.175f), size.width * 0.078f))
                    }
                    drawPath(Path.combine(PathOperation.Difference, moon, bite), Ivory)
                })
                art.Billing(Modifier.align(Alignment.BottomStart).padding(horizontal = u * 9).padding(bottom = u * 9), Lettering(AurumFonts.roman, 26f), Ivory)
            }
            // White light going in, colours coming out.
            "prism" -> {
                Picture(pictures.firstOrNull(), Modifier.fillMaxSize())
                Shade(0.6f)
                Column(Modifier.align(Alignment.BottomStart).padding(horizontal = u * 9).padding(bottom = u * 9), verticalArrangement = Arrangement.spacedBy(u * 4)) {
                    Box(Modifier.fillMaxWidth().height(u * 1.2f).background(Brush.horizontalGradient(SPECTRUM)))
                    art.Billing(Modifier, Lettering(AurumFonts.text, 19f, weight = FontWeight.Medium), Color.White)
                }
            }
            else -> {
                if (pictures.size > 1) {
                    // One photo through the year.
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(u * 0.8f)) {
                        pictures.forEachIndexed { i, picture ->
                            Picture(picture, Modifier.weight(1f).fillMaxHeight(), slice = i to pictures.size)
                        }
                    }
                } else {
                    Picture(pictures.firstOrNull(), Modifier.fillMaxSize())
                }
                Shade(0.65f)
                art.Billing(Modifier.align(Alignment.BottomCenter).padding(horizontal = u * 8).padding(bottom = u * 9), Lettering(AurumFonts.display, 22f), Ivory, Alignment.CenterHorizontally)
            }
        }
        Box(Modifier.fillMaxSize().border(0.5.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(u * 3)))
    }
}

private val MIST = Color(0xFFDFE1E3)
private val PAPER = Color(0xFFF1E6CD)
private val SPECTRUM = listOf(Color(0xFFFF5A5A), Color(0xFFFFB03A), Color(0xFFFFF06A), Color(0xFF5CE08A), Color(0xFF4CB6FF), Color(0xFFB07BFF))

/** How a title is set. [size] is in hundredths of the poster's width, and shrinks until the title fits. */
private class Lettering(
    val family: FontFamily, val size: Float, val weight: FontWeight = FontWeight.Medium, val spacing: Float = 0f,
    val lines: Int = 2, val isItalic: Boolean = false, val isCapitals: Boolean = false,
)

private class CoverArt(val title: String, val credit: String, val isWorn: Boolean, val width: Dp) {
    @Composable
    fun Billing(modifier: Modifier, letters: Lettering, ink: Color, align: Alignment.Horizontal = Alignment.Start) {
        val u = width / 100
        Column(modifier, horizontalAlignment = align, verticalArrangement = Arrangement.spacedBy(u * 2.5f)) {
            Title(Modifier, letters, ink, align)
            Credit(ink)
        }
    }

    /** The title alone, standing where it does above its credit. */
    @Composable
    fun Title(modifier: Modifier, letters: Lettering, ink: Color) {
        val u = width / 100
        Column(modifier, verticalArrangement = Arrangement.spacedBy(u * 2.5f)) {
            Title(Modifier, letters, ink, Alignment.Start)
            Credit(Color.Transparent)
        }
    }

    @Composable
    private fun Title(modifier: Modifier, letters: Lettering, ink: Color, align: Alignment.Horizontal) {
        val text = if (letters.isCapitals) capitals(title) else title
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        BoxWithConstraints(modifier) {
            val room = constraints.maxWidth
            val style = remember(text, room, density, letters.size, letters.family) {
                fun at(size: Float) = TextStyle(
                    fontFamily = letters.family, fontWeight = letters.weight, letterSpacing = letters.spacing.em, lineHeight = 1.04.em,
                    fontStyle = if (letters.isItalic) FontStyle.Italic else FontStyle.Normal,
                    // Lettering belongs to the poster, so it follows the poster's size and not the reader's.
                    fontSize = with(density) { (width * size / 100).toSp() },
                )
                var size = letters.size
                while (size > 7f) {
                    val style = at(size)
                    val isWhole = text.split(' ').all { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width <= room }
                    if (isWhole && measurer.measure(text, style, constraints = Constraints(maxWidth = room)).lineCount <= letters.lines) break
                    size *= 0.95f
                }
                at(size)
            }
            Text(text, style = style, color = ink, maxLines = letters.lines, textAlign = if (align == Alignment.Start) TextAlign.Start else TextAlign.Center)
        }
    }

    @Composable
    private fun Credit(ink: Color) {
        val u = width / 100
        val size = with(LocalDensity.current) { maxOf(width * 0.07f, 10.dp).toSp() }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u * 3)) {
            if (isWorn) Box(Modifier.size(u * 4).clip(CircleShape).background(if (ink == Color.Transparent) ink else LocalPalette.current.accent))
            Text(credit, fontFamily = AurumFonts.text, fontWeight = FontWeight.Medium, fontSize = size, color = ink.copy(alpha = ink.alpha * 0.86f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The photo once it has developed. [slice] shows one upright strip of it: which, out of how many. */
@Composable
private fun Picture(picture: ImageBitmap?, modifier: Modifier, slice: Pair<Int, Int>? = null) {
    when {
        picture == null -> SkeletonBlock(modifier, 0.dp)
        slice != null -> {
            val (index, count) = slice
            val part = remember(picture, slice) {
                val w = picture.width / count
                BitmapPainter(picture, IntOffset(w * index, 0), IntSize(w, picture.height))
            }
            Image(part, null, modifier, contentScale = ContentScale.Crop)
        }
        else -> DevelopingImage(picture, modifier)
    }
}

/** Darkens the foot of the picture, so its lettering can be read on any photo. */
@Composable
private fun BoxScope.Shade(strength: Float, colour: Color = Color.Black) = Box(
    Modifier.matchParentSize().background(
        Brush.verticalGradient(0.38f to colour.copy(alpha = 0f), 0.72f to colour.copy(alpha = strength), 1f to colour.copy(alpha = (strength + 0.25f).coerceAtMost(1f))),
    ),
)

/** Film base with its holes along both sides. */
private fun Modifier.film(u: Dp): Modifier = drawBehind { perforations(u.toPx()) }

private fun DrawScope.perforations(u: Float) {
    drawRect(FilmStock.base)
    val pitch = u * 11.54f
    val hole = Size(u * 4.4f, u * 5.6f)
    var y = pitch / 2 - hole.height / 2
    while (y < size.height) {
        for (x in listOf(u * 3.3f, size.width - u * 3.3f - hole.width)) drawRoundRect(Color(0xFF0B0B0C), Offset(x, y), hole, CornerRadius(u * 1.2f))
        y += pitch
    }
}
