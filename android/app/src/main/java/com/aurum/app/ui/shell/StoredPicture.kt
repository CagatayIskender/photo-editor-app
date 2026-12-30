package com.aurum.app.ui.shell

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.aurum.app.ui.common.DevelopingImage
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.core.NormalizedRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Pictures AURUM keeps in its own storage (drafts and prints), decoded near the size they are shown at. */
object StoredPictures {
    private val cache = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    // The time is part of the key, so a picture saved again replaces the old one.
    private fun key(file: File, pixels: Int, window: NormalizedRect?) = "${file.path}|${file.lastModified()}|$pixels|${window != null}"

    fun cached(file: File, pixels: Int, window: NormalizedRect? = null): ImageBitmap? = cache.get(key(file, pixels, window))

    /** Reads the picture, or only the part inside [window]; call off the main thread. */
    fun read(file: File, pixels: Int, window: NormalizedRect? = null): Bitmap? = runCatching {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        val shortest = minOf(options.outWidth, options.outHeight)
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (shortest / (options.inSampleSize * 2) >= pixels) options.inSampleSize *= 2
        val whole = BitmapFactory.decodeFile(file.path, options)
        if (window == null || whole == null) return@runCatching whole
        // A pixel inside, so nothing of the paper is left at the edge.
        val left = (window.x * whole.width).toInt() + 1
        val top = (window.y * whole.height).toInt() + 1
        val right = ((window.x + window.width) * whole.width).toInt() - 1
        val bottom = ((window.y + window.height) * whole.height).toInt() - 1
        Bitmap.createBitmap(whole, left, top, right - left, bottom - top)
    }.getOrNull()

    suspend fun load(file: File, pixels: Int, window: NormalizedRect? = null): ImageBitmap? = cached(file, pixels, window) ?: withContext(Dispatchers.IO) {
        read(file, pixels, window)?.asImageBitmap()?.also { cache.put(key(file, pixels, window), it) }
    }
}

/** The user's own picture, cropped to fill. [pixels] is how wide it is shown; [window] leaves out the paper or film around a print's photo. */
@Composable
fun StoredPicture(file: File?, pixels: Int, description: String?, modifier: Modifier = Modifier, version: Any? = null, window: NormalizedRect? = null) {
    val p = LocalPalette.current
    val image by produceState(file?.let { StoredPictures.cached(it, pixels, window) }, file, version, pixels) {
        value = file?.let { StoredPictures.load(it, pixels, window) }
    }
    Box(modifier.clipToBounds().background(p.surfaceRaised).then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)) {
        image?.let { DevelopingImage(it, Modifier.matchParentSize()) }
    }
}
