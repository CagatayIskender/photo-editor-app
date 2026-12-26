package com.aurum.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Replaces this file in one step. The new content is written beside it and
 * reaches the disk before it takes the old one's place, so a crash, a full
 * disk or a flat battery leaves either the old file or the new one, never a
 * part of one. Throws when the content could not be written; the old file is
 * then untouched.
 */
@Throws(IOException::class)
fun File.replaceSafely(write: (OutputStream) -> Unit) {
    val next = File("$path.tmp")
    try {
        FileOutputStream(next).use { out ->
            write(out)
            out.flush()
            out.fd.sync()
        }
        Files.move(next.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (e: Throwable) {
        next.delete()
        throw e
    }
}
