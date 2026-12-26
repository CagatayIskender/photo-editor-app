package com.aurum.app.ui.templates

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.aurum.app.imaging.SampleGallery
import com.aurum.app.imaging.SamplePhoto
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.hex
import com.aurum.core.AnimatedEffect
import com.aurum.core.TemplateDefinition
import com.aurum.core.TemplatePreview
import com.aurum.core.Transition
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** One clock for every card on the page, so many previews cost one frame callback. It stands still with reduced motion. */
@Composable
fun rememberPreviewClock(): LongState {
    val reduce = LocalReduceMotion.current
    val clock = remember { mutableLongStateOf(0L) }
    LaunchedEffect(reduce) {
        if (!reduce) while (true) withFrameNanos { clock.longValue = it }
    }
    return clock
}

/** Which bundled photos a card cuts between, so cards side by side and one above the other start on different ones. */
fun previewPhotos(cardIndex: Int): List<SamplePhoto> = List(PHOTOS_PER_CARD) { SamplePhoto.at((cardIndex % 2) * 3 + cardIndex / 2 + it) }

/**
 * A template playing silently on its card: its own cuts, transitions, look
 * and effects over the bundled photos. There is no video file and no decoder
 * behind it; the look is rendered once per photo and the rest is drawn, so
 * scrolling stays smooth and a changed template changes its preview.
 */
@Composable
fun TemplatePreviewPicture(
    template: TemplateDefinition,
    gallery: SampleGallery,
    photos: List<SamplePhoto>,
    swatch: List<String>,
    clock: LongState,
    modifier: Modifier = Modifier,
) {
    val preview = remember(template) { TemplatePreview(template, photos.size) }
    val pictures = remember(template, photos) {
        mutableStateListOf<ImageBitmap?>().apply { addAll(photos.map { gallery.cached(it, template.lookID, PREVIEW_PIXELS) }) }
    }
    LaunchedEffect(template, photos) {
        for ((i, photo) in photos.withIndex()) if (pictures[i] == null) {
            // Uploaded ahead of the first frame that shows it.
            pictures[i] = gallery.image(photo, template.lookID, PREVIEW_PIXELS)?.also { it.asAndroidBitmap().prepareToDraw() }
        }
    }
    // Starts from the first cut once every picture is there; until then the first one stands still.
    val ready = pictures.all { it != null }
    val start = remember(ready) { longArrayOf(-1L) }
    val colors = swatch.map(::hex).let { if (it.size >= 2) it else listOf(Color(0xFF232326), Color(0xFF17171A)) }
    Box(modifier.clipToBounds().background(Brush.linearGradient(colors))) {
        Canvas(Modifier.matchParentSize()) {
            val now = clock.longValue
            if (!ready || now == 0L) {
                pictures[0]?.let { picture(it, 1.0, 0f, 0f, 1f) }
                return@Canvas
            }
            if (start[0] < 0) start[0] = now
            val t = (now - start[0]) / 1e9
            drawPreview(preview.frame(t), t) { pictures[it] }
        }
    }
}

private fun DrawScope.drawPreview(frame: TemplatePreview.Frame, t: Double, picture: (Int) -> ImageBitmap?) {
    val fx = frame.effects
    // A shaken or pulsing camera moves in, so the edges never show.
    val camera = maxOf(fx.zoom, 1 + max(abs(fx.offsetX), abs(fx.offsetY)) * 2, 1.0)
    val dx = (fx.offsetX * size.width).toFloat()
    val dy = (fx.offsetY * size.height).toFloat()
    val light = if (abs(fx.exposure - 1) < 0.004) null else ColorFilter.colorMatrix(
        ColorMatrix().apply { val e = fx.exposure.toFloat(); setToScale(e, e, e, 1f) },
    )
    val p = frame.progress.toFloat()
    val into = picture(frame.picture) ?: return
    val out = frame.outgoing?.let(picture)
    fun incoming(alpha: Float = 1f, x: Float = 0f) = picture(into, frame.scale * camera, dx + x, dy, alpha, light)
    fun outgoing(alpha: Float = 1f, x: Float = 0f, closer: Double = 1.0) {
        if (out != null) picture(out, frame.outgoingScale * camera * closer, dx + x, dy, alpha, light)
    }
    when (frame.transition) {
        Transition.Cut -> incoming()
        is Transition.Dissolve -> { outgoing(); incoming(p) }
        is Transition.DipToBlack -> {
            drawRect(Color.Black)
            if (p < 0.5f) outgoing(1 - p * 2) else incoming(p * 2 - 1)
        }
        is Transition.Slide -> {
            val edge = size.width * (1 - p * p * (3 - 2 * p))
            clipRect(right = edge) { outgoing(x = edge - size.width) }
            clipRect(left = edge) { incoming(x = edge) }
        }
        is Transition.Zoom -> { outgoing(closer = 1 + 0.25 * p); incoming(p) }
    }

    if (fx.tracking > 0.02) tape(into, frame.scale * camera, fx, t, light)
    if (fx.leak > 0.02) {
        val at = Offset(size.width * fx.leakPosition.toFloat(), size.height * 0.96f)
        val strength = (fx.leak.coerceAtMost(1.0) * 0.6).toFloat()
        drawRect(Brush.radialGradient(listOf(Color(1f, 0.62f, 0.24f, strength), Color(0.94f, 0.32f, 0.26f, strength * 0.5f), Color.Transparent), at, size.height * 0.75f), blendMode = BlendMode.Screen)
    }
    if (fx.glitter > 0.02) sparkles(fx.glitter, t)
}

/** Aspect fill, [scale] closer around the centre, moved by [dx] and [dy] pixels. */
private fun DrawScope.picture(image: ImageBitmap, scale: Double, dx: Float, dy: Float, alpha: Float, filter: ColorFilter? = null) {
    val s = max(size.width / image.width, size.height / image.height) * scale.toFloat()
    val w = image.width * s
    val h = image.height * s
    // Placed between whole pixels, or the slow push would tremble.
    drawContext.canvas.save()
    drawContext.transform.translate((size.width - w) / 2 + dx, (size.height - h) / 2 + dy)
    drawContext.transform.scale(s, s, Offset.Zero)
    drawImage(image, dstOffset = IntOffset.Zero, dstSize = IntSize(image.width, image.height), alpha = alpha.coerceIn(0f, 1f), colorFilter = filter)
    drawContext.canvas.restore()
}

/** Two or three bands of the picture slip sideways, a new set on every frame of tape. */
private fun DrawScope.tape(image: ImageBitmap, scale: Double, fx: AnimatedEffect.Sample, t: Double, filter: ColorFilter?) {
    val frame = floor(t * 24)
    for (i in 0 until 3) {
        val height = size.height * (0.02f + 0.07f * chance(frame, i * 3.1))
        val top = chance(frame, i * 3.1 + 1) * (size.height - height)
        val shift = size.width * (fx.tracking * (0.015 + 0.035 * chance(frame, i * 3.1 + 2))).toFloat() * if (i % 2 == 0) 1 else -1
        clipRect(top = top, bottom = top + height) { picture(image, scale, shift, 0f, 1f, filter) }
    }
}

private fun DrawScope.sparkles(density: Double, t: Double) {
    val frame = floor(t * 12)
    repeat((density * 34).roundToInt()) { i ->
        val at = Offset(size.width * chance(frame, i * 2.7), size.height * 0.85f * chance(frame, i * 2.7 + 1))
        val k = chance(frame, i * 2.7 + 2)
        drawCircle(Color(1f, 0.95f, 0.82f, 0.25f + 0.65f * k), radius = size.width * (0.002f + 0.006f * k * k), center = at, blendMode = BlendMode.Plus)
    }
}

/** An even, repeatable 0...1 for a frame. */
private fun chance(frame: Double, salt: Double): Float {
    val x = kotlin.math.sin(frame * 12.9898 + salt * 78.233) * 43758.5453
    return (x - floor(x)).toFloat()
}

private const val PHOTOS_PER_CARD = 4
/** The pictures' longest side: sharp enough for a card in two columns. */
private const val PREVIEW_PIXELS = 600
