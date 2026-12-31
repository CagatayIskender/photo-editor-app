package com.aurum.core

import java.util.concurrent.CancellationException

/** Count failures before a template repeats items to fill its slots. */
class MediaSelection<T : Any> private constructor(val items: List<T>, val skipped: Int) {
    val cancelled: Boolean get() = items.isEmpty() && skipped == 0
    val unreadable: Boolean get() = items.isEmpty() && skipped > 0

    companion object {
        /** A provider can throw for a single item even when its neighbours open. */
        fun <S, T : Any> read(selection: List<S>, probe: (S) -> T?): MediaSelection<T> {
            val items = selection.mapNotNull {
                try {
                    probe(it)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            return MediaSelection(items, selection.size - items.size)
        }
    }
}
