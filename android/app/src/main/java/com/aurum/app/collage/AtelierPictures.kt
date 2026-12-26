package com.aurum.app.collage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import com.aurum.app.data.DraftStore
import com.aurum.app.imaging.ImageLoader
import com.aurum.core.AtelierDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Pictures an unfinished collage, carousel or 3D move for the Salon and the Vault. */
class AtelierPictures(private val context: Context) {
    suspend fun picture(draft: AtelierDraft): Bitmap? = withContext(Dispatchers.Default) {
        draft.collage?.let { collage ->
            val (width, height) = CollageRenderer.canvasSize(collage.layout, DraftStore.THUMBNAIL_SIZE)
            return@withContext CollageRenderer.render(context, collage, width, height)
        }
        draft.carousel?.let { cut ->
            // The part of the photo that is cut, in one piece.
            val photo = decode(cut.source.localIdentifier, CarouselSession.PREVIEW_PIXEL_SIZE) ?: return@withContext null
            val panels = CarouselRenderer.panelRects(photo.width, photo.height, cut.count, cut.aspect.ratio ?: 1.0, cut.position)
            val strip = Rect(panels.first()).apply { union(panels.last()) }
            return@withContext CarouselRenderer.cut(photo, strip, DraftStore.THUMBNAIL_SIZE)
        }
        draft.depthMotion?.let { decode(it.source.localIdentifier, DraftStore.THUMBNAIL_SIZE) }
    }

    private fun decode(identifier: String, side: Int) = ImageLoader.decode(context, Uri.parse(identifier), side)
}
