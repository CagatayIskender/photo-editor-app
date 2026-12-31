package com.aurum.core.render

import com.aurum.core.CollageProject
import com.aurum.core.PhotoTouch
import java.util.concurrent.CancellationException

/** A preview may omit an unreadable photo. A print must account for every one. */
enum class RenderPurpose {
    preview, export;

    class MissingBackground : Exception()
    class MissingCellPhoto(val index: Int) : Exception()

    /** A lost permission is a failed read. A print running out of memory can retry smaller. */
    inline fun <T : Any> decode(read: () -> T?): T? = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: OutOfMemoryError) {
        if (this == export) throw e
        null
    } catch (_: Exception) {
        null
    }

    fun checkBackground(touch: PhotoTouch, available: Boolean, hasPerson: Boolean) {
        if (this != export || !touch.requiresBackgroundPhoto) return
        if (!available) throw MissingBackground()
        check(hasPerson) { "cannot separate the person from the background" }
    }

    fun <T : Any> cellPhoto(project: CollageProject, index: Int, load: (Int) -> T?): T? {
        if (project.cells.getOrNull(index) == null) return null
        val photo = load(index)
        if (photo == null && this == export) throw MissingCellPhoto(index)
        return photo
    }
}
