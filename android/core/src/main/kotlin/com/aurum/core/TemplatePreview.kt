package com.aurum.core

import kotlin.math.max

/**
 * What a template's card shows at any moment: the edit the template builds,
 * cut on its own beat, looping. A pure function of time, so a card only has
 * to draw pictures it already holds. Intro and outro cards are left out; the
 * preview goes straight to the pictures.
 */
class TemplatePreview(template: TemplateDefinition, /** How many pictures it cycles through. */ val pictureCount: Int) {

    data class Frame(
        /** The picture on screen, and how close the camera is to it. */
        val picture: Int,
        val scale: Double,
        /** The picture going out during a transition. */
        val outgoing: Int? = null,
        val outgoingScale: Double = 1.0,
        val transition: Transition = Transition.Cut,
        /** 0...1 */
        val progress: Double = 1.0,
        val effects: AnimatedEffect.Sample = AnimatedEffect.Sample(),
    )

    private val project: VideoProject = TemplateBuilder.build(
        template.copy(intro = null, outro = null),
        (0 until max(1, pictureCount)).map { TemplateMedia(SourceAsset("$it", PixelSize(4, 5)), Clip.Kind.photo) },
    )
    private val starts = project.clipStartTimes
    private val windows = VideoRenderPlan.transitions(project).associateBy { it.clipIndex }

    /** One pass through every cut, seconds. */
    val duration: Seconds = project.duration

    /** The frame at [t] seconds since the card appeared; it repeats after [duration]. */
    fun frame(t: Seconds): Frame {
        val time = if (duration > 0) max(0.0, t).rem(duration) else 0.0
        val index = max(0, starts.indexOfLast { time >= it })
        val clip = project.clips[index]
        val local = time - starts[index]
        val window = windows[index]?.takeIf { local < it.duration }
        return Frame(
            picture = picture(index),
            scale = closeness(local, clip),
            outgoing = window?.let { picture(index - 1) },
            outgoingScale = window?.let { closeness(it.outgoingLocal + local, project.clips[index - 1]) } ?: 1.0,
            transition = window?.transition ?: Transition.Cut,
            progress = window?.let { (0.0..1.0).clamp(local / it.duration) } ?: 1.0,
            effects = effects(time),
        )
    }

    private fun picture(clipIndex: Int) = clipIndex % max(1, pictureCount)

    /** Finished videos move every still this way. */
    private fun closeness(local: Seconds, clip: Clip) = StillMotion.pushIn.transform(local / max(clip.duration, 0.01)).first

    /** Every effect at [t] together, as the video renderer combines them. */
    private fun effects(t: Seconds): AnimatedEffect.Sample =
        project.effects.map { it.sample(t) }.fold(AnimatedEffect.Sample()) { all, s ->
            AnimatedEffect.Sample(
                exposure = all.exposure * s.exposure,
                leak = max(all.leak, s.leak),
                leakPosition = if (s.leak > all.leak) s.leakPosition else all.leakPosition,
                glitter = max(all.glitter, s.glitter),
                tracking = max(all.tracking, s.tracking),
                offsetX = all.offsetX + s.offsetX,
                offsetY = all.offsetY + s.offsetY,
                zoom = all.zoom * s.zoom,
            )
        }
}
