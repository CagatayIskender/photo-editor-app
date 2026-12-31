package com.aurum.app.data

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.aurum.app.video.MediaKeeper
import com.aurum.app.video.VideoContent
import com.aurum.core.LookCatalog
import com.aurum.core.OperationKind
import com.aurum.core.Seconds
import com.aurum.core.VideoDraft
import com.aurum.core.VideoProject
import com.aurum.core.replaceSafely
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID

/** A saved video edit as listed in the Salon and the Vault. */
data class VideoDraftSummary(
    val id: UUID,
    /** Its template's English name, or its look's; null when it has neither. */
    val title: String?,
    val modifiedAt: Instant,
    val duration: Seconds,
    val thumbnail: File?,
    val pictureMadeAt: Long,
)

/**
 * Keeps video edits while they are being made: `<id>.json` and a `<id>.jpg`
 * poster in app storage. The editor hands over every change, so an edit
 * survives leaving the editor, turning the phone and the app being closed by
 * the system. Photos and clips stay in the user's library (see [MediaKeeper]).
 */
class VideoDraftStore(private val context: Context, private val catalog: LookCatalog, private val poster: suspend (VideoProject) -> Bitmap?) {
    private val dir = File(context.filesDir, "videoDrafts").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val _drafts = MutableStateFlow<List<VideoDraftSummary>>(emptyList())
    val drafts: StateFlow<List<VideoDraftSummary>> = _drafts

    /** The edit on screen, newer than its file for a moment. */
    @Volatile private var latest: VideoDraft? = null

    /** What the editor starts from: its own last state when it is made again, otherwise [draft]. */
    fun current(draft: VideoDraft): VideoDraft = latest?.takeIf { it.id == draft.id } ?: draft

    fun contains(id: UUID): Boolean = json(id).isFile

    suspend fun refresh() = lock.withLock { publish() }

    /** Remembers the state on screen without writing it yet. */
    fun note(draft: VideoDraft) { latest = draft }

    /** Writes [draft] at once and, when [withPoster], pictures it again. Goes on after the editor has closed. */
    fun save(draft: VideoDraft, withPoster: Boolean) {
        latest = draft
        scope.launch {
            val written = lock.withLock {
                // Left behind by a newer save, or deleted meanwhile.
                if (latest != draft && (latest == null || latest?.id == draft.id)) return@withLock false
                write(draft).also { publish() }
            }
            if (written && withPoster) makePoster(draft)
        }
    }

    /** Reopened editors assume their project is already on disk, even on immediate export. */
    suspend fun saveRecovered(draft: VideoDraft): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            if (contains(draft.id) || !write(draft)) return@withLock false
            publish()
            makePoster(draft)
            true
        }
    }

    private fun makePoster(draft: VideoDraft) {
        scope.launch {
            val picture = runCatching { poster(draft.project) }.getOrNull() ?: return@launch
            lock.withLock {
                if (read(json(draft.id)) != draft) return@withLock
                runCatching { picture(draft.id).outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
                publish()
            }
        }
    }

    suspend fun load(id: UUID): VideoDraft? = withContext(Dispatchers.IO) {
        lock.withLock { read(json(id)) }
    }

    suspend fun delete(id: UUID) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (latest?.id == id) latest = null
            json(id).delete()
            picture(id).delete()
            val remaining = all() ?: return@withLock
            publish(remaining)
            val inUse = VideoDraft.mediaInUse(remaining) ?: return@withLock
            MediaKeeper.removeUnused(context, inUse)
        }
    }

    private fun json(id: UUID) = File(dir, "$id.json")
    private fun picture(id: UUID) = File(dir, "$id.jpg")
    private fun read(file: File): VideoDraft? = runCatching {
        // A replacement character in a file name could make a needed copy look unused.
        VideoDraft.decode(file.readBytes().decodeToString(throwOnInvalidSequence = true))
    }.getOrNull()
    private fun all(): List<VideoDraft?>? = dir.listFiles { f -> f.extension == "json" }?.map(::read)

    private fun write(draft: VideoDraft): Boolean = try {
        json(draft.id).replaceSafely { it.write(draft.encoded().toByteArray()) }
        true
    } catch (e: IOException) {
        Log.w("AURUM", "video draft not written", e)
        false
    }

    private suspend fun publish(remaining: List<VideoDraft?>? = null) = withContext(Dispatchers.IO) {
        val drafts = remaining ?: all() ?: return@withContext
        val templates = VideoContent.get(context).templates
        _drafts.value = drafts.filterNotNull().map { draft ->
            val project = draft.project
            val look = project.operations.firstNotNullOfOrNull { (it.kind as? OperationKind.Look)?.look?.lookID }
            val file = picture(draft.id)
            VideoDraftSummary(
                draft.id, templates.firstOrNull { it.id == project.templateID }?.name ?: look?.let { catalog.look(it)?.name }, project.modifiedAt, project.duration,
                file.takeIf { it.isFile }, file.lastModified(),
            )
        }.sortedByDescending { it.modifiedAt }
    }
}
