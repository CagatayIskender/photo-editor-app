import AVFoundation
import SwiftUI
import AurumCore
import AurumDesign
import AurumRender
import AurumServices

/// The tools on the video editor's rail, the most used first. Split and
/// Reverse act at once; the others open a sheet.
public enum VideoTool: String, CaseIterable, Identifiable {
    case trim, split, text, music, look, effects, transition, speed, volume, aspect, bookends, reverse

    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .trim: return String(localized: "Trim")
        case .split: return String(localized: "Split")
        case .speed: return String(localized: "Speed")
        case .reverse: return String(localized: "Reverse")
        case .volume: return String(localized: "Volume")
        case .transition: return String(localized: "Transition")
        case .music: return String(localized: "Music")
        case .text: return String(localized: "Text")
        case .effects: return String(localized: "Effects")
        case .look: return String(localized: "Look")
        case .bookends: return String(localized: "Intro/Outro")
        case .aspect: return String(localized: "Aspect")
        }
    }

    /// Tools that change the project immediately instead of opening a sheet.
    public var isAction: Bool { self == .split || self == .reverse }

    /// Tools that need a clip selected.
    public var needsClip: Bool {
        switch self {
        case .trim, .split, .speed, .reverse, .volume, .transition: return true
        default: return false
        }
    }
}

/// The transitions offered in the editor.
public enum TransitionChoice: String, CaseIterable, Identifiable {
    case cut, dissolve, dipToBlack, slide, zoom

    public var id: String { rawValue }

    public static let defaultDuration: Seconds = 0.5

    public init(_ transition: AurumCore.Transition) {
        switch transition {
        case .cut: self = .cut
        case .dissolve: self = .dissolve
        case .dipToBlack: self = .dipToBlack
        case .slide: self = .slide
        case .zoom: self = .zoom
        }
    }

    public func transition(duration: Seconds = TransitionChoice.defaultDuration) -> AurumCore.Transition {
        switch self {
        case .cut: return .cut
        case .dissolve: return .dissolve(duration: duration)
        case .dipToBlack: return .dipToBlack(duration: duration)
        case .slide: return .slide(duration: duration)
        case .zoom: return .zoom(duration: duration)
        }
    }

    public var title: String {
        switch self {
        case .cut: return String(localized: "Cut")
        case .dissolve: return String(localized: "Dissolve")
        case .dipToBlack: return String(localized: "Dip to black")
        case .slide: return String(localized: "Slide")
        case .zoom: return String(localized: "Zoom")
        }
    }
}

/// All editing state for one video. Every change goes through
/// `Undoable<VideoProject>`, so undo covers clips, music, layers and grade.
///
/// The preview is an `AVPlayer` whose item is rebuilt from the project a
/// moment after the last edit, so a run of quick changes costs one rebuild.
/// Text is not part of that item: `VideoTextStage` draws it over the player,
/// so it can be moved and restyled without waiting.
/// Continuous gestures (sliders, trim handles) call `beginInteraction`, any
/// number of edits, then `endInteraction`, which records one undo step.
@MainActor
public final class VideoEditorViewModel: ObservableObject, Identifiable {
    public let id = UUID()

    @Published public private(set) var history: Undoable<VideoProject>
    @Published public var activeTool: VideoTool?
    @Published public var selectedClipID: UUID?
    @Published public var selectedLayerID: UUID?
    @Published public var selectedEffectID: UUID?
    @Published public private(set) var playhead: Seconds = 0
    @Published public private(set) var isPlaying = false
    @Published public private(set) var isBuilding = false
    @Published public private(set) var previewFailed = false
    @Published public var isExportPresented = false
    /// Something about this video to tell above it, until it is dismissed.
    @Published public var notice: String?

    public let player = AVPlayer()
    let deps: AppDependencies
    let media: VideoMediaSource
    let currentEntitlement: () -> Entitlement
    /// False in tests, so editing never touches AVFoundation playback.
    let buildsPreview: Bool

    /// The video's first frame in every look.
    let lookPictures: LookPictures

    private var isInteracting = false
    /// Words are being typed, which is one open interaction.
    private var isTyping = false
    private var rebuildTask: Task<Void, Never>?
    private var timeObserver: Any?
    private var endObserver: NSObjectProtocol?
    private var isClosed = false
    /// What the player shows: the project it was built from, without its text.
    private var builtKey: VideoProject?

    /// When the edit last changed. Undo brings back an older project, but is itself a change.
    private var changedAt: Date
    /// The edit as last written, and as last pictured.
    private var kept: VideoProject?
    private var pictured: VideoProject?
    private var pendingSave: Task<Void, Never>?
    private var writing: Task<Void, Never>?
    private var picturing: Task<Void, Never>?
    /// Wait after the last edit before writing the draft.
    static let saveDelay: UInt64 = 600_000_000

    /// Longest side of the preview render, in pixels.
    static let previewPixelSize = 1280
    /// Wait after the last edit before rebuilding the preview.
    static let rebuildDelay: UInt64 = 350_000_000
    /// How long a new text is shown.
    static let textLength: Seconds = 3
    /// How small and how large a text can be made.
    static let textScales = 0.1...12.0
    /// The strength a look starts with.
    static let lookIntensity = 0.8

    /// Reopens a draft where the user stood in it.
    public convenience init(draft: VideoDraft, deps: AppDependencies, media: VideoMediaSource? = nil, entitlement: @escaping () -> Entitlement, buildsPreview: Bool = true) {
        self.init(project: draft.project, deps: deps, media: media, entitlement: entitlement, buildsPreview: buildsPreview)
        playhead = min(max(0, draft.playhead), max(0, duration - 0.01))
        if let id = draft.selectedClipID { selectedClipID = id }
        kept = draft.project
        pictured = draft.project
    }

    public init(project: VideoProject, deps: AppDependencies, media: VideoMediaSource? = nil, entitlement: @escaping () -> Entitlement, buildsPreview: Bool = true) {
        self.history = Undoable(project)
        self.changedAt = project.modifiedAt
        self.deps = deps
        self.media = media ?? LibraryMediaSource(photos: deps.photos, content: deps.content)
        self.currentEntitlement = entitlement
        self.buildsPreview = buildsPreview
        self.lookPictures = LookPictures(engine: deps.engine, intensity: Self.lookIntensity)
        self.selectedClipID = project.clips.first?.id
        if buildsPreview {
            observePlayer()
            scheduleRebuild(immediately: true)
        }
    }

    public var project: VideoProject { history.current }
    public var catalog: LookCatalog { deps.catalog }
    public var content: ContentLibrary { deps.content }
    public var entitlement: Entitlement { currentEntitlement() }
    public var duration: Seconds { project.duration }

    // MARK: Editing

    /// Applies a change as one undo step (or as part of the open interaction).
    public func edit(_ change: (inout VideoProject) -> Void) {
        var p = project
        change(&p)
        guard p != project else { return }
        p.modifiedAt = Date(timeIntervalSince1970: Date().timeIntervalSince1970.rounded(.down))
        if isInteracting {
            history.update(p)
        } else {
            history.commit(p)
        }
        projectDidChange()
    }

    /// Starts a continuous change. Words typed just before stay a step of their own.
    public func beginInteraction() {
        if isTyping && !isSelectedTextBlank { endInteraction() }
        isInteracting = true
    }

    /// Ends it as one undo step. A text still without words stays open until it has some, or goes.
    public func endInteraction() {
        guard isInteracting, !(isTyping && isSelectedTextBlank) else { return }
        isInteracting = false
        isTyping = false
        history.commit(project)
        projectDidChange()
    }

    /// Goes back to how the edit was before the open change.
    private func dropInteraction() {
        history.cancelTransaction()
        isInteracting = false
        isTyping = false
        projectDidChange()
    }

    /// Ends what is open before something else changes: typing becomes a step, an empty text goes.
    private func settle() {
        guard let layer = selectedLayer, layer.overlay.isBlank else { return endInteraction() }
        if isInteracting, let before = history.beforeTransaction, !before.layers.contains(where: { $0.id == layer.id }) {
            dropInteraction()
        } else {
            edit { $0.layers.removeAll { $0.id == layer.id } }
            endInteraction()
        }
    }

    func sliderEditing(_ isEditing: Bool) {
        if isEditing { beginInteraction() } else { endInteraction() }
    }

    public var canUndo: Bool { history.canUndo || isTyping }
    public var canRedo: Bool { history.canRedo }

    public func undo() {
        if isTyping && isSelectedTextBlank { return dropInteraction() }
        endInteraction()
        history.undo()
        projectDidChange()
    }

    public func redo() {
        settle()
        history.redo()
        projectDidChange()
    }

    private func projectDidChange() {
        if let id = selectedClipID, !project.clips.contains(where: { $0.id == id }) {
            selectedClipID = project.clips.first?.id
        }
        if let id = selectedLayerID, !project.layers.contains(where: { $0.id == id }) {
            selectedLayerID = nil
        }
        if let id = selectedEffectID, !project.effects.contains(where: { $0.id == id }) {
            selectedEffectID = nil
        }
        playhead = min(playhead, max(0, project.duration - 0.01))
        changedAt = Date(timeIntervalSince1970: Date().timeIntervalSince1970.rounded(.down))
        keepSoon()
        scheduleRebuild()
    }

    // MARK: Draft

    /// Writes the draft now, and pictures it again when asked and needed.
    /// Goes on after the editor has closed.
    public func keep(withPoster: Bool) {
        pendingSave?.cancel()
        // Only looked at: what is stored stays as it is.
        let project = self.project.withoutBlankLayers
        guard kept != project || (withPoster && pictured != project) else { return }
        kept = project
        var draft = VideoDraft(project: project, playhead: playhead, selectedClipID: selectedClipID)
        draft.project.modifiedAt = changedAt
        let store = deps.videoDrafts
        let earlier = writing
        writing = Task {
            // One after the other, so an older state never lands last.
            await earlier?.value
            try? await store.save(draft)
        }
        guard withPoster, buildsPreview, pictured != project else { return }
        pictured = project
        let written = writing, engine = deps.engine, media = self.media
        picturing = Task {
            await written?.value
            guard let image = try? await VideoPoster.render(project, media: media, engine: engine, maxPixelSize: Int(StudioViewModel.draftPixelSize)),
                  let jpeg = StudioViewModel.jpegThumbnail(of: image) else { return }
            try? await store.setPoster(jpeg, for: project.id)
        }
    }

    private func keepSoon() {
        pendingSave?.cancel()
        pendingSave = Task { [weak self] in
            try? await Task.sleep(nanoseconds: Self.saveDelay)
            guard !Task.isCancelled else { return }
            self?.keep(withPoster: false)
        }
    }

    func draftIsWritten() async { await writing?.value }
    func posterIsWritten() async { await picturing?.value }

    // MARK: Clips

    public var selectedClip: Clip? {
        selectedClipID.flatMap { id in project.clips.first { $0.id == id } }
    }

    public var selectedClipIndex: Int? {
        selectedClipID.flatMap { id in project.clips.firstIndex { $0.id == id } }
    }

    public func selectClip(_ id: UUID?) {
        selectedClipID = id
    }

    /// Adds what was picked after the last clip and shows the first of it, as one undo step.
    public func addClips(_ picked: [PickedMedia]) {
        guard !picked.isEmpty else { return }
        settle()
        let added = picked.map(\.clip)
        edit { p in for clip in added { p.append(clip) } }
        selectedClipID = added[0].id
        seek(to: project.clipStartTimes[project.clips.count - added.count])
    }

    /// Sets the selected clip's in and out points, in source seconds.
    public func trimSelected(start: Seconds, end: Seconds) {
        guard let id = selectedClipID else { return }
        edit { $0.updateClip(id: id) { $0.trim(start: start, end: end) } }
    }

    /// Sets how long the selected photo is shown.
    public func setPhotoLength(_ length: Seconds) {
        guard let id = selectedClipID else { return }
        edit { $0.updateClip(id: id) { photo in
            photo.sourceDuration = max(length, Clip.minimumDuration)
            photo.trim(start: 0, end: length)
        } }
    }

    /// Cuts the clip under the playhead in two. Returns false when the
    /// playhead is too close to either end of the clip.
    @discardableResult
    public func splitAtPlayhead() -> Bool {
        var p = project
        guard p.split(at: playhead) else { return false }
        if let (index, _) = p.clip(at: playhead) { selectedClipID = p.clips[index].id }
        edit { $0 = p }
        return true
    }

    public func moveSelectedClip(by offset: Int) {
        guard let index = selectedClipIndex else { return }
        let destination = index + offset
        guard project.clips.indices.contains(destination) else { return }
        edit { $0.moveClip(from: index, to: destination) }
    }

    public func moveClip(from source: Int, to destination: Int) {
        edit { $0.moveClip(from: source, to: destination) }
    }

    /// Deletes the selected clip. The last clip can't be deleted; a video needs one.
    public func deleteSelectedClip() {
        guard let id = selectedClipID, project.clips.count > 1 else { return }
        let index = selectedClipIndex ?? 0
        edit { p in
            p.removeClip(id: id)
            // The new first clip never starts with a transition.
            if !p.clips.isEmpty { p.clips[0].transitionIn = .cut }
        }
        selectedClipID = project.clips[min(index, project.clips.count - 1)].id
    }

    public var canDeleteClip: Bool { selectedClipID != nil && project.clips.count > 1 }

    public func setSpeed(_ speed: Double) {
        guard let id = selectedClipID else { return }
        edit { $0.updateClip(id: id) { $0.setSpeed(speed) } }
    }

    /// Reverses the selected video clip. Photos have nothing to reverse.
    public func toggleReverse() {
        guard let clip = selectedClip, clip.kind == .video else { return }
        edit { $0.updateClip(id: clip.id) { $0.isReversed.toggle() } }
    }

    public func setVolume(_ volume: Double) {
        guard let id = selectedClipID else { return }
        edit { $0.updateClip(id: id) { $0.volume = (0.0...1.0).clamp(volume) } }
    }

    /// Sets the transition into the selected clip. The first clip has none.
    public func setTransition(_ choice: TransitionChoice) {
        guard let index = selectedClipIndex, index > 0 else { return }
        let id = project.clips[index].id
        edit { $0.updateClip(id: id) { $0.transitionIn = choice.transition() } }
    }

    public func setAspect(_ aspect: AspectPreset) {
        edit { $0.aspect = aspect }
    }

    /// Aspects offered for video; free and original don't apply to a timeline.
    public static let aspects: [AspectPreset] = [.story, .portrait, .square, .landscape]

    // MARK: Music

    public func setMusic(_ music: MusicSelection?) {
        edit { $0.music = music }
    }

    public func useLibraryTrack(_ track: AurumCore.MusicTrack) {
        setMusic(MusicSelection(source: .library(trackID: track.id), title: track.title, volume: project.music?.volume ?? 0.8, beats: track.beats))
    }

    public func useImportedSong(fileName: String) {
        let title = (fileName as NSString).deletingPathExtension
        setMusic(MusicSelection(source: .imported(fileName: fileName), title: title, volume: project.music?.volume ?? 0.8))
    }

    public func setMusicVolume(_ volume: Double) {
        edit { p in p.music?.volume = (0.0...1.0).clamp(volume) }
    }

    // MARK: Intro and outro

    public var introPresets: [BookendPreset] { content.bookends.filter { $0.kind == .intro } }
    public var outroPresets: [BookendPreset] { content.bookends.filter { $0.kind == .outro } }

    public func setIntro(_ preset: BookendPreset?) {
        edit { p in p.intro = preset.map { BookendEffect(presetID: $0.id, duration: $0.duration, title: p.intro?.title) } }
    }

    public func setOutro(_ preset: BookendPreset?) {
        edit { p in p.outro = preset.map { BookendEffect(presetID: $0.id, duration: $0.duration, title: p.outro?.title) } }
    }

    public func setBookendTitle(_ title: String, intro: Bool) {
        let value: String? = title.isEmpty ? nil : title
        edit { p in
            if intro { p.intro?.title = value } else { p.outro?.title = value }
        }
    }

    // MARK: Text layers

    public var selectedLayer: TimedLayer? {
        selectedLayerID.flatMap { id in project.layers.first { $0.id == id } }
    }

    var isSelectedTextBlank: Bool { selectedLayer?.overlay.isBlank ?? false }

    /// Adds an empty text at the playhead, shown for three seconds. It stays only if words are typed.
    @discardableResult
    public func addText() -> UUID {
        settle()
        pause()
        let start = min(playhead, max(0, duration - Self.textLength))
        let end = max(min(start + Self.textLength, duration), start + Clip.minimumDuration)
        let layer = TimedLayer(overlay: Overlay(content: .text(TextOverlay(text: ""))), start: start, end: end, animationIn: .rise, animationOut: .fade)
        startTyping()
        edit { $0.layers.append(layer) }
        selectedLayerID = layer.id
        return layer.id
    }

    /// Takes up a text to change it, at a moment it can be seen.
    public func selectText(_ id: UUID) {
        if selectedLayerID != id { settle() }
        guard let layer = project.layers.first(where: { $0.id == id }) else { return }
        pause()
        selectedLayerID = id
        activeTool = .text
        if !layer.isVisible(at: playhead) { seek(to: layer.start) }
    }

    /// Lets go of the selected text. One without words is taken away.
    public func putDownText() {
        settle()
        selectedLayerID = nil
    }

    /// Sets the selected text's words. A run of typing is one undo step.
    public func setWords(_ words: String) {
        guard let layer = selectedLayer, case .text(let text) = layer.overlay.content, text.text != words else { return }
        startTyping()
        updateSelectedText { $0.text = words }
    }

    private func startTyping() {
        guard !isTyping else { return }
        endInteraction()
        beginInteraction()
        isTyping = true
    }

    /// Moves, scales and turns the selected text in the picture; `dx` and `dy` are fractions of it.
    public func placeSelectedText(dx: Double, dy: Double, zoom: Double, rotation: Double) {
        updateSelectedLayer { layer in
            layer.overlay.center = NormalizedPoint(
                x: (0.0...1.0).clamp(layer.overlay.center.x + dx),
                y: (0.0...1.0).clamp(layer.overlay.center.y + dy)
            )
            layer.overlay.scale = Self.textScales.clamp(layer.overlay.scale * zoom)
            layer.overlay.rotationDegrees += rotation
        }
    }

    public func setTextScale(_ value: Double) {
        updateSelectedLayer { $0.overlay.scale = Self.textScales.clamp(value) }
    }

    /// Changes how the selected text looks, apart from its words.
    public func restyleText(_ change: (inout TextOverlay) -> Void) {
        endInteraction()
        updateSelectedText { text in
            let words = text.text
            change(&text)
            text.text = words
        }
    }

    /// How the selected text comes in and leaves.
    public func setTextAnimation(_ animation: LayerAnimation, isIn: Bool) {
        endInteraction()
        updateSelectedLayer { layer in
            if isIn { layer.animationIn = animation } else { layer.animationOut = animation }
        }
    }

    private func updateSelectedLayer(_ change: (inout TimedLayer) -> Void) {
        guard let id = selectedLayerID else { return }
        edit { p in
            guard let i = p.layers.firstIndex(where: { $0.id == id }) else { return }
            change(&p.layers[i])
        }
    }

    private func updateSelectedText(_ change: (inout TextOverlay) -> Void) {
        updateSelectedLayer { layer in
            guard case .text(var text) = layer.overlay.content else { return }
            change(&text)
            layer.overlay.content = .text(text)
        }
    }

    /// Starts or ends the selected layer at the playhead.
    public func setSelectedLayerBound(atPlayhead isStart: Bool) {
        endInteraction()
        let t = playhead
        updateSelectedLayer { layer in
            if isStart {
                layer.start = min(t, layer.end - Clip.minimumDuration)
            } else {
                layer.end = max(t, layer.start + Clip.minimumDuration)
            }
        }
    }

    public func removeSelectedLayer() {
        guard let id = selectedLayerID else { return }
        settle()
        edit { $0.layers.removeAll { $0.id == id } }
        selectedLayerID = nil
    }

    // MARK: Animated effects

    /// Which effects are for members. The subtle ones are free.
    public nonisolated static func tier(for kind: AnimatedEffect.Kind) -> Tier {
        switch kind {
        case .flicker, .lightLeak, .shake: return .free
        case .glitter, .vhsTracking, .zoomPulse: return .member
        }
    }

    public func effect(of kind: AnimatedEffect.Kind) -> AnimatedEffect? {
        project.effects.first { $0.kind == kind }
    }

    /// Adds an effect over the whole video, or removes it if it is already on.
    public func toggleEffect(_ kind: AnimatedEffect.Kind) {
        if let existing = effect(of: kind) {
            removeEffect(id: existing.id)
            return
        }
        let effect = AnimatedEffect(kind: kind, seed: UInt64.random(in: 1...UInt64(UInt32.max)), tier: Self.tier(for: kind))
        edit { $0.effects.append(effect) }
        selectedEffectID = effect.id
        deps.analytics.track(.toolOpened(tool: "video.effect.\(kind.rawValue)"))
    }

    public func removeEffect(id: UUID) {
        edit { $0.effects.removeAll { $0.id == id } }
        if selectedEffectID == id { selectedEffectID = nil }
    }

    public func setEffectIntensity(_ value: Double) {
        guard let id = selectedEffectID else { return }
        edit { p in
            guard let i = p.effects.firstIndex(where: { $0.id == id }) else { return }
            p.effects[i].intensity = (0.0...1.0).clamp(value)
        }
    }

    // MARK: Look

    public var activeLook: LookApplication? {
        for op in project.operations.reversed() {
            if case .look(let l) = op.kind { return catalog.current(l) }
        }
        return nil
    }

    /// Grades the whole video with a look. Tapping the active look removes it.
    public func selectLook(_ lookID: String) {
        if activeLook?.lookID == lookID {
            edit { p in p.operations.removeAll { if case .look = $0.kind { return true } else { return false } } }
            return
        }
        let intensity = activeLook?.intensity ?? Self.lookIntensity
        edit { p in
            p.operations.removeAll { if case .look = $0.kind { return true } else { return false } }
            p.operations.insert(EditOperation(kind: .look(LookApplication(lookID: lookID, intensity: intensity))), at: 0)
        }
        let premium = catalog.look(id: lookID)?.tier == .member
        deps.analytics.track(.lookApplied(lookID: lookID, premium: premium))
    }

    public func setLookIntensity(_ value: Double) {
        edit { p in
            guard let i = p.operations.lastIndex(where: { if case .look = $0.kind { return true } else { return false } }),
                  case .look(var l) = p.operations[i].kind else { return }
            l.intensity = (0.0...1.0).clamp(value)
            p.operations[i].kind = .look(l)
        }
    }

    /// Which picture stands for the video on the look tiles.
    var firstFrameKey: String {
        guard let clip = project.clips.first else { return "" }
        return "\(clip.source.localIdentifier)|\(clip.sourceTime(atLocal: 0))|\(project.aspect.rawValue)"
    }

    /// Gives the look tiles the video's first frame, when it is not the one they have.
    func pictureLooks() async {
        let key = firstFrameKey
        guard lookPictures.key != key, let frame = try? await VideoPoster.firstFrame(of: project, media: media, maxPixelSize: LookPictures.pixelSize),
              !Task.isCancelled else { return }
        await lookPictures.show(frame, key: key)
    }

    // MARK: Tools

    public func toolTapped(_ tool: VideoTool) {
        deps.analytics.track(.toolOpened(tool: "video.\(tool.rawValue)"))
        putDownText()
        switch tool {
        case .split:
            activeTool = nil
            if splitAtPlayhead() { Haptics.apply() } else { Haptics.warning() }
        case .reverse:
            activeTool = nil
            toggleReverse()
            Haptics.apply()
        default:
            activeTool = activeTool == tool ? nil : tool
        }
    }

    public func isToolAvailable(_ tool: VideoTool) -> Bool {
        switch tool {
        case .reverse: return selectedClip?.kind == .video
        case .split: return project.clip(at: playhead) != nil
        default: return !tool.needsClip || selectedClip != nil
        }
    }

    // MARK: Playback

    public func togglePlay() {
        guard buildsPreview else { return }
        if isPlaying {
            pause()
        } else {
            if isSelectedTextBlank { putDownText() } else { endInteraction() }
            if playhead >= duration - 0.05 { seek(to: 0) }
            player.play()
            isPlaying = true
        }
    }

    public func pause() {
        guard isPlaying else { return }
        player.pause()
        isPlaying = false
    }

    /// Moves the playhead, pausing playback while scrubbing.
    public func seek(to t: Seconds) {
        let clamped = min(max(0, t), max(0, duration - 0.01))
        playhead = clamped
        guard buildsPreview else { return }
        pause()
        player.seek(to: VideoCompositionBuilder.time(clamped), toleranceBefore: .zero, toleranceAfter: .zero)
    }

    /// Selects whichever clip is under the playhead.
    public func selectClipAtPlayhead() {
        if let (index, _) = project.clip(at: playhead) {
            selectedClipID = project.clips[index].id
        }
    }

    private func observePlayer() {
        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(value: 1, timescale: 30), queue: .main) { [weak self] time in
            let seconds = time.seconds
            Task { @MainActor in
                guard let self, self.isPlaying, seconds.isFinite else { return }
                self.playhead = seconds
            }
        }
        endObserver = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: nil, queue: .main) { [weak self] note in
            let item = note.object as? AVPlayerItem
            Task { @MainActor in
                guard let self, item === self.player.currentItem else { return }
                self.isPlaying = false
            }
        }
    }

    // MARK: Preview

    func scheduleRebuild(immediately: Bool = false) {
        guard buildsPreview, !isClosed else { return }
        rebuildTask?.cancel()
        // Text is drawn over the player, so a change to it needs no new video.
        var key = project
        key.layers = []
        key.modifiedAt = key.createdAt
        if key == builtKey && !previewFailed {
            isBuilding = false
            return
        }
        rebuildTask = Task { [weak self] in
            if !immediately {
                try? await Task.sleep(nanoseconds: Self.rebuildDelay)
            }
            guard !Task.isCancelled else { return }
            await self?.rebuild(key)
        }
    }

    private func rebuild(_ key: VideoProject) async {
        guard !key.clips.isEmpty else { return }
        isBuilding = true
        do {
            let built = try await VideoCompositionBuilder.build(key, media: media, catalog: catalog, maxPixelSize: Self.previewPixelSize)
            guard !Task.isCancelled, !isClosed else { return }
            let wasPlaying = isPlaying
            player.replaceCurrentItem(with: built.playerItem())
            builtKey = key
            previewFailed = false
            _ = await player.seek(to: VideoCompositionBuilder.time(playhead), toleranceBefore: .zero, toleranceAfter: .zero)
            if wasPlaying { player.play() }
        } catch {
            guard !Task.isCancelled else { return }
            previewFailed = true
        }
        // A newer change has a rebuild of its own.
        if !Task.isCancelled { isBuilding = false }
    }

    /// Stops playback and releases the player. Call when the editor closes.
    public func close() {
        guard !isClosed else { return }
        settle()
        isClosed = true
        keep(withPoster: true)
        rebuildTask?.cancel()
        player.pause()
        isPlaying = false
        if let timeObserver { player.removeTimeObserver(timeObserver) }
        timeObserver = nil
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        endObserver = nil
        player.replaceCurrentItem(with: nil)
    }

    // MARK: Export

    /// Pauses and opens the Export sheet.
    public func presentExport() {
        pause()
        putDownText()
        isExportPresented = true
    }

    public func makeExportModel() -> VideoExportViewModel {
        VideoExportViewModel(project: project.withoutBlankLayers, deps: deps, media: media, entitlement: entitlement)
    }
}
