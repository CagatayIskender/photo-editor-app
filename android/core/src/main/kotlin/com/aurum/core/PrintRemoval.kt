package com.aurum.core

import java.time.Instant
import java.util.UUID

/** Only the last visible print of an existing, finished edit takes that edit with it. */
fun PrintRecord.editToRemove(visible: List<PrintRecord>, modifiedAt: Instant?): UUID? {
    val edit = documentID ?: return null
    if (modifiedAt == null || modifiedAt > createdAt) return null
    return edit.takeIf { visible.none { it.id != id && it.documentID == edit } }
}
