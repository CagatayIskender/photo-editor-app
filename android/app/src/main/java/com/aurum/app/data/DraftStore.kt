package com.aurum.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.aurum.app.imaging.EditRendering
import com.aurum.app.imaging.ImageLoader
import com.aurum.app.imaging.PhotoTouching
import com.aurum.core.render.PixelRenderer
import com.aurum.core.EditDocument
import com.aurum.core.LookCatalog
import com.aurum.core.photoTouches
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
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
 */
class DraftStore(private val context: Context, private val catalog: LookCatalog, private val renderer: PixelRenderer) {
    private val dir = File(context.filesDir, "drafts").apply { mkdirs() }
    private val _drafts = MutableStateFlow<List<DraftSummary>>(emptyList())
    val drafts: StateFlow<List<DraftSummary>> = _drafts

    suspend fun refresh() = withContext(Dispatchers.IO) {
        _drafts.value = dir.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull { file ->
            val doc = runCatching { EditDocument.decode(file.readText()) }.getOrNull() ?: return@mapNotNull null
            val thumb = File(dir, "${doc.id}.jpg")
            DraftSummary(doc.id, title(doc), doc.modifiedAt, thumb.takeIf { it.isFile }, thumb.lastModified())
        }.sortedByDescending { it.modifiedAt }
    }

    suspend fun save(document: EditDocument, thumbnail: Bitmap?) = withContext(Dispatchers.IO) {
        File(dir, "${document.id}.json").writeText(document.encoded())
        if (thumbnail != null) {
            File(dir, "${document.id}.jpg").outputStream().use { thumbnail.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        }
        refresh()
    }

    suspend fun load(id: UUID): EditDocument? = withContext(Dispatchers.IO) {
        runCatching { EditDocument.decode(File(dir, "$id.json").readText()) }.getOrNull()
    }

    suspend fun delete(id: UUID) = withContext(Dispatchers.IO) {
        File(dir, "$id.jpg").delete()
        File(dir, "$id.json").delete()
        refresh()
    }

    /**
     * Drafts saved by earlier versions have a picture made for a small tile.
     * This renders it again at [THUMBNAIL_SIZE], once, when it is about to be
     * shown large. It stays as it is when the photo can no longer be read.
     */
    suspend fun sharpen(id: UUID) {
        val file = File(dir, "$id.jpg")
        val made = withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (maxOf(bounds.outWidth, bounds.outHeight) > OLD_THUMBNAIL_SIZE) return@withContext false
            val doc = load(id) ?: return@withContext false
            runCatching {
                val uri = Uri.parse(doc.source.localIdentifier)
                val photo = ImageLoader.decode(context, uri, THUMBNAIL_SIZE) ?: return@runCatching false
                val touches = doc.photoTouches
                val source = if (touches.isEmpty()) photo else PhotoTouching(context, uri).touching(photo, touches)
                val picture = EditRendering.render(renderer, doc, source)
                // A heavy crop can leave less than the old picture had, and
                // the user may have deleted the draft meanwhile.
                if (maxOf(picture.width, picture.height) <= OLD_THUMBNAIL_SIZE || !File(dir, "$id.json").isFile) return@runCatching false
                file.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            }.getOrDefault(false)
        }
        if (made) refresh()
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
