package com.aurum.app.ui.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.Bitmap
import com.aurum.app.imaging.FinishedPicture
import com.aurum.app.imaging.PhotoDate
import com.aurum.app.imaging.PhotoExporter
import com.aurum.core.CalendarDay
import com.aurum.core.EditDocument
import com.aurum.core.Entitlement
import com.aurum.core.ExportDecision
import com.aurum.core.FilmFrame
import com.aurum.core.PhotoExportPlan
import com.aurum.core.PrintFinish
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
    var plan by mutableStateOf(PhotoExportPlan(document, container.membership.entitlement.value, container.catalog))
        private set
    val decision get() = plan.decision
    val alternative get() = plan.alternative

    /** The photo as a member would save it, and as it would be saved with [alternative]. */
    private var marked by mutableStateOf<Bitmap?>(null)
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set
    var alternativePicture by mutableStateOf<ImageBitmap?>(null)
        private set

    /** A slow marked render can never replace a clean proof after approval. */
    val proof: Bitmap? get() = when {
        plan.document != document -> alternativePicture?.asAndroidBitmap()?.takeIf { isMarked }
        isMarked -> marked
        else -> picture?.asAndroidBitmap()
    }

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

    val isMarked: Boolean get() = plan.marked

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
    }

    /** The sheet owns preview work. A save already handed to the exporter keeps its output. */
    suspend fun prepare(entitlement: Entitlement) {
        if (state != State.Ready) return
        plan = plan.forSave(document, entitlement, container.catalog)
        if (isMarked && marked == null) marked = studio.picture(document, marked = true)
        if (picture == null) picture = studio.picture(document, marked = false)?.asImageBitmap()
        alternative?.let {
            if (alternativePicture == null) alternativePicture = studio.picture(it.document, marked = true)?.asImageBitmap()
        }
    }

    /** Printing can be stopped but not left behind. */
    val isBusy: Boolean get() = state == State.Working || (state as? State.Saved)?.roll?.isPrinting == true

    fun joined() {
        paywall = null
        if (state == State.Ready) plan = plan.forSave(document, container.membership.entitlement.value, container.catalog)
    }

    /**
     * Saves [edit]: the document itself, or a version of it without member
     * items. The edit in the Studio stays as it is either way.
     */
    fun save(edit: EditDocument = document) {
        if (state != State.Ready) return
        paywall = null
        plan = plan.forSave(edit, container.membership.entitlement.value, container.catalog)
        val allowed = plan.decision as? ExportDecision.Allowed
        if (allowed == null) {
            tryAgain()
            return
        }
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
        plan = plan.forSave(document, container.membership.entitlement.value, container.catalog)
        state = State.Ready
    }
}
