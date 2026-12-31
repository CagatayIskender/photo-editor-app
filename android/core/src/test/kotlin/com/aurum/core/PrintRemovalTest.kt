package com.aurum.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

class PrintRemovalTest {
    @Test fun onlyTheLastPrintOfAFinishedEditNeedsConfirmation() {
        val edit = UUID.randomUUID()
        val print = PrintRecord(documentID = edit, width = 80, height = 60)
        val other = print.copy(id = UUID.randomUUID())
        val unlinked = print.copy(id = UUID.randomUUID(), documentID = null)
        assertNull(print.editToRemove(listOf(print, other), print.createdAt))
        assertNull(print.editToRemove(listOf(print), print.createdAt.plusSeconds(1)))
        assertNull(print.editToRemove(listOf(print), null))
        assertNull(unlinked.editToRemove(listOf(unlinked), print.createdAt))
        assertEquals(edit, print.editToRemove(listOf(print, unlinked), print.createdAt))
    }
}
