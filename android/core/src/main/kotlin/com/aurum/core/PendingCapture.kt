package com.aurum.core

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.util.UUID

/** The marker outlives CameraX and the gallery request. The same id on retry avoids a second draft. */
class PendingCapture private constructor(directory: File, val id: UUID) {
    val file = File(directory, "AURUM-$id.jpg")
    private val marker = File(directory, "$id.pending")

    /** A reserved gallery row belongs to us until the whole JPEG has been closed and published. */
    fun fillGalleryEntry(open: () -> OutputStream?, publish: () -> Boolean, remove: () -> Unit): Boolean {
        var published = false
        try {
            val copied = open()?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: return false
            published = copied > 0 && copied == file.length() && publish()
            if (published) finish()
            return published
        } finally {
            if (!published) remove()
        }
    }

    /** Only the marker goes. An edit may still use the original even after a successful copy. */
    fun finish() { marker.delete() }

    /** A crash can land between the draft write and marker removal. Never replace that edit. */
    fun recover(draft: File, restore: () -> Unit) {
        if (draft.isFile) finish() else if (Files.notExists(draft.toPath())) restore()
    }

    companion object {
        /** A successful retry followed by an explicit deletion must not bring the shot back. */
        fun forget(directory: File, id: UUID) = PendingCapture(directory, id).finish()

        fun start(directory: File): PendingCapture {
            directory.mkdirs()
            val shot = PendingCapture(directory, UUID.randomUUID())
            if (!shot.marker.createNewFile()) throw IOException("Capture already pending")
            return shot
        }

        /** Older shots have no marker and may already be in the gallery or deliberately discarded. */
        fun pending(directory: File): List<PendingCapture> =
            directory.listFiles { file -> file.extension == "pending" }.orEmpty().mapNotNull { marker ->
                val id = runCatching { UUID.fromString(marker.nameWithoutExtension) }.getOrNull() ?: return@mapNotNull null
                PendingCapture(directory, id).takeIf { it.file.length() > 0 }
            }
    }
}
