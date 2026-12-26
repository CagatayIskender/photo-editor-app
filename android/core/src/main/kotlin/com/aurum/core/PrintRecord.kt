package com.aurum.core

import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

/** One finished picture saved to the library: a photo, a collage or a whole carousel. */
@Serializable
data class PrintRecord(
    @Serializable(with = UuidSerializer::class) val id: UUID = UUID.randomUUID(),
    @Serializable(with = InstantSerializer::class) val createdAt: Instant = Instant.now().wholeSeconds,
    /** "photo", "collage" or "carousel". A string, so a kind added later still loads in an older app. */
    val kind: String = PHOTO,
    /** The edit a photo was made from. */
    @Serializable(with = UuidSerializer::class) val documentID: UUID? = null,
    /** The topmost look, if any. */
    val lookID: String? = null,
    /** The saved photo in the library: a MediaStore URI on Android. iOS saves with add-only access and has none. */
    val assetID: String? = null,
    val width: Int,
    val height: Int,
    /** Shared by the frames printed together with "same look for the rest of the roll". */
    @Serializable(with = UuidSerializer::class) val rollID: UUID? = null,
) {
    companion object {
        const val PHOTO = "photo"
        const val COLLAGE = "collage"
        const val CAROUSEL = "carousel"
        /** A video's poster. The monthly sheet leaves these out. */
        const val VIDEO = "video"
    }
}
