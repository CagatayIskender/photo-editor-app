package com.aurum.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

class PresetFileTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = File(folder.root, "presets.json")
    private val first = Preset(name = "First", operations = emptyList())
    private val second = Preset(name = "Second", operations = emptyList())
    private var shown = emptyList<Preset>()
    private fun store() = PresetFile(file) { shown = it }

    @Test fun coldAddAndDeleteUseTheFileEvenAfterRefresh() {
        store().add(first)
        val links = store()
        links.add(second)
        assertEquals(listOf(first, second), shown)
        links.refresh()
        val renamed = first.copy(name = "Renamed")
        store().add(renamed)
        links.delete(second.id)
        store().refresh()
        assertEquals(listOf(renamed), shown)
    }

    @Test fun everyBrokenFileIsPreservedByteForByte() {
        val presets = store()
        val broken = "[{".toByteArray()
        file.writeBytes(broken)
        assertThrows(IOException::class.java) { presets.refresh() }
        presets.add(first)
        assertEquals(listOf(first), shown)
        val backup = folder.root.listFiles()!!.single { it.extension == "bak" }
        val invalid = byteArrayOf(0xff.toByte())
        file.writeBytes(invalid)
        presets.delete(first.id)
        assertArrayEquals(broken, backup.readBytes())
        assertArrayEquals(invalid, folder.root.listFiles()!!.single { it.extension == "bak" && it != backup }.readBytes())
        assertEquals("[]", file.readText())
    }

    @Test fun failedReplacementDoesNotPublishOrLoseThePreviousList() {
        val presets = store()
        presets.add(first)
        folder.newFolder("presets.json.tmp")
        assertThrows(IOException::class.java) { presets.add(second) }
        assertEquals(listOf(first), shown)
        store().refresh()
        assertEquals(listOf(first), shown)
    }

    @Test fun concurrentImportsAndRefreshAgreeWithTheReopenedFile() {
        val presets = store()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val imports = List(12) { Preset(name = "Look $it", operations = emptyList()) }
            imports.map { preset -> pool.submit { presets.add(preset); presets.refresh() } }.forEach { it.get() }
            val published = shown
            store().refresh()
            assertEquals(imports.toSet(), shown.toSet())
            assertEquals(shown, published)
        } finally {
            pool.shutdownNow()
        }
    }
}
