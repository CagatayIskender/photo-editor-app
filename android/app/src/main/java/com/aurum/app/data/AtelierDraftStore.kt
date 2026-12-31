package com.aurum.app.data

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.aurum.app.video.MediaKeeper
import com.aurum.core.AtelierDraft
import com.aurum.core.replaceSafely
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID

/** A saved collage, carousel or 3D move as listed in the Salon and the Vault. */
data class AtelierDraftSummary(
    val id: UUID,
    val kind: AtelierDraft.Kind,
    val modifiedAt: Instant,
    val thumbnail: File?,
    /** Changes when the picture is made again. */
    val pictureMadeAt: Long,
)

/**
 * Keeps collages, carousels and 3D moves while they are being made, the way
 * [DraftStore] keeps photo edits: `<id>.json` and a `<id>.jpg` in app storage,
 * written with every change. [picture] makes the picture from the draft alone,
 * so it can also be made after the app was closed in the middle of the work.
 */
class AtelierDraftStore(private val context: Context, private val picture: suspend (AtelierDraft) -> Bitmap?) {
    private val dir = File(context.filesDir, "atelierDrafts").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Reads and writes happen one at a time, in the order they were asked for, so an older state never lands last. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val _drafts = MutableStateFlow<List<AtelierDraftSummary>>(emptyList())
    val drafts: StateFlow<List<AtelierDraftSummary>> = _drafts

    /** The state handed over last; an older one of the same work still waiting its turn is not worth writing. */
    @Volatile private var newest: AtelierDraft? = null

    fun contains(id: UUID): Boolean = json(id).isFile

    /** Lists the drafts, and pictures those the app was closed on before their picture was made. */
    suspend fun refresh() = withContext(disk) {
        publish()
        all().filter { pictureFile(it.id).lastModified() < json(it.id).lastModified() }.forEach(::makePicture)
    }

    /** Lists the drafts again once everything handed over so far is written. */
    fun relist() {
        scope.launch(disk) { publish() }
    }

    /** Writes [draft] in the background, and pictures it when [withPicture]. Goes on after the screen has closed. */
    fun save(draft: AtelierDraft, withPicture: Boolean) {
        newest = draft
        scope.launch(disk) {
            if (newest?.id == draft.id && newest !== draft) return@launch
            if (write(draft) && withPicture) makePicture(draft)
        }
    }

    /** Publish only after the new draft can survive an immediate export or restart. */
    suspend fun saveRecovered(draft: AtelierDraft): Boolean = withContext(disk) {
        if (contains(draft.id) || !write(draft)) return@withContext false
        publish()
        makePicture(draft)
        true
    }

    private fun write(draft: AtelierDraft): Boolean = try {
        json(draft.id).replaceSafely { it.write(draft.encoded().toByteArray()) }
        true
    } catch (e: IOException) {
        Log.w("AURUM", "atelier draft not written", e)
        false
    }

    private fun makePicture(draft: AtelierDraft) {
        scope.launch {
            val made = try { picture(draft) } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null } ?: return@launch
            withContext(disk) {
                // Changed again or deleted meanwhile.
                if (read(json(draft.id)) != draft) return@withContext
                try {
                    pictureFile(draft.id).replaceSafely { made.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                } catch (e: IOException) {
                    Log.w("AURUM", "atelier draft not pictured", e)
                }
                publish()
            }
        }
    }

    suspend fun load(id: UUID): AtelierDraft? = withContext(disk) { read(json(id)) }

    suspend fun delete(id: UUID) = withContext(disk) {
        remove(id)
        publish()
        // An unreadable directory or draft may still reference a shared photo.
        val remaining = dir.listFiles { f -> f.extension == "json" } ?: return@withContext
        val inUse = mutableSetOf<String>()
        for (file in remaining) inUse.addAll(read(file)?.mediaIdentifiers ?: return@withContext)
        MediaKeeper.removeUnused(context, inUse, MediaKeeper.ATELIER)
    }

    /** Takes back a draft with nothing left in it. */
    fun discard(id: UUID) {
        newest = null
        scope.launch(disk) { remove(id) }
    }

    private fun json(id: UUID) = File(dir, "$id.json")
    private fun pictureFile(id: UUID) = File(dir, "$id.jpg")
    private fun files(): List<File> = dir.listFiles { f -> f.extension == "json" }.orEmpty().toList()
    private fun read(file: File): AtelierDraft? = runCatching { AtelierDraft.decode(file.readBytes().decodeToString(throwOnInvalidSequence = true)) }.getOrNull()
    private fun all(): List<AtelierDraft> = files().mapNotNull(::read)

    private fun remove(id: UUID) {
        pictureFile(id).delete()
        json(id).delete()
    }

    private fun publish() {
        _drafts.value = all().map { draft ->
            val file = pictureFile(draft.id)
            AtelierDraftSummary(draft.id, draft.kind, draft.modifiedAt, file.takeIf { it.isFile }, file.lastModified())
        }.sortedByDescending { it.modifiedAt }
    }
}
