package com.aurum.app.collage

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.aurum.app.data.AtelierDraftStore
import com.aurum.app.imaging.ImageLoader
import com.aurum.app.video.MediaKeeper
import com.aurum.core.AtelierDraft
import com.aurum.core.SourceAsset
import com.aurum.core.wholeSeconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

/** A collage, carousel or 3D move on screen. Its work is kept as it is made, so closing asks nothing. */
interface AtelierSession {
    /** Hands the work to the drafts as it is now. The system may end the app any time after it leaves the screen. */
    fun keep(withPicture: Boolean)

    /** Called when the screen closes. */
    fun close()
}

/** A picked photo, kept readable for the draft. Null when it can't be read. Call off the main thread. */
fun atelierSource(context: Context, uri: Uri): SourceAsset? {
    val kept = MediaKeeper.keep(context, uri, MediaKeeper.ATELIER)
    return runCatching { ImageLoader.size(context, kept) }.getOrNull()?.let { SourceAsset(kept.toString(), it) }
}

/**
 * Hands the work of an [AtelierSession] to its drafts. [work] is what is on
 * screen, under the given id, or null while there is no photo in it yet.
 * [opened] is the draft it was reopened from: until something changes, its
 * file and its date stay as they are, so finished work stays finished.
 */
class AtelierKeeper(
    private val drafts: AtelierDraftStore,
    private val scope: CoroutineScope,
    opened: AtelierDraft?,
    private val work: (UUID) -> AtelierDraft?,
) {
    val id: UUID = opened?.id ?: UUID.randomUUID()
    private var kept: AtelierDraft? = opened
    private var isPictured = opened != null
    private var movedAt = 0L
    private var restJob: Job? = null

    fun keep(withPicture: Boolean = false) {
        restJob?.cancel()
        val now = work(id)
        if (now == null) {
            if (kept != null) drafts.discard(id)
            kept = null
            return
        }
        val isChanged = !now.isSameWork(kept)
        if (!isChanged && (isPictured || !withPicture)) return
        val draft = if (isChanged) now.copy(modifiedAt = Instant.now().wholeSeconds) else kept ?: now
        kept = draft
        isPictured = withPicture
        drafts.save(draft, withPicture)
    }

    /** For a change still in progress, such as a turning dial: keeps it once it pauses. One job waits however often it moves. */
    fun keepAtRest() {
        movedAt = SystemClock.uptimeMillis()
        if (restJob?.isActive == true) return
        restJob = scope.launch {
            while (true) {
                val left = movedAt + REST_MILLIS - SystemClock.uptimeMillis()
                if (left <= 0) break
                delay(left)
            }
            keep()
        }
    }

    fun close() {
        keep(withPicture = true)
        drafts.relist()
    }

    private companion object {
        const val REST_MILLIS = 600L
    }
}
