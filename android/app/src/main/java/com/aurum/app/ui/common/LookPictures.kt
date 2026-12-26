package com.aurum.app.ui.common

import android.graphics.Bitmap
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.aurum.core.LookApplication
import com.aurum.core.render.PixelRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * One picture in every look, for the tiles that offer looks: a video's first
 * frame, or what the camera sees. Each is made when its tile first asks, at [intensity].
 */
@Stable
class LookPictures(private val renderer: PixelRenderer, private val intensity: Double) {
    private class Source(val pixels: IntArray, val side: Int)

    private var source by mutableStateOf<Source?>(null)
    private val pictures = mutableStateMapOf<String, ImageBitmap>()
    /** The picture each tile was made from. */
    private val origins = HashMap<String, Source>()
    /** Leaves a core free for the finger on the strip. */
    private val turns = Semaphore(2)

    /** The picture without a look. */
    var original by mutableStateOf<ImageBitmap?>(null)
        private set

    /** Changes with the picture, so tiles know to ask again. */
    val key: Any? get() = source

    /** The picture in a look, once made. */
    operator fun get(lookID: String): ImageBitmap? = pictures[lookID]

    /** Sets the picture, cut to a square from its middle. The old tiles stay up until each is made anew. */
    suspend fun show(picture: Bitmap) {
        val (next, square) = withContext(Dispatchers.Default) {
            val shortest = minOf(picture.width, picture.height)
            val middle = Bitmap.createBitmap(picture, (picture.width - shortest) / 2, (picture.height - shortest) / 2, shortest, shortest)
            val small = Bitmap.createScaledBitmap(middle, SIDE, SIDE, true)
            Source(IntArray(SIDE * SIDE).also { small.getPixels(it, 0, SIDE, 0, 0, SIDE, SIDE) }, SIDE) to small
        }
        source = next
        original = square.asImageBitmap()
    }

    /** Makes the picture in [lookID], unless it is there already. */
    suspend fun make(lookID: String) {
        val from = source ?: return
        if (origins[lookID] === from) return
        val made = turns.withPermit {
            withContext(Dispatchers.Default) {
                val px = renderer.renderLook(LookApplication.of(lookID, intensity), from.pixels, from.side, from.side)
                Bitmap.createBitmap(px, from.side, from.side, Bitmap.Config.ARGB_8888).asImageBitmap()
            }
        }
        if (source !== from) return
        pictures[lookID] = made
        origins[lookID] = from
    }

    private companion object {
        /** Sharp on a 76 dp tile, quick to make. */
        const val SIDE = 220
    }
}
