package com.aurum.app.ui.studio

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.aurum.core.LookApplication
import com.aurum.core.LookCatalog
import com.aurum.core.LookPicks
import com.aurum.core.LookRecipe
import com.aurum.core.render.PixelRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One photo on the contact sheet: which six looks it is shown in and their
 * pictures. Knows nothing about the Studio, so any screen can offer the six
 * frames for a photo.
 */
class LookSheetState(
    private val photo: Bitmap,
    val catalog: LookCatalog,
    private val renderer: PixelRenderer,
    /** Collection ids the person likes, favourite first. */
    private val taste: List<String>,
    /** Varies the surprises from photo to photo; the same photo gets the same sheet. */
    private val seed: Int,
    private val scope: CoroutineScope,
) {
    val aspect: Double = photo.width.toDouble() / photo.height

    /** The six looks on the sheet, in order; empty while they are being chosen. */
    var looks by mutableStateOf<List<LookRecipe>>(emptyList())
        private set
    /** The untouched photo at frame size. */
    var original by mutableStateOf<ImageBitmap?>(null)
        private set
    private val frames = mutableStateMapOf<String, ImageBitmap>()
    private val prints = mutableStateMapOf<String, ImageBitmap>()

    /** Looks already offered for this photo. */
    private var shown = emptySet<String>()
    private var dealing: Job? = null
    private var printing: Job? = null

    /** The photo in a look, at frame size, once developed. */
    fun frame(lookID: String): ImageBitmap? = frames[lookID]
    /** The photo in a look at full preview size, once [enlarge]d; the frame until then. */
    fun print(lookID: String): ImageBitmap? = prints[lookID] ?: frames[lookID]
    /** Only the full-size picture. */
    fun finishedPrint(lookID: String): ImageBitmap? = prints[lookID]

    /** Deals the next six looks. Suspends until all six have developed. */
    fun deal(): Job {
        dealing?.cancel()
        printing?.cancel()
        looks = emptyList()
        return scope.launch {
            val small = withContext(Dispatchers.Default) { pixels(photo, FRAME_SIZE) }
            if (original == null) original = small.bitmap().asImageBitmap()
            val chosen = withContext(Dispatchers.Default) {
                val tiny = pixels(photo, SIGNATURE_SIZE)
                LookPicks.pick(
                    PixelRenderer.stats(small.px, small.width, small.height), taste, catalog,
                    LookPicks.signature(tiny.px), seed, shown,
                ) { id -> LookPicks.signature(render(id, tiny).px) }
            }
            // Starting over once every look has been offered.
            shown = if (shown.size + chosen.size > catalog.looks.size) emptySet() else shown + chosen.map { it.lookID }
            looks = chosen.mapNotNull { catalog.look(it.lookID) }
            coroutineScope {
                looks.map { look ->
                    async(Dispatchers.Default) {
                        val picture = render(look.id, small).bitmap().asImageBitmap()
                        withContext(Dispatchers.Main) { frames[look.id] = picture }
                    }
                }.awaitAll()
            }
        }.also { dealing = it }
    }

    /** Renders [lookID] at preview size, for the enlarged frame. */
    fun enlarge(lookID: String) {
        if (prints.containsKey(lookID)) return
        printing?.cancel()
        printing = scope.launch {
            val picture = withContext(Dispatchers.Default) { render(lookID, pixels(photo, Int.MAX_VALUE)).bitmap().asImageBitmap() }
            // Two are enough: the one in hand and the one just left.
            while (prints.size >= 2) prints.remove(prints.keys.first())
            prints[lookID] = picture
        }
    }

    fun stop() {
        dealing?.cancel()
        printing?.cancel()
    }

    private class Pixels(val px: IntArray, val width: Int, val height: Int) {
        fun bitmap(): Bitmap = Bitmap.createBitmap(px, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun pixels(source: Bitmap, longest: Int): Pixels {
        val scale = minOf(1.0, longest.toDouble() / maxOf(source.width, source.height))
        val w = maxOf(1, Math.round(source.width * scale).toInt())
        val h = maxOf(1, Math.round(source.height * scale).toInt())
        val sized = if (scale < 1) Bitmap.createScaledBitmap(source, w, h, true) else source
        val px = IntArray(w * h).also { sized.getPixels(it, 0, w, 0, 0, w, h) }
        if (sized !== source) sized.recycle()
        return Pixels(px, w, h)
    }

    private fun render(lookID: String, source: Pixels): Pixels {
        val intensity = catalog.look(lookID)?.let(LookPicks::startingIntensity) ?: 1.0
        return Pixels(renderer.renderLook(LookApplication.of(lookID, intensity), source.px, source.width, source.height), source.width, source.height)
    }

    private companion object {
        /** Longest side of a frame on the sheet, in pixels: sharp on a phone, quick to develop. */
        const val FRAME_SIZE = 640
        const val SIGNATURE_SIZE = 48
    }
}
