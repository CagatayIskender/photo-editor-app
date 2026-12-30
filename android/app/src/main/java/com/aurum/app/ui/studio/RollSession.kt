package com.aurum.app.ui.studio

import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.aurum.app.AppContainer
import com.aurum.app.imaging.EditRendering
import com.aurum.app.imaging.ImageLoader
import com.aurum.app.imaging.PhotoExporter
import com.aurum.core.EditDocument
import com.aurum.core.ExportDecision
import com.aurum.core.ExportGate
import com.aurum.core.NormalizedRect
import com.aurum.core.PrintRecord
import com.aurum.core.Roll
import com.aurum.core.SourceAsset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** One photo waiting for, or wearing, the look. */
class RollFrame(val uri: Uri) {
    enum class Status { chosen, skipped, waiting, printing, printed, failed }

    val id: UUID = UUID.randomUUID()
    /** The photo in the look, small; null until it is ready. */
    var picture by mutableStateOf<ImageBitmap?>(null)
        internal set
    var isUnreadable by mutableStateOf(false)
        internal set
    var status by mutableStateOf(Status.chosen)
        internal set
    /** The saved print in the library. */
    var saved: Uri? = null
        internal set
}

/**
 * The rest of the roll: the look of a saved edit on more photos, saved one
 * after another. Only one photo is in memory at a time. A photo that fails is
 * marked and passed over, and stopping lets the frame in hand finish, so no
 * print is ever half saved or saved twice.
 */
class RollSession(
    /** The edit as it was saved. */
    val document: EditDocument,
    /** The first photo, so it is not printed again. */
    private val first: Uri,
    private val exporter: PhotoExporter,
    private val container: AppContainer,
    private val scope: CoroutineScope,
    /** What the first photo was printed on; the others get the same, each with its own date. */
    val finishing: PhotoExporter.Finishing = PhotoExporter.Finishing(),
) {
    /** A finished print for the stage. */
    class Print(val id: UUID, val picture: ImageBitmap, val window: NormalizedRect? = null)

    private val _frames = mutableStateListOf<RollFrame>()
    val frames: List<RollFrame> get() = _frames
    var latest by mutableStateOf<Print?>(null)
        private set
    var isPrinting by mutableStateOf(false)
        private set
    var isStopping by mutableStateOf(false)
        private set
    /** Frames in the run under way, and how many of them are behind us. */
    var total by mutableIntStateOf(0)
        private set
    var done by mutableIntStateOf(0)
        private set

    val canContinue: Boolean = Roll.canContinue(document) || !finishing.isPlain
    private val rollID = UUID.randomUUID()

    fun count(status: RollFrame.Status) = _frames.count { it.status == status }

    /** How many more photos may be chosen; null for no limit. */
    fun room(): Int? = Roll.limit(container.membership.entitlement.value)
        ?.let { limit -> (limit - _frames.count { it.status != RollFrame.Status.skipped }).coerceAtLeast(0) }

    /** Adds photos, leaving out repeats and anything over the free limit. */
    fun add(uris: List<Uri>) {
        val fresh = uris.distinct().filter { uri -> uri != first && _frames.none { it.uri == uri } }
        val added = fresh.take(room() ?: fresh.size).map(::RollFrame)
        _frames += added
        scope.launch {
            for (frame in added) {
                frame.picture = preview(frame.uri)
                frame.isUnreadable = frame.picture == null
            }
        }
    }

    fun toggle(frame: RollFrame) {
        if (isPrinting) return
        when (frame.status) {
            RollFrame.Status.chosen -> frame.status = RollFrame.Status.skipped
            RollFrame.Status.skipped -> if (room() != 0) frame.status = RollFrame.Status.chosen
            else -> Unit
        }
    }

    fun print() = run(RollFrame.Status.chosen)

    fun retryFailed() = run(RollFrame.Status.failed)

    /** Stops after the frame in hand. */
    fun stop() {
        if (isPrinting) isStopping = true
    }

    private fun run(from: RollFrame.Status) {
        if (isPrinting) return
        val batch = _frames.filter { it.status == from }
        if (batch.isEmpty()) return
        isPrinting = true
        total = batch.size
        done = 0
        for (frame in batch) frame.status = RollFrame.Status.waiting
        scope.launch {
            try {
                for (frame in batch) {
                    if (isStopping) break
                    frame.status = RollFrame.Status.printing
                    frame.status = if (print(frame)) RollFrame.Status.printed else RollFrame.Status.failed
                    done++
                }
            } finally {
                for (frame in batch) if (frame.status == RollFrame.Status.waiting) frame.status = from
                isPrinting = false
                isStopping = false
            }
        }
    }

    private suspend fun print(frame: RollFrame): Boolean = try {
        val size = withContext(Dispatchers.IO) { ImageLoader.size(exporter.context, frame.uri) }
            ?: throw PhotoExporter.ExportFailed("unreadable photo")
        val edit = Roll.frame(document, SourceAsset(frame.uri.toString(), size))
        val allowed = ExportGate.decision(edit, container.membership.entitlement.value, container.catalog) as? ExportDecision.Allowed
            ?: throw PhotoExporter.ExportFailed("membership needed")
        val number = _frames.indexOf(frame) + 2
        val print = exporter.export(edit, frame.uri, allowed, suffix = "_%02d".format(number), finishing = finishing.copy(frame = finishing.frame.copy(number = number)))
        frame.saved = print.uri
        val record = PrintRecord(
            lookID = edit.lookApplications.lastOrNull()?.lookID, assetID = print.uri.toString(),
            width = print.width, height = print.height, rollID = rollID, window = print.window,
        )
        container.prints.record(record, print.thumbnail)
        latest = Print(frame.id, print.thumbnail.asImageBitmap(), print.window)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("AURUM", "roll frame not printed", e)
        false
    }

    private suspend fun preview(uri: Uri): ImageBitmap? = withContext(Dispatchers.Default) {
        runCatching {
            val small = ImageLoader.decode(exporter.context, uri, FRAME_SIZE) ?: return@runCatching null
            EditRendering.render(container.renderer, Roll.frame(document, SourceAsset("", document.source.pixelSize)), small).asImageBitmap()
        }.getOrNull()
    }

    private companion object {
        const val FRAME_SIZE = 320
    }
}
