package com.aurum.app.imaging

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.aurum.core.LookApplication
import com.aurum.core.LookCatalog
import com.aurum.core.LookRecipe
import com.aurum.core.render.PixelRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext

/** The bundled photos the Salon and onboarding show looks on. */
enum class SamplePhoto(val file: String) {
    yellowCar("sample-yellow-car"),
    openRoad("sample-open-road"),
    umbrellas("sample-umbrellas"),
    cove("sample-cove"),
    ridge("sample-ridge"),
    courtyard("sample-courtyard");

    companion object {
        /** Cycles through the photos, so neighbours in a row differ. */
        fun at(index: Int): SamplePhoto = entries[index % entries.size]
    }
}

/** Every look made to feel shot on film, in catalogue order. */
val LookCatalog.filmLooks: List<LookRecipe> get() = looks.filter { "film" in it.tags }

/** The look on the welcome page: slide film, whose deep colour reads at a glance. */
val LookCatalog.welcomeLook: LookRecipe?
    get() = filmLooks.firstOrNull { it.id == "film-analog.slide-night" } ?: filmLooks.firstOrNull() ?: looks.firstOrNull()

/** The collection that holds the film looks. */
val LookCatalog.filmCollectionID: String? get() = filmLooks.firstOrNull()?.collection

/** Renders looks over the bundled photos, off the main thread, and keeps the recent ones. */
class SampleGallery(context: Context, private val renderer: PixelRenderer) {
    private val assets = context.applicationContext.assets

    // Half the cores at most: the user's own photo always comes first.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val dispatcher = Dispatchers.Default.limitedParallelism(2)

    private val rendered = object : LruCache<String, ImageBitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    /** A picture that is already rendered, for showing without a flash. */
    fun cached(sample: SamplePhoto, lookID: String?, maxPixelSize: Int): ImageBitmap? = rendered.get(key(sample, lookID, maxPixelSize))

    /** The photo wearing a look, or untouched when [lookID] is null. */
    suspend fun image(sample: SamplePhoto, lookID: String?, maxPixelSize: Int): ImageBitmap? {
        cached(sample, lookID, maxPixelSize)?.let { return it }
        return withContext(dispatcher) {
            val source = decode(sample, maxPixelSize) ?: return@withContext null
            val out = if (lookID == null) source else {
                val w = source.width
                val h = source.height
                val px = IntArray(w * h).also { source.getPixels(it, 0, w, 0, 0, w, h) }
                Bitmap.createBitmap(renderer.renderLook(LookApplication.of(lookID, 1.0), px, w, h), w, h, Bitmap.Config.ARGB_8888)
            }
            out.asImageBitmap().also { rendered.put(key(sample, lookID, maxPixelSize), it) }
        }
    }

    private fun key(sample: SamplePhoto, lookID: String?, maxPixelSize: Int) = "${sample.file}|$lookID|$maxPixelSize"

    private fun decode(sample: SamplePhoto, maxPixelSize: Int): Bitmap? = runCatching {
        val path = "samples/${sample.file}.jpg"
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        assets.open(path).use { BitmapFactory.decodeStream(it, null, bounds) }
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (longest / (inSampleSize * 2) >= maxPixelSize) inSampleSize *= 2
        }
        assets.open(path).use { BitmapFactory.decodeStream(it, null, options) }?.let { EditRendering.fitting(it, maxPixelSize) }
    }.getOrNull()

    private companion object {
        const val CACHE_BYTES = 28 * 1024 * 1024
    }
}
