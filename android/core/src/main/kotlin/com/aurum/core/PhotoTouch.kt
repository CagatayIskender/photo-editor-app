package com.aurum.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.ln

/**
 * A change to the photo's own pixels, made before any look: something brushed
 * away, light on a face, a softer or different background. Only the recipe is
 * kept in the document, and the photo in the library is never written to, so
 * a touch can be changed or taken off at any time. Mirrored in `PhotoTouch.swift`.
 */
@Serializable
data class PhotoTouch(
    val kind: Kind,
    /** 0...1, how strong. */
    val amount: Double = 1.0,
    /** For [Kind.light]: front, left, right or above. */
    val direction: String? = null,
    /** For [Kind.background]: the name of a swatch, or [PHOTO]. */
    val background: String? = null,
    /** For [Kind.background] with [PHOTO]: which photo goes behind. */
    val photo: String? = null,
    /** For [Kind.remove]: what was brushed over, normalised to the whole photo before the crop. */
    val mask: BrushMask? = null,
) {
    /** In the order they are carried out, whatever order they were asked for. */
    @Serializable
    enum class Kind { redEye, remove, light, blur, background }

    /** A missing identifier doesn't turn a chosen photo into a swatch. */
    val requiresBackgroundPhoto: Boolean get() = kind == Kind.background && background == PHOTO

    companion object {
        const val PHOTO = "photo"
    }
}

/** The touches on the photo, in the order they are carried out. */
val EditDocument.photoTouches: List<PhotoTouch> get() = touches.orEmpty()

fun EditDocument.touch(kind: PhotoTouch.Kind): PhotoTouch? = photoTouches.lastOrNull { it.kind == kind }

/** Puts [touch] on the photo. All but removals replace the one of their kind; blur and background replace each other. */
fun EditDocument.withTouch(touch: PhotoTouch): EditDocument {
    val behind = setOf(PhotoTouch.Kind.blur, PhotoTouch.Kind.background)
    val kept = photoTouches.filterNot {
        when (touch.kind) {
            PhotoTouch.Kind.remove -> false
            in behind -> it.kind in behind
            else -> it.kind == touch.kind
        }
    }
    return copy(touches = (kept + touch).sortedBy { it.kind.ordinal })
}

fun EditDocument.withoutTouch(kind: PhotoTouch.Kind): EditDocument =
    copy(touches = photoTouches.filterNot { it.kind == kind }.ifEmpty { null })

/**
 * What a suggestion does to an edit. Everything it sets can be found again in
 * its own tool (the crop, the adjustments, the retouch), and turning it off
 * puts those back. Mirrored in `PhotoTouch.swift`.
 */
object AutoFix {
    /** The adjustments a colour or tone fix sets, chosen for this photo. */
    fun adjustments(kind: AutoSuggestion.Kind, analysis: SceneAnalysis): Map<AdjustmentControl, Double> = when (kind) {
        AutoSuggestion.Kind.balanceColour -> {
            // Takes back two thirds of the cast, so a warm evening stays a little warm.
            val level = maxOf(analysis.luminance, 0.15)
            mapOf(AdjustmentControl.warmth to hundredths((-0.67 * analysis.warmth / (0.26 * level)).coerceIn(-0.8, 0.8)))
        }
        AutoSuggestion.Kind.enhance -> {
            val light = analysis.luminance.coerceIn(0.05, 0.95)
            // Half way to a well lit photo, in stops; the exposure control spans two.
            val exposure = 0.55 * ln(0.46 / light) / ln(2.0)
            mapOf(
                AdjustmentControl.exposure to hundredths(exposure.coerceIn(-0.25, 0.3)),
                AdjustmentControl.shadows to if (light < 0.4) 0.3 else 0.12,
                AdjustmentControl.highlights to if (light > 0.55) -0.35 else -0.15,
                AdjustmentControl.contrast to hundredths(((0.24 - analysis.contrast) * 1.6).coerceIn(0.04, 0.2)),
                AdjustmentControl.vibrance to 0.15,
                AdjustmentControl.clarity to 0.2,
            )
        }
        else -> emptyMap()
    }

    fun isOn(kind: AutoSuggestion.Kind, document: EditDocument, analysis: SceneAnalysis): Boolean = when (kind) {
        AutoSuggestion.Kind.straighten -> {
            val tilt = analysis.horizonDegrees
            tilt != null && abs(document.crop.straightenDegrees + tilt) < 0.05
        }
        AutoSuggestion.Kind.balanceColour, AutoSuggestion.Kind.enhance ->
            adjustments(kind, analysis).all { (control, value) -> abs(document.adjustments[control] - value) < 0.005 }
        AutoSuggestion.Kind.smoothSkin -> !document.retouch.isNeutral
        AutoSuggestion.Kind.fixRedEye -> document.touch(PhotoTouch.Kind.redEye) != null
        AutoSuggestion.Kind.brightenFaces -> document.touch(PhotoTouch.Kind.light) != null
        AutoSuggestion.Kind.blurBackground -> document.touch(PhotoTouch.Kind.blur) != null
    }

    /** [document] with the fix made, or taken off. */
    fun turn(kind: AutoSuggestion.Kind, on: Boolean, document: EditDocument, analysis: SceneAnalysis): EditDocument = when (kind) {
        AutoSuggestion.Kind.straighten ->
            document.copy(crop = document.crop.copy(straightenDegrees = if (on) -(analysis.horizonDegrees ?: 0.0) else 0.0))
        AutoSuggestion.Kind.balanceColour, AutoSuggestion.Kind.enhance ->
            document.withAdjustments(
                adjustments(kind, analysis).entries.fold(document.adjustments) { set, (control, value) -> set.with(control, if (on) value else 0.0) },
            )
        AutoSuggestion.Kind.smoothSkin -> document.withRetouch(if (on) RetouchSettings(FaceRetouch.natural) else RetouchSettings())
        AutoSuggestion.Kind.fixRedEye -> toggled(document, on, PhotoTouch(PhotoTouch.Kind.redEye))
        AutoSuggestion.Kind.brightenFaces -> toggled(document, on, PhotoTouch(PhotoTouch.Kind.light, 0.5, direction = "front"))
        AutoSuggestion.Kind.blurBackground -> toggled(document, on, PhotoTouch(PhotoTouch.Kind.blur, 0.6))
    }

    private fun toggled(document: EditDocument, on: Boolean, touch: PhotoTouch) =
        if (on) document.withTouch(touch) else document.withoutTouch(touch.kind)

    private fun hundredths(v: Double) = kotlin.math.floor(v * 100 + 0.5) / 100
}
