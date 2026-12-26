package com.aurum.app.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aurum.app.container
import com.aurum.app.data.PrintSummary
import com.aurum.app.imaging.ImageLoader
import com.aurum.app.l10n.tr
import com.aurum.app.video.MediaKeeper
import com.aurum.app.ui.shell.UnfinishedWork
import com.aurum.app.ui.shell.unfinishedWork
import com.aurum.app.ui.studio.StudioSession
import com.aurum.app.ui.studio.StudioTool
import com.aurum.core.EditDocument
import com.aurum.core.Preset
import com.aurum.core.PresetLinkCodec
import com.aurum.core.PrintRecord
import com.aurum.core.SourceAsset
import com.aurum.core.VideoDraft
import com.aurum.core.VideoProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    data object DepthMotion : Screen
    data object Collage : Screen
    data object Carousel : Screen
}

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

    /** The month whose print is shown, over the tabs. */
    var openMonth by mutableStateOf<YearMonth?>(null)
        private set

    /** The last month whose print was opened, so the Salon stops offering it. */
    var seenMonth by mutableStateOf(container.prefs.seenMonthlySheet)
        private set

    /** A short, already localised notice shown at the bottom of the shell. */
    var notice by mutableStateOf<String?>(null)

    /** Applied to the next photo picked: a look tapped in the Salon, or a preset. */
    private var queuedLookID: String? = null
    private var queuedPreset: Preset? = null
    /** The tool the next photo opens on, instead of the six frames. */
    private var queuedTool: StudioTool? = null

    /** Set by the UI to open the system photo picker. */
    var openPicker: (() -> Unit)? = null

    init {
        viewModelScope.launch {
            container.drafts.refresh()
            container.videoDrafts.refresh()
            container.prints.refresh()
            container.presets.refresh()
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
        queuedTool = null
        openPicker?.invoke()
    }

    fun usePreset(preset: Preset) {
        queuedPreset = preset
        queuedLookID = null
        queuedTool = null
        openPicker?.invoke()
    }

    fun startVideo() { screen = Screen.Video(draft = null) }
    fun openVideo(project: VideoProject) { screen = Screen.Video(VideoDraft(project)) }
    fun openTemplates() { screen = Screen.Templates }
    fun openCamera() { screen = Screen.Camera }
    /** Picks a photo and opens it on its suggestions. */
    fun startFixing() {
        queuedLookID = null
        queuedPreset = null
        queuedTool = StudioTool.fixes
        openPicker?.invoke()
    }
    fun openDepthMotion() { screen = Screen.DepthMotion }
    fun openCollage() { screen = Screen.Collage }
    fun openCarousel() { screen = Screen.Carousel }

    /** Closes any full-screen flow (video, camera, 3D Motion…) and returns to the shell. */
    fun closeFlow() { screen = Screen.Shell }

    fun back() {
        when (val s = screen) {
            is Screen.Studio -> if (s.session.isChoosingLook && !s.session.isLookSheetFirst) s.session.closeLookSheet() else closeStudio(s.session)
            Screen.Onboarding, Screen.Shell -> Unit
            else -> closeFlow()
        }
    }

    /**
     * Opens a photo AURUM made or captured (camera shot, collage) in the Studio. [lookID] is applied first, as on iOS.
     */
    fun openCapturedPhoto(uri: Uri, lookID: String? = null) {
        queuedPreset = null
        queuedTool = null
        queuedLookID = lookID
        onPhotoPicked(uri)
    }

    /** Called with the photo picker's result. */
    fun onPhotoPicked(uri: Uri?) {
        if (uri == null) {
            queuedLookID = null
            queuedPreset = null
            queuedTool = null
            return
        }
        val app = getApplication<Application>()
        // Keep access so drafts can reopen the photo later. Not every picker grants it.
        runCatching { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        viewModelScope.launch {
            val size = withContext(Dispatchers.IO) { ImageLoader.size(app, uri) }
            if (size == null) {
                notice = app.tr("This photo couldn't be opened.")
                return@launch
            }
            var doc = EditDocument(source = SourceAsset(uri.toString(), size))
            queuedPreset?.let { doc = it.apply(doc) }
            val look = queuedLookID
            queuedLookID = null
            queuedPreset = null
            val tool = queuedTool
            queuedTool = null
            openStudio(doc, uri, chooseLook = look == null && tool == null && doc.isPristine, queuedLook = look, tool = tool ?: StudioTool.looks)
        }
    }

    fun openDraft(id: UUID) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val doc = container.drafts.load(id)
            val uri = doc?.let { Uri.parse(it.source.localIdentifier) }
            if (doc == null || uri == null || withContext(Dispatchers.IO) { ImageLoader.size(app, uri) } == null) {
                notice = app.tr("This draft could not be opened.")
                return@launch
            }
            openStudio(doc, uri, chooseLook = false, queuedLook = null)
        }
    }

    /** Takes up something unfinished exactly where it was left. */
    fun open(work: UnfinishedWork) = if (work.isVideo) openVideoDraft(work.id) else openDraft(work.id)

    /** Reopens a video as it was left. Clips whose file is gone from the phone are left out, and the user is told. */
    private fun openVideoDraft(id: UUID) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val draft = container.videoDrafts.load(id)
            val missing = withContext(Dispatchers.IO) { draft?.mediaIdentifiers.orEmpty().filterNotTo(mutableSetOf()) { MediaKeeper.isReadable(app, it) } }
            val readable = draft?.without(missing)
            if (readable == null || readable.project.clips.isEmpty()) {
                notice = app.tr("This draft could not be opened.")
                return@launch
            }
            if (missing.isNotEmpty()) notice = app.tr("Some photos or clips are no longer on this phone. The rest of the video is here.")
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
        record.documentID?.let { if (record.kind == PrintRecord.VIDEO) openVideoDraft(it) else openDraft(it) }
    }

    /**
     * Takes a print out of the Vault; the photo in the library stays. Its
     * edit goes too when nothing else needs it, or it would come back as
     * unfinished work.
     */
    fun removePrint(id: UUID) {
        openPrint = null
        viewModelScope.launch {
            val prints = container.prints.prints.value
            val record = prints.firstOrNull { it.record.id == id }?.record
            val edit = record?.documentID
            val otherPrint = prints.any { it.record.id != id && it.record.documentID == edit }
            val isUnfinished = unfinishedWork(container.drafts.drafts.value, container.videoDrafts.drafts.value, prints).any { it.id == edit }
            if (edit != null && !otherPrint && !isUnfinished) deleteDraft(edit)
            container.prints.delete(id)
            val app = getApplication<Application>()
            notice = if (record?.kind == PrintRecord.VIDEO) app.tr("Removed from the Vault. The video stays in your library.") else app.tr("Removed from the Vault. The photo stays in your library.")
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

    private fun openStudio(doc: EditDocument, uri: Uri, chooseLook: Boolean, queuedLook: String?, tool: StudioTool = StudioTool.looks) {
        val session = StudioSession(getApplication(), container, uri, doc, viewModelScope)
        session.load(chooseLook = chooseLook, queuedLookID = queuedLook, tool = tool)
        container.prefs.hasCompletedOnboarding = true
        screen = Screen.Studio(session)
    }

    fun closeStudio(session: StudioSession) {
        screen = Screen.Shell
        viewModelScope.launch { session.close() }
    }

    /** Deletes a photo or video draft; ids never repeat between the two. */
    fun deleteDraft(id: UUID) = viewModelScope.launch {
        if (container.videoDrafts.contains(id)) container.videoDrafts.delete(id) else container.drafts.delete(id)
    }

    fun deletePreset(id: UUID) = viewModelScope.launch { container.presets.delete(id) }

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
        viewModelScope.launch { container.presets.add(preset) }
        if (screen == Screen.Onboarding) completeOnboarding()
        if (screen !is Screen.Studio) {
            showVault(VaultSection.presets)
            notice = app.tr("“%@” is ready. Pick a photo to use it.", preset.name)
        }
    }
}
