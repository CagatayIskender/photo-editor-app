package com.aurum.app.ui.shell

import com.aurum.app.data.AtelierDraftSummary
import com.aurum.app.data.DraftSummary
import com.aurum.app.data.PrintSummary
import com.aurum.app.data.VideoDraftSummary
import com.aurum.core.AtelierDraft
import java.io.File
import java.time.Instant
import java.util.UUID

/** What kind of work was left unfinished. */
enum class WorkKind { photo, video, collage, carousel, depthMotion }

/** Something the user started and has not printed yet: what Salon offers to continue and the Vault keeps under Drafts. */
data class UnfinishedWork(
    val id: UUID,
    val kind: WorkKind,
    /** Its look, or a video's template in English. Null means untitled. */
    val title: String?,
    val modifiedAt: Instant,
    val thumbnail: File?,
    /** Changes when the picture is made again. */
    val pictureMadeAt: Long,
    /** The length of a video in seconds; null for anything else. */
    val duration: Double? = null,
)

/**
 * The drafts that still wait for their print, newest first. An edit is
 * finished when it was printed at or after its last change; changing it
 * again makes it unfinished again.
 */
fun unfinishedWork(
    drafts: List<DraftSummary>, videos: List<VideoDraftSummary>, atelier: List<AtelierDraftSummary>, prints: List<PrintSummary>,
): List<UnfinishedWork> {
    val printedAt = mutableMapOf<UUID, Instant>()
    for (print in prints) {
        val id = print.record.documentID ?: continue
        printedAt[id] = maxOf(printedAt[id] ?: Instant.MIN, print.record.createdAt)
    }
    val photoWork = drafts.map { UnfinishedWork(it.id, WorkKind.photo, it.title, it.modifiedAt, it.thumbnail, it.pictureMadeAt) }
    val videoWork = videos.map { UnfinishedWork(it.id, WorkKind.video, it.title, it.modifiedAt, it.thumbnail, it.pictureMadeAt, it.duration) }
    val atelierWork = atelier.map {
        val kind = when (it.kind) {
            AtelierDraft.Kind.collage -> WorkKind.collage
            AtelierDraft.Kind.carousel -> WorkKind.carousel
            AtelierDraft.Kind.depthMotion -> WorkKind.depthMotion
        }
        UnfinishedWork(it.id, kind, null, it.modifiedAt, it.thumbnail, it.pictureMadeAt)
    }
    return (photoWork + videoWork + atelierWork)
        .filter { work -> printedAt[work.id]?.let { it < work.modifiedAt } ?: true }
        .sortedByDescending { it.modifiedAt }
}
