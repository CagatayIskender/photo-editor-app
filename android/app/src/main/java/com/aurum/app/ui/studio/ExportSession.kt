package com.aurum.app.ui.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.aurum.app.imaging.PhotoExporter
import com.aurum.core.EditDocument
import com.aurum.core.ExportDecision
import com.aurum.core.ExportGate
import com.aurum.core.FreeAlternative
import com.aurum.core.freeAlternative
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * One visit to Export. It belongs to the [StudioSession], not to the screen,
 * so turning the phone never loses a save that is running or its result.
 */
class ExportSession(val studio: StudioSession, private val scope: CoroutineScope) {
    sealed interface State {
        data object Ready : State
        data object Working : State
        /** The print, and the rest of the roll that may follow it. */
        class Saved(val print: PhotoExporter.FinishedPrint, val roll: RollSession) : State
        data object Failed : State
        data object PermissionDenied : State
    }

    /** Why the membership page is open. */
    enum class Paywall { look, mark, roll }

    private val container = studio.container
    val exporter = PhotoExporter(studio.appContext, container.renderer, studio.painter, container.brand.watermarkText)

    /** The edit being saved. The Studio is covered meanwhile, so it cannot change. */
    val document: EditDocument = studio.document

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

    /** What to save once the system has answered the storage question (Android 9 and older). */
    var awaitingPermission: EditDocument? = null

    init {
        scope.launch {
            picture = studio.picture(document, marked = false)?.asImageBitmap()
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
        scope.launch {
            state = try {
                val print = exporter.export(edit, studio.sourceUri, allowed)
                studio.didPrint(print, edit)
                State.Saved(print, RollSession(edit, studio.sourceUri, exporter, container, scope))
            } catch (e: CancellationException) {
                throw e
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
