package com.aurum.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class SafeFileTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun replacesTheContent() {
        val file = File(folder.root, "a.json")
        file.replaceSafely { it.write("a longer first version".toByteArray()) }
        file.replaceSafely { it.write("second".toByteArray()) }
        assertEquals("second", file.readText())
        assertEquals(listOf("a.json"), folder.root.list()!!.toList())
    }

    @Test
    fun aWriteThatFailsHalfwayLeavesTheOldFile() {
        val file = File(folder.root, "a.json").apply { writeText("first") }
        assertThrows(IOException::class.java) {
            file.replaceSafely {
                it.write("sec".toByteArray())
                throw IOException("disk full")
            }
        }
        assertEquals("first", file.readText())
        assertEquals(listOf("a.json"), folder.root.list()!!.toList())
    }

    @Test
    fun leftoversOfAnInterruptedWriteAreReplaced() {
        val file = File(folder.root, "a.json").apply { writeText("first") }
        File(folder.root, "a.json.tmp").writeText("half of an earlier write that was cut off")
        file.replaceSafely { it.write("second".toByteArray()) }
        assertEquals("second", file.readText())
    }
}
