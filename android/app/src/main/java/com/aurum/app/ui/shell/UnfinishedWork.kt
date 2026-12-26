package com.aurum.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.aurum.app.data.DraftSummary
import com.aurum.app.data.PrintSummary
import com.aurum.app.data.VideoDraftSummary
import com.aurum.app.ui.AppViewModel
import java.io.File
import java.time.Instant
import java.util.UUID

/** Something the user started and has not printed yet: what Salon offers to continue and the Vault keeps under Drafts. */
data class UnfinishedWork(
    val id: UUID,
    /** Its look, or a video's template in English. Null means untitled. */
    val title: String?,
    val modifiedAt: Instant,
    val thumbnail: File?,
    /** Changes when the picture is made again. */
    val pictureMadeAt: Long,
    /** The length of a video in seconds; null for a photo. */
    val duration: Double? = null,
) {
    val isVideo: Boolean get() = duration != null
}

/**
 * The drafts that still wait for their print, newest first. An edit is
 * finished when it was printed at or after its last change; changing it
 * again makes it unfinished again.
 */
fun unfinishedWork(drafts: List<DraftSummary>, videos: List<VideoDraftSummary>, prints: List<PrintSummary>): List<UnfinishedWork> {
    val printedAt = mutableMapOf<UUID, Instant>()
    for (print in prints) {
        val id = print.record.documentID ?: continue
        printedAt[id] = maxOf(printedAt[id] ?: Instant.MIN, print.record.createdAt)
    }
    val photoWork = drafts.map { UnfinishedWork(it.id, it.title, it.modifiedAt, it.thumbnail, it.pictureMadeAt) }
    val videoWork = videos.map { UnfinishedWork(it.id, it.title, it.modifiedAt, it.thumbnail, it.pictureMadeAt, it.duration) }
    return (photoWork + videoWork)
        .filter { work -> printedAt[work.id]?.let { it < work.modifiedAt } ?: true }
        .sortedByDescending { it.modifiedAt }
}

/** The prints on show, newest first; a deleted one is out at once. */
@Composable
fun AppViewModel.visiblePrints(): List<PrintSummary> {
    val prints by container.prints.prints.collectAsState()
    val hidden = hidden
    return remember(prints, hidden) { prints.filter { it.record.id !in hidden } }
}

/** The edits that wait for their print, without the ones just deleted. */
@Composable
fun AppViewModel.visibleWork(): List<UnfinishedWork> {
    val drafts by container.drafts.drafts.collectAsState()
    val videoDrafts by container.videoDrafts.drafts.collectAsState()
    val prints by container.prints.prints.collectAsState()
    val hidden = hidden
    // Hidden prints still count here: an edit must not flash up as unfinished while its print can be brought back.
    return remember(drafts, videoDrafts, prints, hidden) { unfinishedWork(drafts, videoDrafts, prints).filter { it.id !in hidden } }
}
