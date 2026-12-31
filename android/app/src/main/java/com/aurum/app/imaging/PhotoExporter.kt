package com.aurum.app.imaging

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.aurum.core.CalendarDay
import com.aurum.core.EditDocument
import com.aurum.core.ExportDecision
import com.aurum.core.FilmFrame
import com.aurum.core.FinishLayout
import com.aurum.core.NormalizedRect
import com.aurum.core.PixelSize
import com.aurum.core.PrintFinish
import com.aurum.core.photoTouches
import com.aurum.core.render.PixelRenderer
import com.aurum.core.render.RenderPurpose
import com.aurum.app.data.PrintStore
import com.aurum.app.ondevice.FaceCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Renders a full edit and saves it to the photo library (Pictures/AURUM) as
 * JPEG, applying the export rules from [com.aurum.core.ExportGate]: free
 * exports are at most 2048 px on the long side with the watermark; members
 * export at full resolution, limited only by the memory this device gives us.
 */
class PhotoExporter(
    val context: Context,
    private val renderer: PixelRenderer,
    private val painter: OverlayPainter,
    private val watermarkText: String,
) {
    class ExportFailed(message: String) : Exception(message)

    /** The saved photo and a small copy of exactly what was saved, mark and overlays included. */
    class FinishedPrint(
        val uri: Uri, val width: Int, val height: Int, val thumbnail: Bitmap,
        /** Where the photo is inside its paper or film; null when it fills the print. */
        val window: NormalizedRect?,
    )

    /** How a print is finished: what it is on, and whether it carries the photo's own date. */
    data class Finishing(val finish: PrintFinish = PrintFinish.plain, val hasDate: Boolean = false, val frame: FilmFrame = FilmFrame(1, null)) {
        val isPlain: Boolean get() = finish == PrintFinish.plain && !hasDate
    }

    private val finisher = FinishPainter(painter)

    /** [photo] in its finish. The preview and the saved file are both made here. */
    fun finish(photo: Bitmap, finishing: Finishing, day: CalendarDay?, isMarked: Boolean): FinishedPicture {
        val stamp = if (finishing.hasDate && day != null) PhotoDate.stamp(context, day) else null
        val layout = FinishLayout.of(finishing.finish, photo.width, photo.height, stamp, finishing.frame, isCornerTaken = isMarked)
        return FinishedPicture(finisher.finish(photo, layout), layout.window)
    }

    /** Renders and saves the edit. A photo too large for memory is tried again smaller before giving up. */
    suspend fun export(document: EditDocument, source: Uri, decision: ExportDecision.Allowed, suffix: String = "", finishing: Finishing = Finishing()): FinishedPrint =
        withContext(Dispatchers.Default) {
            val full = ImageLoader.size(context, source) ?: throw ExportFailed("unreadable source")
            var limit = decodeLongEdge(full.width, full.height, document, decision.maxPixelSize)
            while (true) {
                currentCoroutineContext().ensureActive()
                try {
                    return@withContext exportAt(limit, document, source, decision, suffix, finishing)
                } catch (e: OutOfMemoryError) {
                    if (limit <= SMALLEST_RETRY) throw ExportFailed("out of memory")
                    limit = limit * 2 / 3
                }
            }
            @Suppress("UNREACHABLE_CODE")
            throw ExportFailed("unreachable")
        }

    private suspend fun exportAt(limit: Int, document: EditDocument, source: Uri, decision: ExportDecision.Allowed, suffix: String, finishing: Finishing): FinishedPrint {
        var held: Bitmap? = null
        try {
            val photo = ImageLoader.decode(context, source, limit, RenderPurpose.export) ?: throw ExportFailed("decode failed")
            held = photo
            val touches = document.photoTouches
            val touched = if (touches.isEmpty()) photo else {
                PhotoTouching(context, source, RenderPurpose.export).touching(photo, touches).also { photo.recycle() }
            }
            held = touched
            val faces = if (EditRendering.needsFaces(document)) FaceCache.faces(source.toString(), touched) else emptyList()
            var image = EditRendering.render(renderer, document, touched, faces = faces)
            held = image
            if (image !== touched) touched.recycle()
            decision.maxPixelSize?.let { longest ->
                // The limit is for the whole print, so paper and film take their share of it.
                val room = FinishLayout.pictureSize(finishing.finish, image.width, image.height, longest)
                image = EditRendering.fitting(image, max(room.width, room.height))
            }
            held = image

            if (decision.watermark || document.overlays.any { !it.isHidden }) {
                val canvasBitmap = if (image.isMutable) image else image.copy(Bitmap.Config.ARGB_8888, true).also { image.recycle() }
                held = canvasBitmap
                painter.draw(
                    Canvas(canvasBitmap), document.overlays,
                    canvasBitmap.width.toFloat(), canvasBitmap.height.toFloat(),
                    if (decision.watermark) watermarkText else null,
                )
                image = canvasBitmap
            }
            var window: NormalizedRect? = null
            if (!finishing.isPlain) {
                val finished = finish(image, finishing, PhotoDate.taken(context, source), decision.watermark)
                image.recycle()
                image = finished.bitmap
                held = image
                window = finished.window.takeIf { finishing.finish != PrintFinish.plain }
            }
            // Cancelled while rendering: leave nothing behind in the library.
            currentCoroutineContext().ensureActive()
            val thumbnail = thumbnail(image)
            val uri = withContext(Dispatchers.IO) { save(image, suffix) }
            return FinishedPrint(uri, image.width, image.height, thumbnail, window)
        } finally {
            held?.recycle()
        }
    }

    /** Saves [bitmap] to Pictures/AURUM. [suffix] (e.g. "_2") keeps a series, such as carousel panels, in order. */
    suspend fun saveToLibrary(bitmap: Bitmap, suffix: String = ""): Uri = withContext(Dispatchers.IO) { save(bitmap, suffix) }

    /**
     * How large to decode the photo. Free exports only need enough pixels for
     * a 2048 px result after the crop; member exports use full resolution
     * unless that would not fit in memory.
     */
    private fun decodeLongEdge(width: Int, height: Int, document: EditDocument, maxPixelSize: Int?): Int {
        val longest = max(width, height)
        var limit = longest
        if (maxPixelSize != null) {
            val r = document.crop.rect
            val fraction = min(r.width, r.height).coerceIn(0.05, 1.0)
            limit = min(longest, ceil(maxPixelSize / fraction).toInt())
        }
        return min(limit, memoryLongEdge(width, height)).coerceAtLeast(256)
    }

    /** The longest side this device has the memory to finish. */
    private fun memoryLongEdge(width: Int, height: Int): Int {
        // About 24 bytes per pixel at peak: source bitmap, pixel array, graded bitmap,
        // cropped copy and two float planes for blurs.
        val budget = Runtime.getRuntime().maxMemory() * 0.6
        val maxPixels = budget / 24.0
        val aspect = width.toDouble() / height
        return (if (aspect >= 1) sqrt(maxPixels * aspect) else sqrt(maxPixels / aspect)).toInt()
    }

    /** Whether a member's save keeps every pixel, so the export sheet only says so when it is true. */
    fun keepsFullSize(size: PixelSize): Boolean = max(size.width, size.height) <= memoryLongEdge(size.width, size.height)

    private fun fileName(suffix: String = ""): String =
        "AURUM_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + suffix + ".jpg"

    private fun save(bitmap: Bitmap, suffix: String = ""): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName(suffix))
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/AURUM")
            values.put(MediaStore.Images.Media.IS_PENDING, 1)
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            // Android 8 and 9: needs WRITE_EXTERNAL_STORAGE, requested by the export sheet.
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "AURUM").apply { mkdirs() }
            @Suppress("DEPRECATION")
            values.put(MediaStore.Images.Media.DATA, File(dir, values.getAsString(MediaStore.Images.Media.DISPLAY_NAME)).absolutePath)
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val uri = resolver.insert(collection, values) ?: throw ExportFailed("insert failed")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)) throw ExportFailed("encode failed")
            } ?: throw ExportFailed("no output stream")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            }
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    companion object {
        private const val SMALLEST_RETRY = 1200

        /** A copy of a finished picture for [PrintStore]; always a new bitmap. */
        fun thumbnail(image: Bitmap): Bitmap {
            val scale = minOf(1.0, PrintStore.THUMBNAIL_SIZE.toDouble() / max(image.width, image.height))
            val w = max(1, (image.width * scale).toInt())
            val h = max(1, (image.height * scale).toInt())
            val small = Bitmap.createScaledBitmap(image, w, h, true)
            return if (small === image) image.copy(Bitmap.Config.ARGB_8888, false) else small
        }
    }
}
