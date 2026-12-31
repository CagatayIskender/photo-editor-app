package com.aurum.core

import com.aurum.core.DraftWriteState.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.startCoroutine
import kotlin.coroutines.suspendCoroutine

class DraftWriteStateTest {
    @get:Rule val folder = TemporaryFolder()
    private val opened = TestSupport.document()
    private val edited = opened.applyLook("film.a")

    @Test fun failedReplacementKeepsTheOldFileAndTheSameEditCanRetry() {
        val file = File(folder.root, "photo.json")
        file.replaceSafely { it.write(opened.encoded().toByteArray()) }
        val state = DraftWriteState(opened)
        val first = state.request(edited)!!
        assertTrue(state.pending)
        assertNull(state.request(edited))
        val result = first.write(opened, { assertTrue(it is IOException) }) {
            file.replaceSafely {
                it.write(1)
                throw IOException("disk full")
            }
        }
        state.complete(first, result)
        assertEquals(Result.Failed, result)
        assertEquals(opened.encoded(), file.readText())
        assertEquals(opened, state.persisted.document)
        assertTrue(state.failed)
        assertFalse(state.pending)

        val retry = state.request(edited)!!
        state.complete(retry, retry.write(opened, { throw it }) {
            file.replaceSafely { it.write(edited.encoded().toByteArray()) }
        })
        assertEquals(edited.encoded(), file.readText())
        assertEquals(retry, state.persisted)
        assertFalse(state.pending)
        assertFalse(state.failed)
        assertNull(state.request(edited))
    }

    @Test fun undoBeforeWritingAndAlreadyStoredBothFinishWithoutWriting() {
        val state = DraftWriteState(opened)
        val first = state.request(edited)!!
        val undo = state.request(opened)!!
        val skipped = first.write(opened, { throw it }) { error("obsolete") }
        assertEquals(Result.Superseded, skipped)
        state.complete(first, skipped)
        assertTrue(state.pending)
        val saved = undo.write(opened, { throw it }) { error("already stored") }
        assertEquals(Result.Saved, saved)
        state.complete(undo, saved)
        assertEquals(undo, state.persisted)
        assertFalse(state.pending)
        assertFalse(state.failed)
    }

    @Test fun aLateCompletionCannotChangeANewerFailureOrSuccess() {
        val state = DraftWriteState(null)
        val first = state.request(edited)!!
        val second = state.request(edited.applyLook("film.b"))!!
        state.complete(second, Result.Failed)
        state.complete(first, Result.Saved)
        assertTrue(state.failed)
        assertEquals(first, state.persisted)
        val retry = state.request(second.document)!!
        val latest = state.request(edited)!!
        state.complete(latest, Result.Saved)
        state.complete(retry, Result.Failed)
        assertFalse(state.failed)
        assertEquals(latest, state.persisted)
    }

    @Test fun undoDuringTheFirstWriteQueuesRemovalAndRedoWritesAgain() {
        val state = DraftWriteState(null)
        assertNull(state.request(null))
        val first = state.request(edited)!!
        val removal = state.request(null)!!
        state.complete(first, Result.Saved)
        assertTrue(state.pending)
        state.complete(removal, Result.Saved)
        assertNull(state.persisted.document)
        assertTrue(state.request(edited)!!.number > removal.number)
    }

    @Test fun closeSuspendsUntilTheNewestWriteFinishes() {
        val state = DraftWriteState(opened)
        val first = state.request(edited)!!
        var decision: Boolean? = null
        lateinit var waiting: Continuation<Unit>
        val close = suspend { state.canLeaveAfter { suspendCoroutine { waiting = it } } }
        close.startCoroutine(Continuation(EmptyCoroutineContext) { decision = it.getOrThrow() })
        assertNull(decision)
        val second = state.request(edited.applyLook("film.b"))!!
        state.complete(first, Result.Saved)
        waiting.resume(Unit)
        assertNull(decision)
        state.complete(second, Result.Failed)
        waiting.resume(Unit)
        assertEquals(false, decision)
        val retry = state.request(second.document)!!
        close.startCoroutine(Continuation(EmptyCoroutineContext) { decision = it.getOrThrow() })
        state.complete(retry, Result.Saved)
        waiting.resume(Unit)
        assertEquals(true, decision)
    }

    @Test fun cancelledAnalysisCannotPublishFallbacksOrStartAnotherImage() {
        assertNull(studioImageOrNull { throw IOException() })
        assertThrows(CancellationException::class.java) {
            studioImageOrNull { throw CancellationException() }
            error("continued after cancellation")
        }
    }
}
