package com.aurum.core

import kotlinx.serialization.Serializable
import java.util.UUID

/** A video as it was left: the edit, and where the user stood in it. The iOS app writes the same JSON. */
@Serializable
data class VideoDraft(
    val project: VideoProject,
    /** Timeline position, seconds. */
    val playhead: Seconds = 0.0,
    @Serializable(with = UuidSerializer::class) val selectedClipID: UUID? = null,
) {
    val id: UUID get() = project.id

    /** Every photo and clip the edit needs, each once. */
    val mediaIdentifiers: Set<String> get() = project.clips.mapTo(linkedSetOf()) { it.source.localIdentifier }

    /** The same edit without the clips made from [missing] media. The clip that becomes first starts without a transition. */
    fun without(missing: Set<String>): VideoDraft {
        val left = project.clips.filterNot { it.source.localIdentifier in missing }
        if (left.size == project.clips.size) return this
        val clips = left.mapIndexed { i, clip -> if (i == 0) clip.copy(transitionIn = Transition.Cut) else clip }
        return copy(project = project.copy(clips = clips), selectedClipID = selectedClipID?.takeIf { id -> clips.any { it.id == id } })
    }

    fun encoded(): String = AurumJson.encodeCanonical(serializer(), this)

    companion object {
        fun decode(json: String): VideoDraft = AurumJson.format.decodeFromString(serializer(), json)

        /** Null means a draft may need any of the copies, so none can be removed. */
        fun mediaInUse(drafts: List<VideoDraft?>): Set<String>? {
            val used = mutableSetOf<String>()
            for (draft in drafts) used.addAll(draft?.mediaIdentifiers ?: return null)
            return used
        }
    }
}
