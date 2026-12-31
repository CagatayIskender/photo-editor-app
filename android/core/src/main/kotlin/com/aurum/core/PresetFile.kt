package com.aurum.core

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Reads, changes and publishes the array in one turn, even when a link arrives before refresh. */
class PresetFile(private val file: File, private val publish: (List<Preset>) -> Unit) {
    @Synchronized
    fun refresh() {
        publish(read())
    }

    fun add(preset: Preset) = change { list -> list.filterNot { it.id == preset.id } + preset }

    fun delete(id: UUID) = change { list -> list.filterNot { it.id == id } }

    private fun read(): List<Preset> {
        if (Files.notExists(file.toPath())) return emptyList()
        val bytes = file.readBytes()
        return try {
            AurumJson.decode<List<Preset>>(bytes.decodeToString(throwOnInvalidSequence = true))
        } catch (e: Exception) {
            throw IOException("Unreadable presets", e)
        }
    }

    @Synchronized
    private fun change(edit: (List<Preset>) -> List<Preset>) {
        val current = try {
            read()
        } catch (e: IOException) {
            // Never replace an unreadable file unless the original is safe elsewhere.
            if (!file.isFile) throw e
            val backup = File(file.parentFile, "${file.name}.${UUID.randomUUID()}.bak")
            Files.move(file.toPath(), backup.toPath(), StandardCopyOption.ATOMIC_MOVE)
            emptyList()
        }
        val updated = edit(current)
        file.replaceSafely { it.write(AurumJson.encodeCanonical(updated).toByteArray()) }
        publish(updated)
    }
}
