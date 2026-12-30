package com.aurum.app.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

// The film vocabulary, matching FilmMotion.swift: an iris that opens the app,
// strips that coast to a stop, pictures that develop, and a sweep of light
// that carries one look into the next. Everything decelerates to rest.

/** The curves every AURUM animation uses. They start at once and slow to a stop without a bounce. */
object Curves {
    /** Small state changes. */
    val glide = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    /** Entrances and reveals: most of the way in the first third, then a slow arrival. */
    val settle = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    /** Film travelling through the gate, or a strip running to a stop. */
    val coast = CubicBezierEasing(0.1f, 0.82f, 0.17f, 1f)

    const val settleMillis = 1000
    const val coastMillis = 1500
}

// ---------------------------------------------------------------- iris

private const val BLADES = 8

/** The corners of the iris opening. [openness] 0 is shut; at 1 the opening clears the frame. */
private fun irisCorners(size: Size, openness: Float): List<Offset> {
    val step = (2 * PI / BLADES).toFloat()
    // The flat sides sit closer to the centre than the corners do.
    val reach = hypot(size.width, size.height) / 2 / cos(step / 2) * 1.02f
    val radius = max(openness, 0.0001f) * reach
    val turn = openness * 0.9f
    return List(BLADES) { i ->
        val angle = i * step + turn
        Offset(size.width / 2 + cos(angle) * radius, size.height / 2 + sin(angle) * radius)
    }
}

/**
 * The opening title: the wordmark gathers, then a camera iris opens onto the
 * app and slows to a stop. It takes no touches, so the app underneath is
 * usable from the first frame. Skipped with reduced motion.
 */
@Composable
fun OpeningTitle(title: String) {
    val reduce = LocalReduceMotion.current
    var finished by rememberSaveable { mutableStateOf(reduce) }
    if (finished) return
    val p = LocalPalette.current
    val gather = remember { Animatable(0f) }
    val leave = remember { Animatable(0f) }
    val open = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        launch { gather.animateTo(1f, tween(Curves.settleMillis, easing = Curves.settle)) }
        delay(700)
        launch { leave.animateTo(1f, tween(350)) }
        open.animateTo(1f, tween(Curves.coastMillis, easing = Curves.coast))
        finished = true
    }
    Box(Modifier.fillMaxSize().clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val corners = irisCorners(size, open.value)
            val cover = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(Offset.Zero, size))
                moveTo(corners[0].x, corners[0].y)
                corners.drop(1).forEach { lineTo(it.x, it.y) }
                close()
            }
            drawPath(cover, p.background)
            val length = hypot(size.width, size.height)
            val blade = p.accent.copy(alpha = 0.12f + 0.43f * leave.value)
            corners.forEachIndexed { i, corner ->
                val next = corners[(i + 1) % BLADES]
                val d = next - corner
                val far = corner + d / max(d.getDistance(), 1e-6f) * length
                drawLine(blade, corner, far, strokeWidth = 0.75.dp.toPx())
            }
        }
        Row(
            Modifier.graphicsLayer {
                alpha = gather.value * (1f - leave.value)
                val s = 1f + 0.12f * leave.value
                scaleX = s
                scaleY = s
            },
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            val middle = (title.length - 1) / 2f
            title.forEachIndexed { i, letter ->
                Text(
                    letter.toString(), style = AurumType.display, color = p.textPrimary,
                    modifier = Modifier.graphicsLayer { translationX = (i - middle) * 21.dp.toPx() * (1f - gather.value) },
                )
            }
        }
    }
}

// ---------------------------------------------------------------- rising text

/** A line of type that rises from behind its own baseline and settles. Only fades with reduced motion. */
fun Modifier.aurumRisingText(index: Int = 0, delayMillis: Int = 0): Modifier = composed {
    val reduce = LocalReduceMotion.current
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(
            1f,
            if (reduce) tween(200) else tween(Curves.settleMillis, delayMillis + index * 90, Curves.settle),
        )
    }
    clipToBounds().graphicsLayer {
        if (reduce) alpha = progress.value else translationY = size.height * 1.05f * (1f - progress.value)
    }
}

// ---------------------------------------------------------------- developing pictures

/** Grey and dark at 0, the finished picture at 1. */
fun developingFilter(amount: Float): ColorFilter? {
    if (amount >= 1f) return null
    val matrix = ColorMatrix().apply { setToSaturation(amount) }
    val lift = -90f * (1f - amount)
    for (row in 0..2) matrix[row, 4] = lift
    return ColorFilter.colorMatrix(matrix)
}

/** A cropped picture that comes up as if in the developer the first time it is shown. */
@Composable
fun DevelopingImage(image: ImageBitmap, modifier: Modifier = Modifier) {
    val reduce = LocalReduceMotion.current
    val amount = remember(image) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(image) { amount.animateTo(1f, tween(Curves.settleMillis, easing = Curves.settle)) }
    Image(
        image, contentDescription = null, contentScale = ContentScale.Crop,
        colorFilter = developingFilter(amount.value),
        modifier = modifier.graphicsLayer { alpha = (0.2f + amount.value).coerceAtMost(1f) },
    )
}

// ---------------------------------------------------------------- light sweep

/**
 * Wipes the content away behind one soft moving edge: whole at 0, gone at 1.
 * [progress] is read while drawing, so a sweep never recomposes.
 */
fun Modifier.sweepAway(towardsStart: Boolean, progress: () -> Float): Modifier =
    drawWithContent {
        // The mask is cut inside a layer of its own, so it never erases what lies underneath.
        val canvas = drawContext.canvas
        canvas.saveLayer(size.toRect(), Paint())
        drawContent()
        val softness = 0.16f
        val front = (1f - progress()) * (1f + softness)
        val solid = (front - softness).coerceIn(0f, 1f)
        val clear = front.coerceIn(0f, 1f)
        val stops = if (towardsStart) {
            arrayOf(0f to Color.Black, solid to Color.Black, clear to Color.Transparent, 1f to Color.Transparent)
        } else {
            arrayOf(0f to Color.Transparent, 1f - clear to Color.Transparent, 1f - solid to Color.Black, 1f to Color.Black)
        }
        drawRect(Brush.horizontalGradient(*stops), blendMode = BlendMode.DstIn)
        canvas.restore()
    }

/** The thin line of light at the edge of a [sweepAway], fading as it slows. */
fun Modifier.sweepLight(towardsStart: Boolean, accent: Color, progress: () -> Float): Modifier = drawBehind {
    val t = progress()
    if (t <= 0f || t >= 1f) return@drawBehind
    val x = size.width * if (towardsStart) 1f - t else t
    val fade = 1f - t
    val glow = 14.dp.toPx()
    drawRect(
        Brush.horizontalGradient(listOf(Color.Transparent, accent.copy(alpha = 0.35f * fade), Color.Transparent), x - glow, x + glow),
        topLeft = Offset(x - glow, 0f), size = Size(glow * 2, size.height),
    )
    drawLine(
        Brush.verticalGradient(listOf(Color.Transparent, accent.copy(alpha = fade), Color.Transparent)),
        Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5.dp.toPx(),
    )
}

// ---------------------------------------------------------------- film strip

object FilmStock {
    /** The dark amber of processed film base. */
    val base = Color(0xFF33241A)
    /** Edge markings, exposed into the stock. */
    val edgePrint = Color(0xFFD8A24A)
}

/**
 * Film base with sprocket holes along both edges, behind a scrolling row.
 * [scroll] is how far the row has moved in pixels, so the holes travel with
 * it. [height] limits the strip to the top of the element.
 */
fun Modifier.filmBase(hole: Color, margin: Dp, height: Dp = Dp.Unspecified, scroll: () -> Float): Modifier = drawBehind {
    val h = if (height == Dp.Unspecified) size.height else height.toPx()
    drawRect(FilmStock.base, size = Size(size.width, h))
    val pitch = 15.dp.toPx()
    val w = pitch * 0.52f
    val tall = pitch * 0.4f
    val corner = CornerRadius(1.6.dp.toPx())
    clipRect {
        var x = -(scroll() % pitch) - pitch
        while (x < size.width) {
            val left = x + (pitch - w) / 2
            drawRoundRect(hole, Offset(left, (margin.toPx() - tall) / 2), Size(w, tall), corner)
            drawRoundRect(hole, Offset(left, h - (margin.toPx() + tall) / 2), Size(w, tall), corner)
            x += pitch
        }
    }
}
