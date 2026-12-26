package com.aurum.core

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Which part of the crop frame a finger holds: -1 is left or top, 1 is right or bottom, 0 leaves that axis alone. */
enum class CropHandle(val horizontal: Int, val vertical: Int) {
    topLeft(-1, -1), topRight(1, -1), bottomLeft(-1, 1), bottomRight(1, 1),
    left(-1, 0), right(1, 0), top(0, -1), bottom(0, 1);

    val isCorner: Boolean get() = horizontal != 0 && vertical != 0
}

/**
 * The arithmetic behind dragging a crop frame. [CropSpec.rect] lives in the
 * photo before flips and quarter turns; fingers move over the photo as it is
 * shown, after them. Frames here are normalised to the shown photo unless
 * said otherwise. Mirrored in `CropFrame.swift`.
 */
object CropFrame {
    /** The smallest side a frame can be dragged to, as a fraction of the photo. */
    const val MINIMUM_SIDE = 0.1

    /** The crop's frame as it lies over the photo on screen. */
    fun shown(crop: CropSpec): NormalizedRect {
        var r = crop.rect
        if (crop.flipHorizontal) r = r.copy(x = 1 - r.x - r.width)
        if (crop.flipVertical) r = r.copy(y = 1 - r.y - r.height)
        repeat(crop.quarterTurns) { r = NormalizedRect(1 - r.y - r.height, r.x, r.height, r.width) }
        return r
    }

    /** [crop] with its frame moved to [shown], a frame on the photo as displayed. */
    fun placing(shown: NormalizedRect, crop: CropSpec): CropSpec {
        var r = shown
        repeat(crop.quarterTurns) { r = NormalizedRect(r.y, 1 - r.x - r.width, r.height, r.width) }
        if (crop.flipVertical) r = r.copy(y = 1 - r.y - r.height)
        if (crop.flipHorizontal) r = r.copy(x = 1 - r.x - r.width)
        return crop.copy(rect = r)
    }

    /** Width over height of the whole photo as displayed. */
    fun shownRatio(crop: CropSpec, source: PixelSize): Double =
        if (crop.quarterTurns % 2 == 0) source.aspectRatio else 1 / source.aspectRatio

    /** The frame's width over its height in normalised units that the aspect holds it to, or null when free. */
    fun lock(crop: CropSpec, source: PixelSize): Double? = when (crop.aspect) {
        AspectPreset.free -> null
        AspectPreset.original -> 1.0
        else -> crop.aspect.ratio?.let { it / shownRatio(crop, source) }
    }

    /** The largest frame of shape [lock], as near to [centre] as the photo allows. */
    fun largest(lock: Double, centre: NormalizedPoint = NormalizedPoint.center): NormalizedRect {
        val w = min(1.0, lock)
        val h = w / lock
        return inside(NormalizedRect(centre.x - w / 2, centre.y - h / 2, w, h))
    }

    fun moved(frame: NormalizedRect, dx: Double, dy: Double): NormalizedRect =
        inside(frame.copy(x = frame.x + dx, y = frame.y + dy))

    /** Drags [handle] by ([dx], [dy]); the opposite corner or side stays where it is. */
    fun resized(frame: NormalizedRect, handle: CropHandle, dx: Double, dy: Double, lock: Double?, shownRatio: Double): NormalizedRect {
        val h = handle.horizontal
        val v = handle.vertical
        val roomX = if (h > 0) 1 - frame.x else frame.x + frame.width
        val roomY = if (v > 0) 1 - frame.y else frame.y + frame.height
        val width: Double
        val height: Double
        if (lock == null) {
            width = if (h == 0) frame.width else hold(frame.width + h * dx, roomX)
            height = if (v == 0) frame.height else hold(frame.height + v * dy, roomY)
        } else {
            // The finger's travel along the frame's diagonal, measured in the photo's true proportions.
            val w = frame.height * lock
            val wide = w * shownRatio
            val along = h * dx * shownRatio * wide + v * dy * frame.height
            val wanted = 1 + along / (wide * wide + frame.height * frame.height)
            val most = min(roomX / w, roomY / frame.height)
            val least = min(max(MINIMUM_SIDE / w, MINIMUM_SIDE / frame.height), most)
            val scale = wanted.coerceIn(least, most)
            width = w * scale
            height = frame.height * scale
        }
        return NormalizedRect(
            if (h < 0) frame.x + frame.width - width else frame.x,
            if (v < 0) frame.y + frame.height - height else frame.y,
            width, height,
        )
    }

    /** Grows or shrinks the frame around its middle, keeping its shape. */
    fun scaled(frame: NormalizedRect, factor: Double): NormalizedRect {
        val most = min(1 / frame.width, 1 / frame.height)
        val least = min(max(MINIMUM_SIDE / frame.width, MINIMUM_SIDE / frame.height), most)
        val s = factor.coerceIn(least, most)
        val w = frame.width * s
        val h = frame.height * s
        return inside(NormalizedRect(frame.x + (frame.width - w) / 2, frame.y + (frame.height - h) / 2, w, h))
    }

    /** How many sides of the frame rest against the edge of the photo. */
    fun sidesAtEdge(frame: NormalizedRect): Int {
        val e = 1e-6
        return listOf(frame.x < e, frame.y < e, frame.x + frame.width > 1 - e, frame.y + frame.height > 1 - e).count { it }
    }

    /** Where [point], normalised to the cropped photo as shown, lies in the whole photo before the crop. */
    fun sourcePoint(point: NormalizedPoint, crop: CropSpec, source: PixelSize): NormalizedPoint {
        val frame = shown(crop)
        var x = frame.x + point.x * frame.width
        var y = frame.y + point.y * frame.height
        repeat(crop.quarterTurns) {
            val turned = y
            y = 1 - x
            x = turned
        }
        if (crop.flipVertical) y = 1 - y
        if (crop.flipHorizontal) x = 1 - x
        if (crop.straightenDegrees != 0.0) {
            val w = source.width.toDouble()
            val h = source.height.toDouble()
            val angle = Math.toRadians(crop.straightenDegrees)
            val scale = Straighten.coverScale(w, h, angle)
            val dx = (x - 0.5) * w / scale
            val dy = (y - 0.5) * h / scale
            x = 0.5 + (dx * cos(angle) - dy * sin(angle)) / w
            y = 0.5 + (dx * sin(angle) + dy * cos(angle)) / h
        }
        return NormalizedPoint(x, y)
    }

    /** A length given as a fraction of the shown photo's width, as a fraction of the whole photo's shorter side. */
    fun sourceLength(length: Double, crop: CropSpec, source: PixelSize): Double {
        val wide = if (crop.quarterTurns % 2 == 0) source.width * crop.rect.width else source.height * crop.rect.height
        val scale = Straighten.coverScale(source.width.toDouble(), source.height.toDouble(), Math.toRadians(crop.straightenDegrees))
        return length * wide / scale / min(source.width, source.height)
    }

    private fun hold(side: Double, room: Double) = side.coerceIn(min(MINIMUM_SIDE, room), room)

    private fun inside(r: NormalizedRect) =
        r.copy(x = r.x.coerceIn(0.0, max(0.0, 1 - r.width)), y = r.y.coerceIn(0.0, max(0.0, 1 - r.height)))
}

/** Changes the shape of the frame. Free keeps the frame as it is and lets every side move alone. */
fun CropSpec.withAspect(aspect: AspectPreset, source: PixelSize): CropSpec {
    val next = copy(aspect = aspect)
    val lock = CropFrame.lock(next, source) ?: return next
    return CropFrame.placing(CropFrame.largest(lock), next)
}

/** Turns the photo 90 degrees clockwise. A frame with a set shape keeps that shape instead of lying down. */
fun CropSpec.turned(source: PixelSize): CropSpec {
    val next = copy(quarterTurns = (quarterTurns + 1) % 4)
    if (aspect.ratio == null) return next
    val lock = CropFrame.lock(next, source) ?: return next
    val f = CropFrame.shown(next)
    return CropFrame.placing(CropFrame.largest(lock, NormalizedPoint(f.x + f.width / 2, f.y + f.height / 2)), next)
}

/** Mirrors the photo left to right as it is shown, whichever way it is turned. */
fun CropSpec.mirrored(): CropSpec =
    if (quarterTurns % 2 == 0) copy(flipHorizontal = !flipHorizontal) else copy(flipVertical = !flipVertical)
