package com.aurum.app.ui.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.Bitmap
import com.aurum.app.imaging.FinishedPicture
import com.aurum.app.imaging.PhotoDate
import com.aurum.app.imaging.PhotoExporter
import com.aurum.core.CalendarDay
import com.aurum.core.EditDocument
import com.aurum.core.ExportDecision
import com.aurum.core.ExportGate
import com.aurum.core.FilmFrame
import com.aurum.core.FreeAlternative
import com.aurum.core.PrintFinish
import com.aurum.core.freeAlternative
import com.aurum.core.render.RenderPurpose
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One visit to Export. It belongs to the [StudioSession], not to the screen,
 * so turning the phone never loses a save that is running or its result.
 */
class ExportSession(
    val studio: StudioSession,
    /** The edit being saved. The Studio is covered meanwhile, so it cannot change. */
    val document: EditDocument,
    private val scope: CoroutineScope,
) {
    sealed interface State {
        data object Ready : State
        data object Working : State
        /** The print, and the rest of the roll that may follow it. */
        class Saved(val print: PhotoExporter.FinishedPrint, val roll: RollSession) : State
        data object Failed : State
        data object MissingBackground : State
        data object PermissionDenied : State
    }

    /** Why the membership page is open. */
    enum class Paywall { look, mark, roll }

    private val container = studio.container
    val exporter = PhotoExporter(studio.appContext, container.renderer, studio.painter, container.brand.watermarkText)

    var state by mutableStateOf<State>(State.Ready)
        private set
    var paywall by mutableStateOf<Paywall?>(null)
    var decision by mutableStateOf(decide(document))
        private set

    /** The same edit with the closest free look, when a member look is in it. */
    val alternative: FreeAlternative? =
        if (decision is ExportDecision.RequiresMembership) ExportGate.freeAlternative(document, container.catalog) else null

    /** The photo as a member would save it, and as it would be saved with [alternative]. */
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set
    var alternativePicture by mutableStateOf<ImageBitmap?>(null)
        private set

    /** The photo exactly as Save will write it, before its finish: with the mark when the save is free. */
    var proof by mutableStateOf<Bitmap?>(null)
        private set

    /** What the photo is printed on. It starts where the last save ended. */
    var finish by mutableStateOf(container.prefs.printFinish)
        private set
    var hasDate by mutableStateOf(container.prefs.stampsDate)
        private set
    /** The day the photo was taken. */
    var day by mutableStateOf<CalendarDay?>(null)
        private set
    /** False until the photo has been asked for its date. */
    var knowsDay by mutableStateOf(false)
        private set

    val isMarked: Boolean get() = (decision as? ExportDecision.Allowed)?.watermark == true

    fun choose(finish: PrintFinish) {
        this.finish = finish
        container.prefs.printFinish = finish
    }

    fun stampDate(on: Boolean) {
        hasDate = on
        container.prefs.stampsDate = on
    }

    private fun finishing(edit: EditDocument, finish: PrintFinish = this.finish): PhotoExporter.Finishing {
        val look = edit.lookApplications.lastOrNull()?.let { container.catalog.look(it.lookID)?.name }
        return PhotoExporter.Finishing(finish, hasDate && day != null, FilmFrame(1, look))
    }

    /** [photo], a small picture of [edit], in a finish: the same drawing as the saved file. */
    suspend fun finished(photo: Bitmap, edit: EditDocument, finish: PrintFinish, isMarked: Boolean): FinishedPicture {
        val finishing = finishing(edit, finish)
        val day = day
        return withContext(Dispatchers.Default) { exporter.finish(photo, finishing, day, isMarked) }
    }

    /** What to save once the system has answered the storage question (Android 9 and older). */
    var awaitingPermission: EditDocument? = null

    init {
        scope.launch {
            day = withContext(Dispatchers.IO) { PhotoDate.taken(studio.appContext, studio.sourceUri) }
            knowsDay = true
        }
        scope.launch {
            // What the sheet shows first is drawn first.
            if (isMarked) proof = studio.picture(document, marked = true)
            val clean = studio.picture(document, marked = false)
            picture = clean?.asImageBitmap()
            if (decision is ExportDecision.Allowed && !isMarked) proof = clean
            alternative?.let { alternativePicture = studio.picture(it.document, marked = true)?.asImageBitmap() }
        }
    }

    private fun decide(document: EditDocument) =
        ExportGate.decision(document, container.membership.entitlement.value, container.catalog)

    /** Printing can be stopped but not left behind. */
    val isBusy: Boolean get() = state == State.Working || (state as? State.Saved)?.roll?.isPrinting == true

    fun joined() {
        paywall = null
        decision = decide(document)
        scope.launch { proof = studio.picture(document, marked = isMarked) }
    }

    /**
     * Saves [edit]: the document itself, or a version of it without member
     * items. The edit in the Studio stays as it is either way.
     */
    fun save(edit: EditDocument = document) {
        val allowed = decide(edit) as? ExportDecision.Allowed ?: return
        if (state == State.Working) return
        decision = allowed
        paywall = null
        state = State.Working
        // The roll gives each photo its own date, also when this one has none.
        val finishing = finishing(edit).copy(hasDate = hasDate)
        scope.launch {
            state = try {
                val print = exporter.export(edit, studio.sourceUri, allowed, finishing = finishing)
                studio.didPrint(print, edit)
                State.Saved(print, RollSession(edit, studio.sourceUri, exporter, container, scope, finishing))
            } catch (e: CancellationException) {
                state = State.Ready
                throw e
            } catch (_: RenderPurpose.MissingBackground) {
                State.MissingBackground
            } catch (_: Exception) {
                State.Failed
            }
        }
    }

    fun permissionRefused() {
        state = State.PermissionDenied
    }

    fun tryAgain() {
        decision = decide(document)
        state = State.Ready
    }
}
