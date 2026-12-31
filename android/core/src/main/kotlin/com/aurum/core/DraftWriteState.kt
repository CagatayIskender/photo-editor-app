package com.aurum.core

import java.util.concurrent.CancellationException

/** One Studio's ordered writes. A null document means undo removed the need for a draft. */
class DraftWriteState(opened: EditDocument?) {
    enum class Result { Saved, Failed, Superseded }

    inner class Revision internal constructor(val number: Long, val document: EditDocument?) {
        /** Called on the serial disk queue. Even a skipped request has a result. */
        fun write(stored: EditDocument?, onFailure: (Exception) -> Unit, action: () -> Unit): Result {
            if (this !== requested) return Result.Superseded
            if (document != null && stored == document) return Result.Saved
            return try {
                action()
                Result.Saved
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFailure(e)
                Result.Failed
            }
        }
    }

    // Only the disk queue reads requested off the main thread.
    @Volatile var requested = Revision(0, opened)
        private set
    var persisted = requested
        private set
    var pending = false
        private set
    var failed = false
        private set

    /** Join a pending write, but always allow the same failed edit to be tried again. */
    fun request(document: EditDocument?): Revision? {
        if (requested.document == document && !failed) return null
        requested = Revision(requested.number + 1, document)
        pending = true
        failed = false
        return requested
    }

    fun complete(revision: Revision, result: Result) {
        if (result == Result.Saved && revision.number > persisted.number) persisted = revision
        if (revision !== requested || !pending) return
        pending = false
        failed = result != Result.Saved
    }

    /** A change made while closing must finish too, even if the previous write succeeded. */
    suspend fun canLeaveAfter(awaitWrite: suspend () -> Unit): Boolean {
        do {
            val current = requested
            if (pending) awaitWrite()
        } while (current !== requested)
        return !pending && !failed && persisted === requested
    }
}

/** Optional image analysis may fail, but cancellation must stop the rest of the work. */
inline fun <T> studioImageOrNull(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
} catch (_: OutOfMemoryError) {
    null
}
