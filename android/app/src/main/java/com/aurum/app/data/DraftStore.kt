package com.aurum.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.aurum.app.imaging.EditRendering
import com.aurum.app.imaging.ImageLoader
import com.aurum.app.imaging.PhotoTouching
import com.aurum.app.video.MediaKeeper
import com.aurum.core.render.PixelRenderer
import com.aurum.core.DraftWriteState
import com.aurum.core.EditDocument
import com.aurum.core.LookCatalog
import com.aurum.core.PendingCapture
import com.aurum.core.SourceAsset
import com.aurum.core.photoTouches
import com.aurum.core.replaceSafely
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Instant
import java.util.UUID

/** A saved draft as listed in the Vault. */
data class DraftSummary(
    val id: UUID,
    val title: String?,
    val modifiedAt: Instant,
    val thumbnail: File?,
    /** Changes when the thumbnail is made again. */
    val pictureMadeAt: Long,
)

/**
 * Stores each draft as `<id>.json` (the same JSON the iOS app writes) plus a
 * `<id>.jpg` thumbnail in app storage. The document's source identifier is
 * the photo's content URI, kept readable with a persisted URI permission.
 *
 * The Studio hands over changes as they are made. Only completed writes
 * can be recovered after the system ends the process.
 */
class DraftStore(private val context: Context, private val catalog: LookCatalog, private val renderer: PixelRenderer) {
    private val dir = File(context.filesDir, "drafts").apply { mkdirs() }
    private val captures = File(context.filesDir, "captures")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Reads and writes happen one at a time, in the order they were asked for, so an older state never lands last. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val _drafts = MutableStateFlow<List<DraftSummary>>(emptyList())
    val drafts: StateFlow<List<DraftSummary>> = _drafts

    /** What the file of the edit in hand holds. Touched on [disk] only. */
    private var stored: EditDocument? = null

    init {
        // Once per process, before refresh. A later Vault refresh must not pick up a live capture.
        scope.launch(disk) {
            for (shot in PendingCapture.pending(captures)) {
                shot.recover(json(shot.id)) { captureDocument(shot, isOnlyCopy = true) }
            }
        }
    }

    suspend fun refresh() = withContext(disk) { publish() }

    suspend fun openCapture(shot: PendingCapture, isOnlyCopy: Boolean): EditDocument? =
        withContext(disk) { captureDocument(shot, isOnlyCopy) }

    /** The camera and launch recovery both wait for the draft before retiring the marker. */
    private fun captureDocument(shot: PendingCapture, isOnlyCopy: Boolean): EditDocument? {
        val uri = Uri.fromFile(shot.file)
        val size = ImageLoader.size(context, uri) ?: return null
        val doc = EditDocument(id = shot.id, source = SourceAsset(uri.toString(), size))
        if (isOnlyCopy) {
            try {
                write(doc)
                shot.finish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AURUM", "capture not written", e)
            }
        }
        return doc
    }

    /** Lists the drafts again once everything handed over so far is written. */
    fun relist() {
        scope.launch(disk) { publish() }
    }

    /**
     * The store owns the write even if the Studio stops awaiting its result.
     * [drafts] changes with [relist], so the Salon stays still behind the Studio.
     */
    fun save(id: UUID, revision: DraftWriteState.Revision): Deferred<DraftWriteState.Result> =
        scope.async(disk) {
            revision.write(stored, { Log.w("AURUM", "draft not written", it) }) {
                val document = revision.document
                if (document != null) write(document) else discard(id)
            }
        }

    private fun write(document: EditDocument) {
        json(document.id).replaceSafely { it.write(document.encoded().toByteArray()) }
        stored = document
    }

    /**
     * Pictures only the saved revision. A picture that is behind the
     * edit ([isCurrent] false) stands in until [sharpen] makes it again.
     */
    fun setPicture(document: EditDocument, picture: Bitmap, isCurrent: Boolean) {
        scope.launch(disk) {
            val doc = stored?.takeIf { it.id == document.id } ?: read(json(document.id)) ?: return@launch
            if (doc != document) return@launch
            try {
                writePicture(doc, EditRendering.scaledCopy(picture, THUMBNAIL_SIZE), isCurrent)
            } catch (e: OutOfMemoryError) {
                Log.w("AURUM", "draft not pictured", e)
            }
        }
    }

    private fun writePicture(doc: EditDocument, picture: Bitmap, isCurrent: Boolean) = try {
        picture(doc.id).replaceSafely {
            if (!picture.compress(Bitmap.CompressFormat.JPEG, 85, it)) throw IOException("JPEG compression failed")
        }
        // Older than the edit, which is how [sharpen] knows.
        if (!isCurrent) picture(doc.id).setLastModified(json(doc.id).lastModified() - 1000)
        true
    } catch (e: IOException) {
        Log.w("AURUM", "draft not pictured", e)
        false
    }

    suspend fun load(id: UUID): EditDocument? = withContext(disk) { read(json(id))?.also { stored = it } }

    suspend fun delete(id: UUID) = withContext(disk) {
        PendingCapture.forget(captures, id)
        remove(id)
        publish()
        removeUnusedCopies()
    }

    /** Takes back a draft whose edit was undone altogether. */
    private fun discard(id: UUID) {
        Files.deleteIfExists(json(id).toPath())
        if (stored?.id == id) stored = null
        picture(id).delete()
    }

    private fun json(id: UUID) = File(dir, "$id.json")
    private fun picture(id: UUID) = File(dir, "$id.jpg")
    private fun read(file: File): EditDocument? = runCatching { EditDocument.decode(file.readText()) }.getOrNull()
    private fun files(): List<File> = dir.listFiles { f -> f.extension == "json" }.orEmpty().toList()
    private fun all(): List<EditDocument> = files().mapNotNull(::read)

    private fun publish() {
        _drafts.value = all().map { doc ->
            val thumb = picture(doc.id)
            DraftSummary(doc.id, title(doc), doc.modifiedAt, thumb.takeIf { it.isFile }, thumb.lastModified())
        }.sortedByDescending { it.modifiedAt }
    }

    private fun remove(id: UUID) {
        if (stored?.id == id) stored = null
        picture(id).delete()
        json(id).delete()
    }

    /** Clears copied photos no draft needs. None go while a draft can't be read, as it may need one. */
    private fun removeUnusedCopies() {
        val drafts = all()
        if (drafts.size < files().size) return
        val inUse = drafts.flatMapTo(mutableSetOf()) { doc -> listOf(doc.source.localIdentifier) + doc.photoTouches.mapNotNull { it.photo } }
        MediaKeeper.removeUnused(context, inUse, MediaKeeper.PHOTOS)
    }

    /**
     * Makes a draft's picture again, once, when it is about to be shown large
     * and the one it has is behind the edit, because the app was closed in the
     * middle of it, or was made for a small tile by an earlier version. It
     * stays as it is when the photo can no longer be read.
     */
    suspend fun sharpen(id: UUID) {
        val (doc, isBehind) = withContext(disk) {
            val isBehind = picture(id).lastModified() < json(id).lastModified()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (!isBehind) BitmapFactory.decodeFile(picture(id).path, bounds)
            if (!isBehind && maxOf(bounds.outWidth, bounds.outHeight) > OLD_THUMBNAIL_SIZE) null else read(json(id))?.to(isBehind)
        } ?: return
        val picture = withContext(Dispatchers.Default) {
            runCatching {
                val uri = Uri.parse(doc.source.localIdentifier)
                val photo = ImageLoader.decode(context, uri, THUMBNAIL_SIZE) ?: return@runCatching null
                val touches = doc.photoTouches
                val source = if (touches.isEmpty()) photo else PhotoTouching(context, uri).touching(photo, touches)
                EditRendering.render(renderer, doc, source)
            }.getOrNull()
        } ?: return
        // A heavy crop can leave less than the old picture had.
        if (!isBehind && maxOf(picture.width, picture.height) <= OLD_THUMBNAIL_SIZE) return
        withContext(disk) {
            // The user may have changed or deleted the draft meanwhile.
            if (read(json(id)) != doc) return@withContext
            if (writePicture(doc, picture, isCurrent = true)) publish()
        }
    }

    companion object {
        const val THUMBNAIL_SIZE = 1080
        private const val OLD_THUMBNAIL_SIZE = 360
    }

    /** Names a draft after its looks, for example "Linen + Graphite"; null means untitled. */
    private fun title(doc: EditDocument): String? {
        val names = doc.lookApplications.mapNotNull { catalog.look(it.lookID)?.name }
        return names.takeIf { it.isNotEmpty() }?.joinToString(" + ")
    }
}
