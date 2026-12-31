package com.aurum.app.ui.video

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.aurum.app.AppContainer
import com.aurum.app.ui.common.LookPictures
import com.aurum.app.video.PickedMedia
import com.aurum.app.video.VideoContent
import com.aurum.app.video.VideoRenderer
import com.aurum.core.AnimatedEffect
import com.aurum.core.AspectPreset
import com.aurum.core.BookendEffect
import com.aurum.core.BookendPreset
import com.aurum.core.Clip
import com.aurum.core.EditOperation
import com.aurum.core.LookApplication
import com.aurum.core.MusicSelection
import com.aurum.core.MusicSource
import com.aurum.core.MusicTrack
import com.aurum.core.NormalizedPoint
import com.aurum.core.OperationKind
import com.aurum.core.Overlay
import com.aurum.core.OverlayContent
import com.aurum.core.LayerAnimation
import com.aurum.core.Seconds
import com.aurum.core.TextOverlay
import com.aurum.core.TimedLayer
import com.aurum.core.Transition
import com.aurum.core.Undoable
import com.aurum.core.VideoDraft
import com.aurum.core.VideoExportRules
import com.aurum.core.VideoPreview
import com.aurum.core.VideoProject
import com.aurum.core.wholeSeconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** The tools on the video editor's rail, most used first. Split and Reverse act at once; the others open a sheet. */
enum class VideoTool(val titleKey: String) {
    trim("Trim"), split("Split"), text("Text"), music("Music"), look("Look"), effects("Effects"), transition("Transition"),
    speed("Speed"), volume("Volume"), aspect("Aspect"), bookends("Intro/Outro"), reverse("Reverse");

    val isAction: Boolean get() = this == split || this == reverse
    val needsClip: Boolean get() = this in setOf(trim, split, speed, reverse, volume, transition)
}

/** The transitions offered in the editor. */
enum class TransitionChoice(val titleKey: String) {
    cut("Cut"), dissolve("Dissolve"), dipToBlack("Dip to black"), slide("Slide"), zoom("Zoom");

    fun transition(duration: Seconds = DEFAULT_DURATION): Transition = when (this) {
        cut -> Transition.Cut
        dissolve -> Transition.Dissolve(duration)
        dipToBlack -> Transition.DipToBlack(duration)
        slide -> Transition.Slide(duration)
        zoom -> Transition.Zoom(duration)
    }

    companion object {
        const val DEFAULT_DURATION: Seconds = 0.5
        fun of(t: Transition) = when (t) {
            Transition.Cut -> cut
            is Transition.Dissolve -> dissolve
            is Transition.DipToBlack -> dipToBlack
            is Transition.Slide -> slide
            is Transition.Zoom -> zoom
        }
    }
}

/**
 * All editing state for one video (iOS `VideoEditorViewModel`). Every change
 * goes through an [Undoable], so undo covers clips, music, layers and grade.
 *
 * The preview is rendered with the export pipeline at a small size a moment
 * after the last edit (so a run of quick changes costs one render) and
 * played by ExoPlayer. The picture stays still while it updates.
 * Text and sticker layers are drawn live over the player by the
 * screen, so typing shows at once. Continuous gestures call
 * [beginInteraction], any number of edits, then [endInteraction].
 */
@UnstableApi
class VideoEditorModel(context: Context, val container: AppContainer, draft: VideoDraft) {
    private val app = context.applicationContext
    val content = VideoContent.get(app)
    val catalog = container.catalog
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val renderer = VideoRenderer(app, catalog, content)
    private val drafts = container.videoDrafts
    // The screen is made again when the phone turns; the edit goes on from its last state.
    private val initial = drafts.current(draft).project
    private val history = Undoable(initial)

    var project by mutableStateOf(initial)
        private set

    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    var activeTool by mutableStateOf<VideoTool?>(null)
    var selectedClipID by mutableStateOf(drafts.current(draft).selectedClipID ?: initial.clips.firstOrNull()?.id)
    var selectedLayerID by mutableStateOf<UUID?>(null)
    var selectedEffectID by mutableStateOf<UUID?>(null)
    var playhead by mutableStateOf(drafts.current(draft).playhead.coerceIn(0.0, max(0.0, initial.duration - 0.01)))
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var preview by mutableStateOf(VideoPreview())
        private set
    var isExportPresented by mutableStateOf(false)

    val player: ExoPlayer = ExoPlayer.Builder(app).build()

    private var isInteracting = false
    /** True while words are being typed; they are one undo step together. */
    private var isTyping = false
    private var rebuildJob: Job? = null
    private var tickJob: Job? = null
    private var previewFile: File? = null
    private var isClosed = false

    val duration: Seconds get() = project.duration

    /** The video's first frame in every look. */
    val lookPictures = LookPictures(container.renderer, LOOK_INTENSITY)

    /** When the edit last changed. Undo brings back an older project, but is itself a change. */
    private var changedAt: Instant = initial.modifiedAt
    private var saveJob: Job? = null
    /** The edit as it was last pictured. */
    private var pictured: VideoProject? = initial.takeIf { drafts.contains(it.id) }

    init {
        player.repeatMode = Player.REPEAT_MODE_OFF
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (isClosed) return
                pause()
                preview = preview.lostPicture()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && preview.canPlay && isPlaying) {
                    pause()
                    playhead = max(0.0, project.duration - 0.01)
                }
            }
        })
        scheduleRebuild(immediately = true)
        // What was just picked is already worth keeping.
        if (!drafts.contains(initial.id)) keep(withPoster = true)
    }

    // ---------------------------------------------------------------- draft

    private fun draftNow() = VideoDraft(project.withoutBlankLayers().copy(modifiedAt = changedAt), playhead, selectedClipID)

    /** Writes the draft now; the store finishes even when the editor closes meanwhile. */
    fun keep(withPoster: Boolean) {
        saveJob?.cancel()
        // Only looked at: what is stored stays as it is.
        if (project == initial && changedAt == initial.modifiedAt && drafts.contains(initial.id)) return
        val picture = withPoster && pictured != project
        if (picture) pictured = project
        drafts.save(draftNow(), picture)
    }

    private fun keepSoon() {
        drafts.note(draftNow())
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(SAVE_DELAY_MS)
            keep(withPoster = false)
        }
    }

    // ---------------------------------------------------------------- editing

    /** Applies a change as one undo step (or as part of the open interaction). */
    private fun edit(change: (VideoProject) -> VideoProject) {
        val p = change(project)
        if (p == project) return
        val stamped = p.copy(modifiedAt = Instant.now().wholeSeconds)
        if (isInteracting) history.update(stamped) else history.commit(stamped)
        projectDidChange()
    }

    /** Starts a continuous change. Words typed just before stay a step of their own. */
    fun beginInteraction() {
        if (isTyping && selectedLayer?.overlay?.isBlank != true) endInteraction()
        if (isInteracting) return
        isInteracting = true
        history.beginTransaction()
    }

    fun endInteraction() {
        // What is done to a text before it has words belongs to adding it.
        if (!isInteracting || (isTyping && selectedLayer?.overlay?.isBlank == true)) return
        isInteracting = false
        isTyping = false
        history.commit(history.current)
        projectDidChange()
    }

    fun undo() {
        if (isTyping && selectedLayer?.overlay?.isBlank == true) return dropInteraction()
        endInteraction()
        history.undo() ?: return
        projectDidChange()
    }

    fun redo() {
        settle()
        history.redo() ?: return
        projectDidChange()
    }

    private fun projectDidChange() {
        project = history.current
        canUndo = history.canUndo || isTyping
        canRedo = history.canRedo
        if (selectedClipID != null && project.clips.none { it.id == selectedClipID }) selectedClipID = project.clips.firstOrNull()?.id
        if (selectedLayerID != null && project.layers.none { it.id == selectedLayerID }) selectedLayerID = null
        if (selectedEffectID != null && project.effects.none { it.id == selectedEffectID }) selectedEffectID = null
        playhead = min(playhead, max(0.0, project.duration - 0.01))
        changedAt = Instant.now().wholeSeconds
        keepSoon()
        scheduleRebuild()
    }

    // ---------------------------------------------------------------- clips

    val selectedClip: Clip? get() = selectedClipID?.let { id -> project.clips.firstOrNull { it.id == id } }
    val selectedClipIndex: Int? get() = selectedClipID?.let { id -> project.clips.indexOfFirst { it.id == id }.takeIf { it >= 0 } }

    /** Adds [picked] after the last clip and shows the first of them, as one undo step. */
    fun addClips(picked: List<PickedMedia>) {
        if (picked.isEmpty()) return
        settle()
        val added = picked.map { it.clip }
        edit { it.copy(clips = it.clips + added) }
        selectedClipID = added.first().id
        seek(project.clipStartTimes[project.clips.size - added.size])
    }

    /** Sets the selected clip's in and out points, in source seconds. */
    fun trimSelected(start: Seconds, end: Seconds) {
        val id = selectedClipID ?: return
        edit { it.updateClip(id) { c -> c.trimmed(start, end) } }
    }

    /** Sets a photo's length on the timeline. */
    fun setPhotoLength(value: Seconds) {
        val id = selectedClipID ?: return
        edit { it.updateClip(id) { c -> c.copy(sourceDuration = max(value, Clip.MINIMUM_DURATION)).trimmed(0.0, value) } }
    }

    /** Cuts the clip under the playhead in two. Returns false when the playhead is too close to either end. */
    fun splitAtPlayhead(): Boolean {
        val p = project.split(playhead) ?: return false
        p.clipAt(playhead)?.let { (index, _) -> selectedClipID = p.clips[index].id }
        edit { p }
        return true
    }

    fun moveSelectedClip(offset: Int) {
        val index = selectedClipIndex ?: return
        val destination = index + offset
        if (destination !in project.clips.indices) return
        edit { it.moveClip(index, destination) }
    }

    /** Deletes the selected clip. The last clip can't be deleted; a video needs one. */
    fun deleteSelectedClip() {
        val id = selectedClipID ?: return
        if (project.clips.size <= 1) return
        val index = selectedClipIndex ?: 0
        edit { p ->
            val removed = p.removeClip(id)
            // The new first clip never starts with a transition.
            if (removed.clips.isEmpty()) removed
            else removed.copy(clips = listOf(removed.clips[0].copy(transitionIn = Transition.Cut)) + removed.clips.drop(1))
        }
        selectedClipID = project.clips[min(index, project.clips.size - 1)].id
    }

    val canDeleteClip: Boolean get() = selectedClipID != null && project.clips.size > 1

    fun setSpeed(speed: Double) {
        val id = selectedClipID ?: return
        edit { it.updateClip(id) { c -> c.withSpeed(speed) } }
    }

    /** Reverses the selected video clip. Photos have nothing to reverse. */
    fun toggleReverse() {
        val clip = selectedClip ?: return
        if (clip.kind != Clip.Kind.video) return
        edit { it.updateClip(clip.id) { c -> c.copy(isReversed = !c.isReversed) } }
    }

    fun setVolume(volume: Double) {
        val id = selectedClipID ?: return
        edit { it.updateClip(id) { c -> c.copy(volume = volume.coerceIn(0.0, 1.0)) } }
    }

    /** Sets the transition into the selected clip. The first clip has none. */
    fun setTransition(choice: TransitionChoice) {
        val index = selectedClipIndex ?: return
        if (index <= 0) return
        val id = project.clips[index].id
        edit { it.updateClip(id) { c -> c.copy(transitionIn = choice.transition()) } }
    }

    fun setAspect(aspect: AspectPreset) = edit { it.copy(aspect = aspect) }

    // ---------------------------------------------------------------- music

    fun setMusic(music: MusicSelection?) = edit { it.copy(music = music) }

    fun useLibraryTrack(track: MusicTrack) =
        setMusic(MusicSelection(MusicSource.Library(track.id), track.title, volume = project.music?.volume ?: 0.8, beats = track.beats))

    fun useImportedSong(fileName: String, beats: com.aurum.core.BeatGrid?) =
        setMusic(MusicSelection(MusicSource.Imported(fileName), fileName.substringBeforeLast('.', fileName), volume = project.music?.volume ?: 0.8, beats = beats))

    fun setMusicVolume(volume: Double) = edit { p -> p.music?.let { p.copy(music = it.copy(volume = volume.coerceIn(0.0, 1.0))) } ?: p }

    // ---------------------------------------------------------------- intro and outro

    val introPresets: List<BookendPreset> get() = content.bookends.filter { it.kind == BookendPreset.Kind.intro }
    val outroPresets: List<BookendPreset> get() = content.bookends.filter { it.kind == BookendPreset.Kind.outro }

    fun setIntro(preset: BookendPreset?) = edit { p -> p.copy(intro = preset?.let { BookendEffect(it.id, it.duration, p.intro?.title) }) }
    fun setOutro(preset: BookendPreset?) = edit { p -> p.copy(outro = preset?.let { BookendEffect(it.id, it.duration, p.outro?.title) }) }

    fun setBookendTitle(title: String, intro: Boolean) {
        val value = title.ifEmpty { null }
        edit { p -> if (intro) p.copy(intro = p.intro?.copy(title = value)) else p.copy(outro = p.outro?.copy(title = value)) }
    }

    // ---------------------------------------------------------------- text layers

    val selectedLayer: TimedLayer? get() = selectedLayerID?.let { id -> project.layers.firstOrNull { it.id == id } }

    /** Adds an empty text at the playhead, shown for three seconds. It stays only if words are typed. */
    fun addText() {
        settle()
        pause()
        val start = min(playhead, max(0.0, duration - TEXT_LENGTH))
        val end = max(min(start + TEXT_LENGTH, duration), start + Clip.MINIMUM_DURATION)
        val layer = TimedLayer.of(Overlay(content = OverlayContent.Text(TextOverlay(text = ""))), start, end, LayerAnimation.rise, LayerAnimation.fade)
        startTyping()
        edit { it.copy(layers = it.layers + layer) }
        selectedLayerID = layer.id
    }

    /** Takes up a text to change it, at a moment it can be seen. */
    fun selectText(id: UUID) {
        if (selectedLayerID != id) settle()
        val layer = project.layers.firstOrNull { it.id == id } ?: return
        pause()
        selectedLayerID = id
        activeTool = VideoTool.text
        if (!layer.isVisible(playhead)) seek(layer.start)
    }

    /** Lets go of the selected text. One without words is taken away. */
    fun putDownText() {
        settle()
        selectedLayerID = null
    }

    /** Sets the selected text's words. A run of typing is one undo step. */
    fun type(words: String) {
        startTyping()
        updateSelectedText { it.copy(text = words) }
    }

    private fun startTyping() {
        if (isTyping) return
        beginInteraction()
        isTyping = true
    }

    /** Goes back to how the edit was before the open change. */
    private fun dropInteraction() {
        history.cancelTransaction()
        isInteracting = false
        isTyping = false
        projectDidChange()
    }

    /** Ends what is open before something else changes: typing becomes a step, an empty text goes. */
    private fun settle() {
        val layer = selectedLayer
        if (layer == null || !layer.overlay.isBlank) return endInteraction()
        if (isInteracting && history.beforeTransaction?.layers.orEmpty().none { it.id == layer.id }) {
            // Added and never written: as if it had not been.
            dropInteraction()
        } else {
            edit { p -> p.copy(layers = p.layers.filter { it.id != layer.id }) }
            endInteraction()
        }
    }

    /** Moves, scales and turns the selected text in the picture: [dx] and [dy] are fractions of it. */
    fun placeSelectedText(dx: Double, dy: Double, zoom: Double, rotation: Double) = updateSelectedLayer { layer ->
        val o = layer.overlay
        layer.copy(
            overlay = o.copy(
                center = NormalizedPoint((o.center.x + dx).coerceIn(0.0, 1.0), (o.center.y + dy).coerceIn(0.0, 1.0)),
                scale = (o.scale * zoom).coerceIn(TEXT_SCALES.start, TEXT_SCALES.endInclusive),
                rotationDegrees = o.rotationDegrees + rotation,
            ),
        )
    }

    fun setTextScale(value: Double) = updateSelectedLayer { it.copy(overlay = it.overlay.copy(scale = value)) }

    /** Changes how the selected text looks, apart from its words. */
    fun restyleText(change: TextOverlay) {
        endInteraction()
        updateSelectedText { change.copy(text = it.text) }
    }

    private fun updateSelectedLayer(change: (TimedLayer) -> TimedLayer) {
        val id = selectedLayerID ?: return
        edit { p -> p.copy(layers = p.layers.map { if (it.id == id) change(it) else it }) }
    }

    private fun updateSelectedText(change: (TextOverlay) -> TextOverlay) = updateSelectedLayer { layer ->
        val c = layer.overlay.content as? OverlayContent.Text ?: return@updateSelectedLayer layer
        layer.copy(overlay = layer.overlay.copy(content = OverlayContent.Text(change(c.text))))
    }

    /** How the selected text comes in and leaves. */
    fun setTextAnimation(animation: LayerAnimation, isIn: Boolean) {
        endInteraction()
        updateSelectedLayer { if (isIn) it.copy(animationIn = animation) else it.copy(animationOut = animation) }
    }

    /** Starts or ends the selected layer at the playhead. */
    fun setSelectedLayerBound(isStart: Boolean) {
        endInteraction()
        val t = playhead
        updateSelectedLayer { layer ->
            if (isStart) layer.copy(start = min(t, layer.end - Clip.MINIMUM_DURATION))
            else layer.copy(end = max(t, layer.start + Clip.MINIMUM_DURATION))
        }
    }

    fun removeSelectedLayer() {
        val id = selectedLayerID ?: return
        settle()
        edit { p -> p.copy(layers = p.layers.filter { it.id != id }) }
        selectedLayerID = null
    }

    // ---------------------------------------------------------------- animated effects

    fun effectOf(kind: AnimatedEffect.Kind): AnimatedEffect? = project.effects.firstOrNull { it.kind == kind }

    /** Adds an effect over the whole video, or removes it if it is already on. */
    fun toggleEffect(kind: AnimatedEffect.Kind) {
        effectOf(kind)?.let { removeEffect(it.id); return }
        val effect = AnimatedEffect.of(kind, seed = Random.nextLong(1, 0xFFFFFFFFL).toULong(), tier = VideoExportRules.tier(kind))
        edit { it.copy(effects = it.effects + effect) }
        selectedEffectID = effect.id
    }

    fun removeEffect(id: UUID) {
        edit { p -> p.copy(effects = p.effects.filter { it.id != id }) }
        if (selectedEffectID == id) selectedEffectID = null
    }

    fun setEffectIntensity(value: Double) {
        val id = selectedEffectID ?: return
        edit { p -> p.copy(effects = p.effects.map { if (it.id == id) it.copy(intensity = value.coerceIn(0.0, 1.0)) else it }) }
    }

    // ---------------------------------------------------------------- look

    val activeLook: LookApplication?
        get() = project.operations.lastOrNull { it.kind is OperationKind.Look }?.let { catalog.current((it.kind as OperationKind.Look).look) }

    /** Grades the whole video with a look. Tapping the active look removes it. */
    fun selectLook(lookID: String) {
        val current = activeLook
        if (current?.lookID == lookID) {
            edit { p -> p.copy(operations = p.operations.filterNot { it.kind is OperationKind.Look }) }
            return
        }
        val intensity = current?.intensity ?: LOOK_INTENSITY
        edit { p ->
            p.copy(operations = listOf(EditOperation(kind = OperationKind.Look(LookApplication.of(lookID, intensity)))) + p.operations.filterNot { it.kind is OperationKind.Look })
        }
    }

    fun setLookIntensity(value: Double) = edit { p ->
        val i = p.operations.indexOfLast { it.kind is OperationKind.Look }
        if (i < 0) p else {
            val op = p.operations[i]
            val look = (op.kind as OperationKind.Look).look
            p.copy(operations = p.operations.toMutableList().also { it[i] = op.copy(kind = OperationKind.Look(look.copy(intensity = value.coerceIn(0.0, 1.0)))) })
        }
    }

    // ---------------------------------------------------------------- tools

    /** Returns false when an action tool couldn't act (split too close to an end). */
    fun toolTapped(tool: VideoTool): Boolean {
        putDownText()
        when (tool) {
            VideoTool.split -> {
                activeTool = null
                return splitAtPlayhead()
            }
            VideoTool.reverse -> {
                activeTool = null
                toggleReverse()
            }
            else -> {
                activeTool = if (activeTool == tool) null else tool
            }
        }
        return true
    }

    fun isToolAvailable(tool: VideoTool): Boolean = when (tool) {
        VideoTool.reverse -> selectedClip?.kind == Clip.Kind.video
        VideoTool.split -> project.clipAt(playhead) != null
        else -> !tool.needsClip || selectedClip != null
    }

    // ---------------------------------------------------------------- playback

    fun togglePlay() {
        if (isClosed || !preview.canPlay) return
        if (isPlaying) {
            pause()
        } else {
            if (selectedLayer?.overlay?.isBlank == true) putDownText() else endInteraction()
            if (!preview.canPlay) return
            if (playhead >= duration - 0.05) seek(0.0)
            player.play()
            isPlaying = true
            startTicking()
        }
    }

    fun pause() {
        if (!isPlaying) return
        player.pause()
        isPlaying = false
        tickJob?.cancel()
    }

    private fun startTicking() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive && isPlaying) {
                playhead = (player.currentPosition / 1000.0).coerceIn(0.0, max(0.0, duration - 0.01))
                delay(33)
            }
        }
    }

    /** Moves the playhead, pausing playback while scrubbing. */
    fun seek(t: Seconds) {
        val clamped = t.coerceIn(0.0, max(0.0, duration - 0.01))
        playhead = clamped
        pause()
        if (preview.canPlay) player.seekTo((clamped * 1000).toLong())
    }

    /** Selects whichever clip is under the playhead. */
    fun selectClipAtPlayhead() {
        project.clipAt(playhead)?.let { (index, _) -> selectedClipID = project.clips[index].id }
    }

    // ---------------------------------------------------------------- preview

    fun retryPreview() {
        if (preview.failed) scheduleRebuild(immediately = true)
    }

    private fun scheduleRebuild(immediately: Boolean = false) {
        if (isClosed) return
        val next = preview.request(project, retry = immediately)
        if (next === preview) return
        rebuildJob?.cancel()
        pause()
        preview = next
        if (next.canPlay) player.seekTo((playhead * 1000).toLong())
        if (!next.isBuilding) return
        val key = next.key ?: return
        rebuildJob = scope.launch {
            if (!immediately) delay(REBUILD_DELAY_MS)
            rebuild(key)
        }
    }

    private suspend fun rebuild(key: VideoProject) {
        var discard: File? = null
        var replacing = false
        try {
            val settings = VideoRenderer.Settings(maxPixelSize = PREVIEW_PIXEL_SIZE, drawLayers = false, brandName = container.brand.appName)
            val file = withContext(Dispatchers.IO) {
                // A cancelled render can still be cleaning up when the next one starts.
                val output = File(previewDirectory(app), "${UUID.randomUUID()}.mp4")
                discard = output
                renderer.render(key, settings, output)
            }
            currentCoroutineContext().ensureActive()
            replacing = true
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)), (playhead * 1000).toLong())
            discard = previewFile
            previewFile = file
            preview = preview.succeeded()
            player.prepare()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            preview = preview.failedBuild(keepBuilt = !replacing)
        } finally {
            discard?.let { withContext(NonCancellable + Dispatchers.IO) { it.delete() } }
        }
    }

    /** Stops playback and releases the player. Call when the editor closes. */
    fun close() {
        if (isClosed) return
        settle()
        isClosed = true
        keep(withPoster = true)
        scope.cancel()
        player.release()
        isPlaying = false
        previewFile?.let { CoroutineScope(Dispatchers.IO).launch { it.delete() } }
    }

    // ---------------------------------------------------------------- export

    fun presentExport() {
        pause()
        putDownText()
        isExportPresented = true
    }

    companion object {
        private var directory: File? = null

        /** Clear previews left by a killed process once, before any editor renders. */
        @Synchronized
        private fun previewDirectory(context: Context): File {
            directory?.let { return it }
            val dir = File(context.cacheDir, "VideoPreview")
            dir.listFiles()?.filter { it.extension == "mp4" }?.forEach { it.delete() }
            directory = dir
            return dir
        }

        /** Longest side of the preview render, in pixels (iOS renders its preview at 1280). */
        const val PREVIEW_PIXEL_SIZE = 960
        /** Wait after the last edit before rebuilding the preview. */
        const val REBUILD_DELAY_MS = 350L
        /** Wait after the last edit before writing the draft. */
        const val SAVE_DELAY_MS = 600L
        /** How long a new text is shown, seconds. */
        const val TEXT_LENGTH: Seconds = 3.0
        /** How small and how large a text can be made, the photo's own limits. */
        val TEXT_SCALES = 0.1..12.0
        /** The strength a look starts with. */
        const val LOOK_INTENSITY = 0.8
        /** Aspects offered for video; free and original don't apply to a timeline. */
        val aspects = listOf(AspectPreset.story, AspectPreset.portrait, AspectPreset.square, AspectPreset.landscape)
    }
}
