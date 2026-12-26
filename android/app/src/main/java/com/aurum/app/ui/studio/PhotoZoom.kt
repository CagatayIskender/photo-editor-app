package com.aurum.app.ui.studio

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.aurum.app.ui.common.Curves
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

/**
 * How closely the photo is being looked at, and where. Scale 1 is the whole
 * photo; the offset moves its middle away from the middle of the canvas.
 * Everything a finger does lands at once; what happens after it lifts slows
 * to a stop.
 */
@Stable
class PhotoZoom(private val scope: CoroutineScope) {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    /** The canvas, and the whole photo as it fits on it, in pixels. */
    private var viewport = Size.Zero
    private var photo = Size.Zero
    val photoSize: Size get() = photo
    /** The scale at which one pixel of the photo is one pixel of the screen. */
    private var actual = 1f
    var reduceMotion = false

    private var motion: Job? = null
    /** The scale the fingers ask for; the photo resists beyond its limits. */
    private var asked = 1f

    val isZoomed: Boolean get() = scale > 1.01f
    /** Where a double tap goes: the photo's own pixels, and at least twice the fitted size when it has few. */
    private val closeUp get() = actual.coerceIn(2f, 8f)
    private val most get() = max(closeUp * 1.5f, 5f)

    fun layout(viewport: Size, photo: Size, actual: Float) {
        if (viewport == this.viewport && photo == this.photo && actual == this.actual) return
        this.viewport = viewport
        this.photo = photo
        this.actual = actual
        offset = held(offset, scale)
    }

    /** A finger is on the photo: whatever was still moving stops under it. */
    fun hold() {
        motion?.cancel()
        asked = scale
    }

    fun pinch(factor: Float, centroid: Offset, pan: Offset) {
        asked = (asked * factor).coerceIn(0.3f, most * 3)
        val next = when {
            asked < 1f -> 1f - (1f - asked) * 0.35f
            asked > most -> most * (1f + (asked / most - 1f) * 0.15f)
            else -> asked
        }
        val focus = centroid - Offset(viewport.width / 2, viewport.height / 2)
        offset = focus - (focus - offset) * (next / scale) + pan
        scale = next
    }

    fun pan(by: Offset) {
        offset = held(offset + by, scale)
    }

    /** Fingers are off: back inside the limits, or coasting on. */
    fun release(velocity: Offset) {
        val target = scale.coerceIn(1f, most)
        val rest = held(offset, target)
        if (target != scale || (rest - offset).getDistance() > 0.5f) return glideTo(target, rest)
        if (reduceMotion || velocity.getDistance() < 120f) return
        motion = scope.launch {
            AnimationState(Offset.VectorConverter, offset, velocity).animateDecay(exponentialDecay(frictionMultiplier = 1.4f)) {
                offset = held(value, scale)
                // Both edges reached: nothing left to coast to.
                if (abs(offset.x - value.x) > 1f && abs(offset.y - value.y) > 1f) cancelAnimation()
            }
        }
    }

    /** From the whole photo to its actual size around [point], and back. */
    fun toggle(point: Offset = Offset(viewport.width / 2, viewport.height / 2)) {
        if (isZoomed) return fit()
        hold()
        val focus = point - Offset(viewport.width / 2, viewport.height / 2)
        glideTo(closeUp, held(focus - (focus - offset) * (closeUp / scale), closeUp))
    }

    fun fit() {
        hold()
        if (scale != 1f || offset != Offset.Zero) glideTo(1f, Offset.Zero)
    }

    /** The part of the photo in view, 0...1. */
    val visible: Rect
        get() {
            if (photo.isEmpty()) return Rect(0f, 0f, 1f, 1f)
            val w = photo.width * scale
            val h = photo.height * scale
            val left = (w - viewport.width) / 2 - offset.x
            val top = (h - viewport.height) / 2 - offset.y
            return Rect(
                (left / w).coerceIn(0f, 1f), (top / h).coerceIn(0f, 1f),
                ((left + viewport.width) / w).coerceIn(0f, 1f), ((top + viewport.height) / h).coerceIn(0f, 1f),
            )
        }

    /** A point on the canvas as a point on the fitted photo, in pixels from its top left. */
    fun onPhoto(point: Offset): Offset {
        val middle = Offset(viewport.width / 2, viewport.height / 2)
        return (point - middle - offset) / scale + Offset(photo.width / 2, photo.height / 2)
    }

    private fun held(o: Offset, s: Float): Offset {
        val x = max(0f, (photo.width * s - viewport.width) / 2)
        val y = max(0f, (photo.height * s - viewport.height) / 2)
        return Offset(o.x.coerceIn(-x, x), o.y.coerceIn(-y, y))
    }

    private fun glideTo(toScale: Float, toOffset: Offset) {
        motion?.cancel()
        if (reduceMotion) {
            scale = toScale
            offset = toOffset
            return
        }
        val fromScale = scale
        val fromOffset = offset
        motion = scope.launch {
            animate(0f, 1f, animationSpec = tween(520, easing = Curves.settle)) { t, _ ->
                scale = fromScale + (toScale - fromScale) * t
                offset = fromOffset + (toOffset - fromOffset) * t
            }
        }
    }
}
