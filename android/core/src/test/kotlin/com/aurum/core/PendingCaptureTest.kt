package com.aurum.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

class PendingCaptureTest {
    @get:Rule val folder = TemporaryFolder()
    private val bytes = byteArrayOf(1, 2, 3)
    private fun capture() = PendingCapture.start(folder.root).also { it.file.writeBytes(bytes) }

    @Test fun relaunchFindsOnlyUnfinishedShotsAndKeepsTheSameDraftId() {
        folder.newFile("AURUM-old.jpg").writeBytes(bytes)
        PendingCapture.start(folder.root)
        val shot = capture()
        val recovered = PendingCapture.pending(folder.root).single()
        assertEquals(shot.id, recovered.id)
        val doc = EditDocument(id = recovered.id, source = SourceAsset(recovered.file.toURI().toString(), PixelSize(10, 10)))
        val draft = File(folder.root, "${doc.id}.json")
        recovered.recover(draft) {
            draft.replaceSafely { it.write(doc.encoded().toByteArray()) }
            // Simulate another kill before the marker could be retired.
        }
        val retry = PendingCapture.pending(folder.root).single()
        assertEquals(doc.id, retry.id)
        retry.recover(draft) { error("Replaced an existing edit") }
        assertTrue(PendingCapture.pending(folder.root).isEmpty())
        assertEquals(doc, EditDocument.decode(draft.readText()))
        assertArrayEquals(bytes, recovered.file.readBytes())
    }

    @Test fun anExplicitDeletionCancelsRecoveryAfterARetry() {
        val shot = capture()
        PendingCapture.forget(folder.root, shot.id)
        assertTrue(PendingCapture.pending(folder.root).isEmpty())
        assertArrayEquals(bytes, shot.file.readBytes())
    }

    @Test fun aPublishedCopyNeedsNoRecovery() {
        val shot = capture()
        val copy = ByteArrayOutputStream()
        assertTrue(shot.fillGalleryEntry({ copy }, { true }, { error("Removed a published photo") }))
        assertArrayEquals(bytes, copy.toByteArray())
        assertTrue(PendingCapture.pending(folder.root).isEmpty())
        assertArrayEquals(bytes, shot.file.readBytes())
    }

    @Test fun missingStreamAndFailedPublishRemoveTheRowAndKeepTheOriginalPending() {
        val shot = capture()
        var removed = 0
        assertFalse(shot.fillGalleryEntry({ null }, { error("Published an empty photo") }, { removed++ }))
        assertFalse(shot.fillGalleryEntry({ ByteArrayOutputStream() }, { false }, { removed++ }))
        assertEquals(2, removed)
        assertEquals(shot.id, PendingCapture.pending(folder.root).single().id)
    }

    @Test fun failureOnCloseStillRemovesTheRow() {
        val shot = capture()
        val output = object : ByteArrayOutputStream() {
            override fun close() { throw IOException("disk full") }
        }
        var removed = false
        assertThrows(IOException::class.java) {
            shot.fillGalleryEntry({ output }, { error("Published a failed write") }, { removed = true })
        }
        assertTrue(removed)
        assertEquals(shot.id, PendingCapture.pending(folder.root).single().id)
    }
}
