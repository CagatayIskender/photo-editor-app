package com.aurum.core

import com.aurum.core.render.RenderPurpose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.concurrent.CancellationException

class RenderPurposeTest {
    @Test fun onlyOrdinaryReadFailuresCountAsMissingDuringExport() {
        for (purpose in RenderPurpose.entries) {
            assertNull(purpose.decode<String> { throw SecurityException() })
            assertThrows(CancellationException::class.java) {
                purpose.decode<String> { throw CancellationException() }
            }
        }
        assertNull(RenderPurpose.preview.decode<String> { throw OutOfMemoryError() })
        assertThrows(OutOfMemoryError::class.java) {
            RenderPurpose.export.decode<String> { throw OutOfMemoryError() }
        }
    }

    @Test fun onlyAnExportNeedsTheChosenBackgroundPhoto() {
        val touch = PhotoTouch(PhotoTouch.Kind.background, background = PhotoTouch.PHOTO, photo = "picked")
        RenderPurpose.preview.checkBackground(touch, available = false, hasPerson = false)
        RenderPurpose.export.checkBackground(touch, available = true, hasPerson = true)
        RenderPurpose.export.checkBackground(PhotoTouch(PhotoTouch.Kind.background, background = "ivory"), false, false)
        RenderPurpose.export.checkBackground(PhotoTouch(PhotoTouch.Kind.blur), false, false)
        assertThrows(IllegalStateException::class.java) {
            RenderPurpose.export.checkBackground(touch, available = true, hasPerson = false)
        }
        for (missing in listOf(touch, touch.copy(photo = null))) {
            assertThrows(RenderPurpose.MissingBackground::class.java) {
                RenderPurpose.export.checkBackground(missing, available = false, hasPerson = true)
            }
        }
    }

    @Test fun emptyCellsNeedNoImageButAnUnreadablePhotoStopsOnlyThePrint() {
        val cell = CollageProject.Cell(SourceAsset("picked", PixelSize(100, 100)))
        val project = CollageProject.of(CollageLayout.library.first { it.photoCount >= 2 }, listOf(null, cell))
        assertNull(RenderPurpose.export.cellPhoto<String>(project, 0) { error("empty cell was decoded") })
        assertEquals("photo", RenderPurpose.export.cellPhoto(project, 1) { "photo" })
        assertNull(RenderPurpose.preview.cellPhoto<String>(project, 1) { null })
        val failure = assertThrows(RenderPurpose.MissingCellPhoto::class.java) {
            RenderPurpose.export.cellPhoto<String>(project, 1) { null }
        }
        assertEquals(1, failure.index)
    }
}
