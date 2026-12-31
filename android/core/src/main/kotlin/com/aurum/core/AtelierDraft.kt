package com.aurum.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

/** Which photo a carousel is cut from, and how. */
@Serializable
data class CarouselCut(
    val source: SourceAsset,
    val count: Int = 3,
    val aspect: AspectPreset = AspectPreset.portrait,
    /** Where the strip lies on the photo's free side: 0 left or top, 1 right or bottom. */
    val position: Double = 0.5,
)

/** Which photo a 3D move is made from, and the move. */
@Serializable
data class DepthScene(
    val source: SourceAsset,
    val preset: DepthMotionPreset = DepthMotionPreset.dolly,
    val intensity: Double = 0.6,
)

/**
 * A collage, a carousel or a 3D move as it was left; exactly one of the three
 * is set. The iOS app writes the same JSON.
 */
@Serializable
data class AtelierDraft(
    @Serializable(with = UuidSerializer::class) val id: UUID = UUID.randomUUID(),
    @Serializable(with = InstantSerializer::class) val modifiedAt: Instant = Instant.now().wholeSeconds,
    val collage: CollageProject? = null,
    val carousel: CarouselCut? = null,
    val depthMotion: DepthScene? = null,
) {
    enum class Kind { collage, carousel, depthMotion }

    val kind: Kind
        get() = when {
            collage != null -> Kind.collage
            carousel != null -> Kind.carousel
            else -> Kind.depthMotion
        }

    /** Every photo the work needs, each once. */
    val mediaIdentifiers: Set<String>
        get() = buildSet {
            collage?.cells?.forEach { cell -> cell?.let { add(it.source.localIdentifier) } }
            carousel?.let { add(it.source.localIdentifier) }
            depthMotion?.let { add(it.source.localIdentifier) }
        }

    /** Empty cells are intentional and never count as missing photos. */
    fun recovery(missing: Set<String>): DraftRecovery<AtelierDraft> {
        val left = without(missing) ?: return DraftRecovery.Unavailable
        val original = collage ?: return DraftRecovery.Complete(this)
        val remaining = left.collage ?: return DraftRecovery.Unavailable
        val count = original.filledCount - remaining.filledCount
        if (count == 0) return DraftRecovery.Complete(this)
        return DraftRecovery.Partial(count) { AtelierDraft(collage = remaining) }
    }

    /** The same work with the [missing] photos taken out of a collage. Null when nothing is left to work on. */
    internal fun without(missing: Set<String>): AtelierDraft? {
        if (mediaIdentifiers.none { it in missing }) return this
        val left = collage?.let { c -> c.copy(cells = c.cells.map { cell -> cell?.takeIf { it.source.localIdentifier !in missing } }) } ?: return null
        return if (left.filledCount == 0) null else copy(collage = left)
    }

    /** True when both hold the same work, whenever it was changed. */
    fun isSameWork(other: AtelierDraft?): Boolean = other != null && copy(modifiedAt = other.modifiedAt) == other

    fun encoded(): String = AurumJson.encodeCanonical(serializer(), this)

    companion object {
        /** Throws when [json] holds no work this version knows. */
        fun decode(json: String): AtelierDraft {
            val draft = AurumJson.format.decodeFromString(serializer(), json)
            if (listOfNotNull(draft.collage, draft.carousel, draft.depthMotion).size != 1) throw SerializationException("Expected one kind of work")
            return draft
        }
    }
}
