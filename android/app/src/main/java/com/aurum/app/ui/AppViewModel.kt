package com.aurum.app.ui

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aurum.app.collage.CarouselSession
import com.aurum.app.collage.CollageSession
import com.aurum.app.container
import com.aurum.app.data.PrintSummary
import com.aurum.app.data.Removal
import com.aurum.app.imaging.ImageLoader
import com.aurum.app.l10n.tr
import com.aurum.app.video.MediaKeeper
import com.aurum.app.ui.depthmotion.DepthMotionModel
import com.aurum.app.ui.shell.UnfinishedWork
import com.aurum.app.ui.shell.unfinishedWork
import com.aurum.app.ui.studio.StudioSession
import com.aurum.core.AtelierDraft
import com.aurum.core.EditDocument
import com.aurum.core.PendingCapture
import com.aurum.core.Preset
import com.aurum.core.PresetLinkCodec
import com.aurum.core.PrintRecord
import com.aurum.core.SourceAsset
import com.aurum.core.VideoDraft
import com.aurum.core.VideoProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Clock
import java.time.YearMonth
import java.util.UUID

enum class Tab { salon, vault }

/** What the Vault shows: finished prints, edits still waiting, and saved presets. */
enum class VaultSection { prints, drafts, presets }

sealed interface Screen {
    data object Onboarding : Screen
    data object Shell : Screen
    data class Studio(val session: StudioSession) : Screen
    /** The video editor. [project] is null for a new, empty project (the editor asks for media). */
    data class Video(val draft: VideoDraft?) : Screen
    data object Templates : Screen
    data object Camera : Screen
    data class DepthMotion(val session: DepthMotionModel) : Screen
    data class Collage(val session: CollageSession) : Screen
    data class Carousel(val session: CarouselSession) : Screen
}

/** Something that went wrong or was just done, with one thing the user can do about it. All texts are localised. */
class Offer(val text: String, val action: String, val onAction: () -> Unit)

/**
 * App navigation and the actions screens share, the counterpart of the iOS
 * `AppModel`. Navigation is a small state machine rather than a nav graph,
 * since the app has one stack level (the Studio or a coming-soon page).
 */
class AppViewModel(application: Application) : AndroidViewModel(application) {
    val container = application.container
    private val linkCodec = PresetLinkCodec(container.brand.urlScheme)

    var screen: Screen by mutableStateOf(if (container.prefs.hasCompletedOnboarding) Screen.Shell else Screen.Onboarding)
        private set
    var tab by mutableStateOf(Tab.salon)

    /** Decides which month it is; tests set it to a fixed day. */
    var clock: Clock = Clock.systemDefaultZone()

    /** The Vault's section. Null until the user picks one: the Vault then opens on prints, or on drafts when there are none. */
    var vaultSection by mutableStateOf<VaultSection?>(null)

    /** A finished print shown up close, over the tabs. */
    var openPrint by mutableStateOf<PrintSummary?>(null)

    /** The page about membership and help, over the tabs. */
    var isHelpOpen by mutableStateOf(false)

    /** The month whose print is shown, over the tabs. */
    var openMonth by mutableStateOf<YearMonth?>(null)
        private set

    /** The last month whose print was opened, so the Salon stops offering it. */
    var seenMonth by mutableStateOf(container.prefs.seenMonthlySheet)
        private set

    /** A short, already localised notice shown at the bottom of the shell. */
    var notice by mutableStateOf<String?>(null)

    /** A message about the open video, shown above it until it is closed. */
    var videoNotice by mutableStateOf<String?>(null)

    /** Like [notice], with a button. */
    var offer by mutableStateOf<Offer?>(null)

    /** Deleted things that can still be taken back; empty until the stores are read. */
    var undoable by mutableStateOf<List<Removal>>(emptyList())
        private set

    /** Out of the lists, but still on the phone until [finishRemoving] is through with them. */
    private var pending by mutableStateOf(container.prefs.removals)

    /** The prints, edits and presets no screen shows, because the user deleted them. */
    val hidden: Set<UUID> by derivedStateOf { pending.flatMapTo(mutableSetOf()) { listOfNotNull(it.id, it.edit) } }

    /** Applied to the next photo picked: a look tapped in the Salon, or a preset. */
    private var queuedLookID: String? = null
    private var queuedPreset: Preset? = null

    /** Set by the UI to open the system photo picker. */
    var openPicker: (() -> Unit)? = null

    init {
        viewModelScope.launch {
            container.drafts.refresh()
            container.videoDrafts.refresh()
            container.atelierDrafts.refresh()
            container.prints.refresh()
            container.presets.refresh()
            // Deleted just before the app was closed: the choice to take it back is still theirs.
            undoable = pending.filter(::exists)
            keepPending(undoable)
            container.membership.refresh()
        }
    }

    /** Leaves the first screen for the Salon. Opening a first photo also counts, see [openStudio]. */
    fun completeOnboarding() {
        container.prefs.hasCompletedOnboarding = true
        screen = Screen.Shell
    }

    fun startCreating(lookID: String? = null) {
        queuedLookID = lookID
        queuedPreset = null
        openPicker?.invoke()
    }

    fun usePreset(preset: Preset) {
        queuedPreset = preset
        queuedLookID = null
        openPicker?.invoke()
    }

    fun startVideo() { screen = Screen.Video(draft = null) }
    fun openVideo(project: VideoProject, notice: String? = null) {
        videoNotice = notice
        screen = Screen.Video(VideoDraft(project))
    }
    fun openTemplates() { screen = Screen.Templates }
    fun openCamera() { screen = Screen.Camera }
    fun openDepthMotion() { screen = Screen.DepthMotion(DepthMotionModel(getApplication(), container, viewModelScope)) }
    fun openCollage() { screen = Screen.Collage(CollageSession(getApplication(), container, viewModelScope)) }
    fun openCarousel() { screen = Screen.Carousel(CarouselSession(getApplication(), container, viewModelScope)) }

    /** Closes any full-screen flow (video, camera, 3D Motion…) and returns to the shell. */
    fun closeFlow() {
        closeAtelier()
        screen = Screen.Shell
    }

    /** Keeps the collage, carousel or 3D move on screen, if there is one, before another screen takes its place. */
    private fun closeAtelier() = when (val s = screen) {
        is Screen.Collage -> s.session.close()
        is Screen.Carousel -> s.session.close()
        is Screen.DepthMotion -> s.session.close()
        else -> Unit
    }

    fun back() {
        when (val s = screen) {
            is Screen.Studio -> if (s.session.isChoosingLook && !s.session.isLookSheetFirst) s.session.closeLookSheet() else closeStudio(s.session)
            Screen.Onboarding, Screen.Shell -> Unit
            else -> closeFlow()
        }
    }

    /** A shot that never reached the gallery needs a draft even before the Studio loads. */
    suspend fun openCameraShot(shot: PendingCapture, lookID: String?, inGallery: Boolean) {
        val doc = container.drafts.openCapture(shot, isOnlyCopy = !inGallery)
        if (doc == null) {
            notice = getApplication<Application>().tr("This photo couldn't be opened.")
        } else if (screen == Screen.Camera) {
            openStudio(doc, Uri.fromFile(shot.file), isNew = true, chooseLook = lookID == null, queuedLook = lookID, isOnlyCopy = !inGallery)
        } else if (!inGallery) {
            container.drafts.relist()
        }
    }

    /** Opens a photo already saved to the gallery, such as a collage. */
    fun openCapturedPhoto(uri: Uri, lookID: String? = null) {
        queuedPreset = null
        queuedLookID = lookID
        onPhotoPicked(uri)
    }

    /** Called with the photo picker's result. */
    fun onPhotoPicked(uri: Uri?) {
        if (uri == null) {
            queuedLookID = null
            queuedPreset = null
            return
        }
        val app = getApplication<Application>()
        viewModelScope.launch {
            // Kept readable, so the draft can be opened after the app was closed.
            val kept = withContext(Dispatchers.IO) { MediaKeeper.keep(app, uri, MediaKeeper.PHOTOS) }
            val size = withContext(Dispatchers.IO) { ImageLoader.size(app, kept) }
            if (size == null) {
                notice = app.tr("This photo couldn't be opened.")
                return@launch
            }
            var doc = EditDocument(source = SourceAsset(kept.toString(), size))
            queuedPreset?.let { doc = it.apply(doc) }
            val look = queuedLookID
            queuedLookID = null
            queuedPreset = null
            openStudio(doc, kept, isNew = true, chooseLook = look == null && doc.isPristine, queuedLook = look)
        }
    }

    fun openDraft(id: UUID) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val doc = container.drafts.load(id)
            val uri = doc?.let { Uri.parse(it.source.localIdentifier) }
            if (doc == null || uri == null || withContext(Dispatchers.IO) { ImageLoader.size(app, uri) } == null) {
                offerToRemove(id)
                return@launch
            }
            openStudio(doc, uri, isNew = false, chooseLook = false, queuedLook = null)
        }
    }

    /** For a draft whose photo is gone. It stays until the user says so: the photo may come back, for example from a backup. */
    private fun offerToRemove(id: UUID) {
        val app = getApplication<Application>()
        offer = Offer(app.tr("This draft could not be opened."), app.tr("Delete draft")) { removeDraft(id) }
    }

    /** Takes up something unfinished exactly where it was left. */
    fun open(work: UnfinishedWork) = openEdit(work.id)

    /** Opens whatever was saved under [id]; ids never repeat between the kinds of work. */
    private fun openEdit(id: UUID) = when {
        container.atelierDrafts.contains(id) -> openAtelierDraft(id)
        container.videoDrafts.contains(id) -> openVideoDraft(id)
        else -> openDraft(id)
    }

    /** Reopens a collage, carousel or 3D move as it was left. A collage goes on without the photos that are gone from the phone. */
    private fun openAtelierDraft(id: UUID) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val draft = container.atelierDrafts.load(id)
            val missing = withContext(Dispatchers.IO) { draft?.mediaIdentifiers.orEmpty().filterNotTo(mutableSetOf()) { MediaKeeper.isReadable(app, it) } }
            val readable = draft?.without(missing)
            if (readable == null) {
                offerToRemove(id)
                return@launch
            }
            screen = when (readable.kind) {
                AtelierDraft.Kind.collage -> Screen.Collage(CollageSession(app, container, viewModelScope, readable, hasLostPhotos = missing.isNotEmpty()))
                AtelierDraft.Kind.carousel -> Screen.Carousel(CarouselSession(app, container, viewModelScope, readable))
                AtelierDraft.Kind.depthMotion -> Screen.DepthMotion(DepthMotionModel(app, container, viewModelScope, readable))
            }
        }
    }

    /** Reopens a video as it was left. Clips whose file is gone from the phone are left out, and the user is told. */
    private fun openVideoDraft(id: UUID) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val draft = container.videoDrafts.load(id)
            val missing = withContext(Dispatchers.IO) { draft?.mediaIdentifiers.orEmpty().filterNotTo(mutableSetOf()) { MediaKeeper.isReadable(app, it) } }
            val readable = draft?.without(missing)
            if (readable == null || readable.project.clips.isEmpty()) {
                offerToRemove(id)
                return@launch
            }
            videoNotice = if (missing.isEmpty()) null else app.tr("Some photos or clips are no longer on this phone. The rest of the video is here.")
            container.videoDrafts.note(readable)
            screen = Screen.Video(readable)
        }
    }

    /** Opens the Vault on one of its sections. */
    fun showVault(section: VaultSection) {
        vaultSection = section
        tab = Tab.vault
    }

    /** Goes back to the edit a print was made from. */
    fun editPrint(record: PrintRecord) {
        openPrint = null
        record.documentID?.let(::openEdit)
    }

    /**
     * Takes a print out of the Vault; the photo in the library stays. Its
     * edit goes too when nothing else needs it, or it would come back as
     * unfinished work.
     */
    fun removePrint(id: UUID) {
        openPrint = null
        val prints = container.prints.prints.value.filter { it.record.id !in hidden }
        val edit = prints.firstOrNull { it.record.id == id }?.record?.documentID
        val otherPrint = prints.any { it.record.id != id && it.record.documentID == edit }
        val isUnfinished = unfinishedWork(container.drafts.drafts.value, container.videoDrafts.drafts.value, container.atelierDrafts.drafts.value, prints).any { it.id == edit }
        remove(Removal(Removal.Kind.print, id, edit?.takeIf { !otherPrint && !isUnfinished }))
    }

    fun removeDraft(id: UUID) = remove(Removal(Removal.Kind.draft, id))

    fun removePreset(id: UUID) = remove(Removal(Removal.Kind.preset, id))

    /** Several deleted one after the other come back, or go, together. */
    private fun remove(removal: Removal) {
        if (removal.id in hidden) return
        undoable = undoable + removal
        keepPending(pending + removal)
    }

    /** Brings back everything deleted since the last [finishRemoving]. */
    fun undoRemoving() {
        keepPending(pending - undoable.toSet())
        undoable = emptyList()
    }

    /** The time to take it back is over: deletes for good. */
    fun finishRemoving() {
        val going = undoable
        undoable = emptyList()
        viewModelScope.launch {
            for (removal in going) {
                // A preset link may have cancelled this deletion while an earlier one was on disk.
                if (pending.none { it === removal }) continue
                try {
                    delete(removal)
                } catch (e: IOException) {
                    // It comes back into the lists, which is the truth.
                    Log.w("AURUM", "not deleted", e)
                }
                keepPending(pending.filterNot { it === removal })
            }
        }
    }

    private suspend fun delete(removal: Removal) = when (removal.kind) {
        Removal.Kind.draft -> deleteDraft(removal.id)
        Removal.Kind.preset -> container.presets.delete(removal.id)
        Removal.Kind.print -> {
            removal.edit?.let { deleteDraft(it) }
            container.prints.delete(removal.id)
        }
    }

    private fun keepPending(removals: List<Removal>) {
        pending = removals
        container.prefs.removals = removals
    }

    private fun exists(removal: Removal): Boolean = when (removal.kind) {
        Removal.Kind.draft -> container.atelierDrafts.contains(removal.id) || container.videoDrafts.contains(removal.id) || container.drafts.drafts.value.any { it.id == removal.id }
        Removal.Kind.preset -> container.presets.presets.value.any { it.id == removal.id }
        Removal.Kind.print -> container.prints.prints.value.any { it.record.id == removal.id }
    }

    /** What to say beside "Undo". */
    fun removedText(removals: List<Removal>): String {
        val app = getApplication<Application>()
        val only = removals.singleOrNull() ?: return app.tr("%lld items deleted", removals.size)
        return when (only.kind) {
            Removal.Kind.draft -> app.tr("Draft deleted")
            Removal.Kind.preset -> app.tr("Preset deleted")
            Removal.Kind.print -> {
                val isVideo = container.prints.prints.value.any { it.record.id == only.id && it.record.kind == PrintRecord.VIDEO }
                if (isVideo) app.tr("Removed from the Vault. The video stays in your library.") else app.tr("Removed from the Vault. The photo stays in your library.")
            }
        }
    }

    fun showMonth(month: YearMonth) {
        openMonth = month
        if (seenMonth?.let { month > it } != false) {
            seenMonth = month
            container.prefs.seenMonthlySheet = month
        }
    }

    fun closeMonth() { openMonth = null }

    private fun openStudio(doc: EditDocument, uri: Uri, isNew: Boolean, chooseLook: Boolean, queuedLook: String?, isOnlyCopy: Boolean = false) {
        val session = StudioSession(getApplication(), container, uri, doc, isNew, viewModelScope, isOnlyCopy)
        session.load(chooseLook = chooseLook, queuedLookID = queuedLook)
        container.prefs.hasCompletedOnboarding = true
        closeAtelier()
        screen = Screen.Studio(session)
    }

    fun closeStudio(session: StudioSession) {
        screen = Screen.Shell
        session.close()
    }

    /** Deletes a draft of any kind; ids never repeat between them. */
    private suspend fun deleteDraft(id: UUID) = when {
        container.atelierDrafts.contains(id) -> container.atelierDrafts.delete(id)
        container.videoDrafts.contains(id) -> container.videoDrafts.delete(id)
        else -> container.drafts.delete(id)
    }

    fun presetLink(preset: Preset): String = linkCodec.link(preset)

    /** Handles aurum://preset/… links from either platform. */
    fun handleLink(uri: Uri?) {
        uri ?: return
        val app = getApplication<Application>()
        val preset = runCatching { linkCodec.preset(uri.toString()) }.getOrNull()
        if (preset == null) {
            notice = app.tr("That link isn't a preset AURUM can open.")
            return
        }
        // The same preset deleted a moment ago is wanted again.
        undoable = undoable.filter { it.id != preset.id }
        keepPending(pending.filter { it.id != preset.id })
        if (screen == Screen.Onboarding) completeOnboarding()
        if (screen !is Screen.Studio) showVault(VaultSection.presets)
        viewModelScope.launch {
            if (!container.presets.add(preset)) {
                notice = app.tr("The preset couldn't be saved. Please try again.")
            } else if (screen !is Screen.Studio) {
                notice = app.tr("“%@” is ready. Pick a photo to use it.", preset.name)
            }
        }
    }
}
