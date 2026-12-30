package com.aurum.core

import kotlin.math.max
import kotlin.math.round

/*
 * What the fine colour controls (colour mix, curve, split tone) do to the
 * saved adjustments. A line-for-line port of the iOS `FineColour`.
 */

/** The groups of the Adjust tool, with the controls in each. */
enum class AdjustmentGroup(val displayName: String, val controls: List<AdjustmentControl>) {
    light(
        "Light",
        listOf(
            AdjustmentControl.exposure, AdjustmentControl.brightness, AdjustmentControl.contrast, AdjustmentControl.highlights,
            AdjustmentControl.shadows, AdjustmentControl.whites, AdjustmentControl.blacks,
        ),
    ),
    colour("Colour", listOf(AdjustmentControl.warmth, AdjustmentControl.tint, AdjustmentControl.saturation, AdjustmentControl.vibrance)),
    detail("Detail", listOf(AdjustmentControl.sharpness, AdjustmentControl.clarity, AdjustmentControl.structure)),
    film("Film", listOf(AdjustmentControl.grain, AdjustmentControl.fade, AdjustmentControl.vignette));

    /** The fine controls that open from this group. */
    val tools: List<ColourTool>
        get() = when (this) {
            light -> listOf(ColourTool.curve)
            colour -> listOf(ColourTool.mix, ColourTool.splitTone)
            else -> emptyList()
        }
}

/** A control with a screen of its own inside Adjust. */
enum class ColourTool(val displayName: String) {
    mix("Colour mix"), curve("Curve"), splitTone("Split tone");

    fun isChanged(a: AdjustmentSet): Boolean = when (this) {
        mix -> a.hsl.shifts.isNotEmpty()
        curve -> !a.curves.isIdentity
        splitTone -> a.splitToning.strength > 0
    }

    /** [a] without what this tool did to it. */
    fun reset(a: AdjustmentSet): AdjustmentSet = when (this) {
        mix -> a.copy(hsl = HSLAdjustments())
        curve -> a.copy(curves = ToneCurves())
        splitTone -> a.copy(splitToning = SplitToning())
    }
}

// ---------------------------------------------------------------- Colour mix

/** What can be changed about one colour. */
enum class MixProperty(val displayName: String) {
    hue("Hue"), saturation("Saturation"), lightness("Lightness");

    fun value(shift: HSLAdjustments.Shift): Double = when (this) {
        hue -> shift.hue
        saturation -> shift.saturation
        lightness -> shift.luminance
    }

    fun set(shift: HSLAdjustments.Shift, value: Double): HSLAdjustments.Shift {
        val v = (-1.0..1.0).clamp(value)
        return when (this) {
            hue -> shift.copy(hue = v)
            saturation -> shift.copy(saturation = v)
            lightness -> shift.copy(luminance = v)
        }
    }
}

// ---------------------------------------------------------------- Curve

enum class CurveChannel(val displayName: String) { all("All"), red("Red"), green("Green"), blue("Blue") }

operator fun ToneCurves.get(channel: CurveChannel): List<CurvePoint> = when (channel) {
    CurveChannel.all -> master
    CurveChannel.red -> red
    CurveChannel.green -> green
    CurveChannel.blue -> blue
}

fun ToneCurves.with(channel: CurveChannel, points: List<CurvePoint>): ToneCurves = when (channel) {
    CurveChannel.all -> copy(master = points)
    CurveChannel.red -> copy(red = points)
    CurveChannel.green -> copy(green = points)
    CurveChannel.blue -> copy(blue = points)
}

/**
 * A tone curve held by five points, one for each part of the light from
 * [Zone.blacks] to [Zone.whites]. The outer two slide along the edge of the
 * graph; the inner three move freely between their neighbours.
 */
data class CurveHandles(val points: List<CurvePoint>) {
    enum class Zone(val displayName: String) {
        blacks("Blacks"), shadows("Shadows"), midtones("Midtones"), highlights("Highlights"), whites("Whites")
    }

    /** How far [zone] is raised (or lowered) from where it was. */
    fun amount(zone: Zone): Double = points[zone.ordinal].let { hundredth(it.y - it.x) }

    /** What [amount] can be for [zone] with the other points where they are. */
    fun range(zone: Zone): ClosedFloatingPointRange<Double> = when (zone) {
        Zone.blacks -> -hundredth(points[1].x - GAP)..0.5
        Zone.whites -> -0.5..hundredth(1 - GAP - points[3].x)
        else -> points[zone.ordinal].x.let { -it..hundredth(1 - it) }
    }

    fun with(zone: Zone, amount: Double): CurveHandles {
        val a = hundredth(range(zone).clamp(amount))
        val x = points[zone.ordinal].x
        return placing(
            zone,
            when (zone) {
                Zone.blacks -> if (a >= 0) CurvePoint(0.0, a) else CurvePoint(-a, 0.0)
                Zone.whites -> if (a <= 0) CurvePoint(1.0, hundredth(1 + a)) else CurvePoint(hundredth(1 - a), 1.0)
                else -> CurvePoint(x, hundredth(x + a))
            },
        )
    }

    /** Follows a finger at ([x], [y]), both 0...1 from the lower left. */
    fun moving(zone: Zone, x: Double, y: Double): CurveHandles {
        if (zone == Zone.blacks || zone == Zone.whites) return with(zone, y - x)
        val i = zone.ordinal
        // The ends may have been slid inwards, so the room between neighbours is measured, not fixed.
        val room = hundredth(points[i - 1].x + GAP)..hundredth(points[i + 1].x - GAP)
        return placing(zone, CurvePoint(hundredth(room.clamp(x)), hundredth((0.0..1.0).clamp(y))))
    }

    private fun placing(zone: Zone, point: CurvePoint) = CurveHandles(points.toMutableList().also { it[zone.ordinal] = point })

    /** As saved: nothing for a curve that leaves the photo as it is. */
    val saved: List<CurvePoint> get() = if (this == rest) emptyList() else points
    /** [saved] once the finger is off: points moved along the diagonal alone change nothing. */
    val settled: List<CurvePoint> get() = if (points.all { it.x == it.y }) emptyList() else points

    companion object {
        /** The closest two points may come. */
        const val GAP = 0.05
        val rest = CurveHandles(listOf(0.0, 0.25, 0.5, 0.75, 1.0).map { CurvePoint(it, it) })

        /** The points of a saved curve. One not made with these five is measured where they rest. */
        fun of(saved: List<CurvePoint>): CurveHandles {
            if (saved.isEmpty()) return rest
            val isOurs = saved.size == 5 && saved.zipWithNext().all { (a, b) -> a.x < b.x } &&
                (saved[0].x == 0.0 || saved[0].y == 0.0) && (saved[4].x == 1.0 || saved[4].y == 1.0)
            if (isOurs) return CurveHandles(saved)
            val curve = ToneCurveSampler(saved)
            return CurveHandles(rest.points.map { CurvePoint(it.x, hundredth(curve.value(it.x))) })
        }

        private fun hundredth(v: Double) = round(v * 100) / 100
    }
}

/** A curve to start from. */
enum class CurveShape(val displayName: String, val points: List<CurvePoint>) {
    soft("Soft contrast", curve(0.0 to 0.0, 0.25 to 0.2, 0.5 to 0.5, 0.75 to 0.8, 1.0 to 1.0)),
    deep("Deep", curve(0.04 to 0.0, 0.25 to 0.16, 0.5 to 0.42, 0.75 to 0.72, 1.0 to 1.0)),
    faded("Faded", curve(0.0 to 0.1, 0.25 to 0.28, 0.5 to 0.5, 0.75 to 0.74, 1.0 to 0.94)),
    lifted("Lifted", curve(0.0 to 0.0, 0.25 to 0.33, 0.5 to 0.6, 0.75 to 0.83, 1.0 to 1.0)),
}

private fun curve(vararg points: Pair<Double, Double>) = points.map { CurvePoint(it.first, it.second) }

// ---------------------------------------------------------------- Split tone

/** Two colours that go together, one for the shadows and one for the highlights. */
enum class TonePair(val displayName: String, val toning: SplitToning) {
    tealAmber("Teal and amber", SplitToning(190.0, 0.35, 38.0, 0.3)),
    blueGold("Blue and gold", SplitToning(222.0, 0.35, 46.0, 0.28)),
    violetPeach("Violet and peach", SplitToning(268.0, 0.3, 22.0, 0.26)),
    forestRose("Forest and rose", SplitToning(150.0, 0.28, 345.0, 0.22)),
    sepia("Sepia", SplitToning(28.0, 0.32, 40.0, 0.3)),
    moonlight("Moonlight", SplitToning(228.0, 0.35, 205.0, 0.2));

    fun isIn(t: SplitToning): Boolean = t.strength > 0 && t.shadowHue == toning.shadowHue && t.highlightHue == toning.highlightHue
}

/** The stronger of the two tints. */
val SplitToning.strength: Double get() = max(shadowSaturation, highlightSaturation)

/** Both tints at [value], keeping the difference between them. Without any yet, the first pair. */
fun SplitToning.withStrength(value: Double): SplitToning {
    val v = (0.0..1.0).clamp(value)
    val now = strength
    if (now > 0) return copy(shadowSaturation = shadowSaturation * v / now, highlightSaturation = highlightSaturation * v / now)
    val from = TonePair.entries.firstOrNull { it.toning.shadowHue == shadowHue && it.toning.highlightHue == highlightHue }?.toning
        ?: if (shadowHue == 0.0 && highlightHue == 0.0) TonePair.tealAmber.toning.copy(balance = balance)
        else copy(shadowSaturation = 1.0, highlightSaturation = 1.0)
    return if (v == 0.0) this else from.copy(balance = balance).withStrength(v)
}

/** How strong a colour starts out when it is picked before its strength. */
const val FIRST_TINT = 0.25

fun SplitToning.withShadowHue(hue: Double) =
    copy(shadowHue = hue, shadowSaturation = if (shadowSaturation > 0) shadowSaturation else FIRST_TINT)

fun SplitToning.withHighlightHue(hue: Double) =
    copy(highlightHue = hue, highlightSaturation = if (highlightSaturation > 0) highlightSaturation else FIRST_TINT)
