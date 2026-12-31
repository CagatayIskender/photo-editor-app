package com.aurum.core

/** Keep the last render for undo. Only show its still frame while an ordinary update is in flight. */
class VideoPreview private constructor(
    val key: VideoProject?,
    private val built: VideoProject?,
    private val phase: Phase,
) {
    private enum class Phase { empty, loading, updating, ready, failed }

    constructor() : this(null, null, Phase.empty)

    val isBuilding: Boolean get() = phase == Phase.loading || phase == Phase.updating
    val canPlay: Boolean get() = phase == Phase.ready
    val showsPicture: Boolean get() = canPlay || phase == Phase.updating
    val failed: Boolean get() = phase == Phase.failed

    /** Live text and timestamps don't change the video, even during a build. */
    fun request(project: VideoProject, retry: Boolean = false): VideoPreview {
        val next = project.copy(layers = emptyList(), modifiedAt = project.createdAt)
        if (next == key && !(retry && failed)) return this
        val state = when {
            next.clips.isEmpty() -> Phase.empty
            next == built -> Phase.ready
            showsPicture -> Phase.updating
            else -> Phase.loading
        }
        return VideoPreview(next, built, state)
    }

    fun succeeded() = VideoPreview(key, key, Phase.ready)
    fun failedBuild(keepBuilt: Boolean = true) = VideoPreview(key, built.takeIf { keepBuilt }, Phase.failed)

    /** A broken player item cannot be reused on undo. */
    fun lostPicture() = VideoPreview(key, null, if (isBuilding) Phase.loading else Phase.failed)
}
