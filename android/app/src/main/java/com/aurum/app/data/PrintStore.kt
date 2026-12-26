package com.aurum.app.data

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.aurum.core.AurumJson
import com.aurum.core.PrintRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.io.IOException
import java.util.UUID

/** A finished picture as shown in the Salon and the Vault. */
data class PrintSummary(val record: PrintRecord, val thumbnail: File?)

/**
 * Remembers what was saved to the library: `prints/index.json`, newest first,
 * and a `prints/<id>.jpg` thumbnail of the exact picture. Deleting a print
 * here never touches the photo in the user's library.
 */
class PrintStore(context: Context) {
    private val dir = File(context.filesDir, "prints").apply { mkdirs() }
    private val index = File(dir, "index.json")
    private val serializer = ListSerializer(PrintRecord.serializer())
    private val lock = Mutex()
    private var loaded: List<PrintRecord>? = null
    private val _prints = MutableStateFlow<List<PrintSummary>>(emptyList())
    val prints: StateFlow<List<PrintSummary>> = _prints

    suspend fun refresh() = withContext(Dispatchers.IO) { lock.withLock { publish(records()) } }

    /**
     * Adds a print. [thumbnail] is at most [THUMBNAIL_SIZE] on its longest side.
     * The photo is already in the library by now, so a full disk here must not
     * make the save look failed: the print is then simply not listed.
     */
    suspend fun record(record: PrintRecord, thumbnail: Bitmap) = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                thumbnailFile(record.id).outputStream().use { thumbnail.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                write(listOf(record) + records().filter { it.id != record.id })
            } catch (e: IOException) {
                Log.w("AURUM", "print not recorded", e)
            }
        }
    }

    suspend fun delete(id: UUID) = withContext(Dispatchers.IO) {
        lock.withLock {
            write(records().filter { it.id != id })
            thumbnailFile(id).delete()
        }
    }

    private fun thumbnailFile(id: UUID) = File(dir, "$id.jpg")

    private fun records(): List<PrintRecord> = loaded ?: (
        if (index.isFile) runCatching { AurumJson.format.decodeFromString(serializer, index.readText()) }.getOrDefault(emptyList()) else emptyList()
        ).also { loaded = it }

    private fun write(list: List<PrintRecord>) {
        // Written beside the old file first, so a crash never leaves half an index.
        val next = File(dir, "index.json.tmp")
        next.writeText(AurumJson.encodeCanonical(serializer, list))
        if (!next.renameTo(index)) next.copyTo(index, overwrite = true)
        loaded = list
        publish(list)
    }

    private fun publish(list: List<PrintRecord>) {
        _prints.value = list.map { r -> PrintSummary(r, thumbnailFile(r.id).takeIf { it.isFile }) }
    }

    companion object {
        const val THUMBNAIL_SIZE = 720
    }
}
