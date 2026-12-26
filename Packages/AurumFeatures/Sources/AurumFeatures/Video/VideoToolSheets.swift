import SwiftUI
import UniformTypeIdentifiers
import AurumCore
import AurumDesign

/// The sheet for the active video tool.
struct VideoToolSheet: View {
    let tool: VideoTool
    @ObservedObject var model: VideoEditorViewModel
    /// Whether one of the sheet's text fields has the keyboard.
    let isWriting: FocusState<Bool>.Binding

    var body: some View {
        Group {
            switch tool {
            case .trim: TrimSheet(model: model)
            case .speed: SpeedSheet(model: model)
            case .volume: VolumeSheet(model: model)
            case .transition: TransitionSheet(model: model)
            case .music: MusicSheet(model: model)
            case .text: VideoTextSheet(model: model, isWriting: isWriting)
            case .effects: EffectsSheet(model: model)
            case .look: VideoLookSheet(model: model)
            case .bookends: BookendsSheet(model: model, isWriting: isWriting)
            case .aspect: VideoAspectSheet(model: model)
            case .split, .reverse: EmptyView()
            }
        }
        .padding(.bottom, Spacing.s)
    }
}

/// A caption shown when a tool needs a clip and none is selected.
private struct SelectClipHint: View {
    var body: some View {
        Text("Tap a clip on the timeline first.")
            .aurumText(.caption, color: AurumColor.textTertiary)
            .padding(.horizontal, Spacing.m)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// A film dial whose turn is one undo step.
private struct EditDial<Trailing: View>: View {
    @ObservedObject var model: VideoEditorViewModel
    let label: String
    let range: ClosedRange<Double>
    var step = 0.01
    var fineStep: Double?
    var format: (Double) -> String = { "\(Int(($0 * 100).rounded()))" }
    /// Reads the model each time, because a held button keeps asking.
    let get: () -> Double
    let set: (Double) -> Void
    @ViewBuilder var trailing: () -> Trailing

    var body: some View {
        FilmDial(label, value: Binding(get: { range.clamp(get()) }, set: set), in: range, step: step, fineStep: fineStep, format: format, onEditingChanged: model.sliderEditing, trailing: trailing)
            .padding(.horizontal, Spacing.xs)
    }
}

extension EditDial where Trailing == EmptyView {
    init(model: VideoEditorViewModel, label: String, range: ClosedRange<Double>, step: Double = 0.01, fineStep: Double? = nil, format: @escaping (Double) -> String = { "\(Int(($0 * 100).rounded()))" }, get: @escaping () -> Double, set: @escaping (Double) -> Void) {
        self.init(model: model, label: label, range: range, step: step, fineStep: fineStep, format: format, get: get, set: set, trailing: { EmptyView() })
    }
}

/// Actions side by side, or under each other when the text is large.
private struct Actions<Content: View>: View {
    @ViewBuilder let content: () -> Content

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: Spacing.l, content: content).fixedSize(horizontal: true, vertical: false)
            VStack(alignment: .leading, spacing: 0, content: content)
        }
        .padding(.horizontal, Spacing.m)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// A chip's crown for member items, in the corner of what is drawn of it.
private struct ChipCrown: ViewModifier {
    let isMember: Bool

    func body(content: Content) -> some View {
        content.overlay(alignment: .topTrailing) {
            if isMember { CrownBadge(size: 14).offset(x: 4, y: 1).allowsHitTesting(false) }
        }
    }
}

// MARK: - Trim

/// Precise in and out points, plus moving and deleting the clip.
struct TrimSheet: View {
    @ObservedObject var model: VideoEditorViewModel
    @State private var end = End.start

    private enum End { case start, end }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            if let clip = model.selectedClip, let index = model.selectedClipIndex {
                HStack {
                    Text(clip.kind == .video ? String(localized: "Clip \(index + 1)") : String(localized: "Photo \(index + 1)"))
                        .aurumText(.headline)
                    Spacer()
                    Text(verbatim: Self.seconds(clip.duration))
                        .aurumText(.caption, color: AurumColor.textSecondary)
                        .monospacedDigit()
                }
                .padding(.horizontal, Spacing.m)

                if clip.kind == .video {
                    ControlNames(
                        items: [
                            ControlNames.Item(id: End.start, name: String(localized: "Start"), isChanged: clip.trimStart > 0),
                            ControlNames.Item(id: End.end, name: String(localized: "End"), isChanged: clip.trimEnd < clip.sourceDuration)
                        ],
                        selection: $end
                    )
                    // Another clip or another end is another wheel.
                    trimDial(clip).id("\(clip.id)\(end)")
                } else {
                    EditDial(
                        model: model, label: String(localized: "Length"), range: 0.5...10, step: 0.1, format: Self.seconds,
                        get: { (model.selectedClip ?? clip).trimEnd - (model.selectedClip ?? clip).trimStart }, set: { model.setPhotoLength($0) }
                    )
                    .id(clip.id)
                }

                Actions {
                    Button("Move earlier") { model.moveSelectedClip(by: -1) }
                        .buttonStyle(TextActionButtonStyle())
                        .disabled(index == 0)
                    Button("Move later") { model.moveSelectedClip(by: 1) }
                        .buttonStyle(TextActionButtonStyle())
                        .disabled(index >= model.project.clips.count - 1)
                    Button("Delete") { model.deleteSelectedClip(); Haptics.warning() }
                        .buttonStyle(TextActionButtonStyle())
                        .disabled(!model.canDeleteClip)
                }
            } else {
                SelectClipHint()
            }
        }
    }

    private func trimDial(_ clip: Clip) -> some View {
        let whole = max(clip.sourceDuration, Clip.minimumDuration)
        let isStart = end == .start
        return EditDial(
            model: model,
            label: isStart ? String(localized: "Start") : String(localized: "End"),
            range: isStart ? 0...max(0, clip.trimEnd - Clip.minimumDuration) : min(clip.trimStart + Clip.minimumDuration, whole)...whole,
            // A long clip takes bigger steps on the wheel; the buttons stay fine.
            step: whole > 20 ? 0.5 : 0.1, fineStep: 0.1, format: Self.seconds,
            get: { isStart ? (model.selectedClip ?? clip).trimStart : (model.selectedClip ?? clip).trimEnd },
            set: { value in
                guard let now = model.selectedClip else { return }
                model.trimSelected(start: isStart ? value : now.trimStart, end: isStart ? now.trimEnd : value)
            }
        )
    }

    static func seconds(_ value: Seconds) -> String {
        String(localized: "\(value.formatted(.number.precision(.fractionLength(1)))) s")
    }
}

// MARK: - Speed

struct SpeedSheet: View {
    @ObservedObject var model: VideoEditorViewModel
    static let speeds: [Double] = [0.25, 0.5, 1, 1.5, 2, 4]

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            if let clip = model.selectedClip {
                Text("Speed").aurumText(.headline).padding(.horizontal, Spacing.m)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: Spacing.xs) {
                        ForEach(Self.speeds, id: \.self) { speed in
                            Chip("\(speed.formatted(.number.precision(.fractionLength(0...2))))×", isSelected: abs(clip.speed - speed) < 0.001) {
                                model.setSpeed(speed)
                                Haptics.detent()
                            }
                        }
                    }
                    .padding(.horizontal, Spacing.m)
                }
                Text("Slower clips last longer on the timeline.")
                    .aurumText(.caption, color: AurumColor.textTertiary)
                    .padding(.horizontal, Spacing.m)
            } else {
                SelectClipHint()
            }
        }
    }
}

// MARK: - Volume

struct VolumeSheet: View {
    @ObservedObject var model: VideoEditorViewModel
    @State private var sound = Sound.clip

    private enum Sound { case clip, music }

    var body: some View {
        let clip = model.selectedClip
        let music = model.project.music
        let hasSound = clip?.kind == .video
        VStack(alignment: .leading, spacing: Spacing.s) {
            if clip == nil {
                SelectClipHint()
            } else if !hasSound {
                hint("Photos have no sound.")
            }
            if hasSound && music != nil {
                ControlNames(
                    items: [
                        ControlNames.Item(id: Sound.clip, name: String(localized: "Clip sound"), isChanged: false),
                        ControlNames.Item(id: Sound.music, name: String(localized: "Music"), isChanged: false)
                    ],
                    selection: $sound
                )
            }
            if let clip, hasSound, music == nil || sound == .clip {
                EditDial(model: model, label: String(localized: "Clip sound"), range: 0...1, get: { model.selectedClip?.volume ?? 0 }, set: { model.setVolume($0) })
                    .id(clip.id)
                if clip.isReversed { hint("Reversed clips play without sound.") }
            } else if music != nil {
                EditDial(model: model, label: String(localized: "Music"), range: 0...1, get: { model.project.music?.volume ?? 0 }, set: { model.setMusicVolume($0) })
            }
        }
    }

    private func hint(_ text: LocalizedStringKey) -> some View {
        Text(text)
            .aurumText(.caption, color: AurumColor.textTertiary)
            .padding(.horizontal, Spacing.m)
    }
}

// MARK: - Transition

struct TransitionSheet: View {
    @ObservedObject var model: VideoEditorViewModel

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            if let clip = model.selectedClip, let index = model.selectedClipIndex {
                if index == 0 {
                    Text("The first clip opens the video, so it has no transition. Select a later clip.")
                        .aurumText(.caption, color: AurumColor.textTertiary)
                        .padding(.horizontal, Spacing.m)
                } else {
                    Text("Into clip \(index + 1)").aurumText(.headline).padding(.horizontal, Spacing.m)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: Spacing.xs) {
                            ForEach(TransitionChoice.allCases) { choice in
                                Chip(choice.title, isSelected: TransitionChoice(clip.transitionIn) == choice) {
                                    model.setTransition(choice)
                                    Haptics.detent()
                                }
                            }
                        }
                        .padding(.horizontal, Spacing.m)
                    }
                }
            } else {
                SelectClipHint()
            }
        }
    }
}

// MARK: - Music

/// Library tracks, songs the user imported, and the music volume.
struct MusicSheet: View {
    @ObservedObject var model: VideoEditorViewModel
    @State private var imported: [URL] = []
    @State private var isImporting = false
    @State private var importFailed = false

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            VStack(alignment: .leading, spacing: 0) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(model.project.music?.title ?? String(localized: "No music")).aurumText(.headline).lineLimit(1)
                    if let track = model.content.music.first(where: { isSelected(.library(trackID: $0.id)) }) {
                        Text(verbatim: "\(Localized.dynamic(track.mood)) · \(track.artist)")
                            .aurumText(.caption, color: AurumColor.textSecondary)
                            .lineLimit(1)
                    }
                }
                .padding(.horizontal, Spacing.m)
                Actions {
                    if model.project.music != nil {
                        Button("Remove") { model.setMusic(nil) }.buttonStyle(TextActionButtonStyle())
                    }
                    Button("Import a song") { isImporting = true }.buttonStyle(TextActionButtonStyle())
                }
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: Spacing.xs) {
                    ForEach(model.content.music) { track in
                        Chip(track.title, isSelected: isSelected(.library(trackID: track.id))) {
                            model.useLibraryTrack(track)
                            Haptics.detent()
                        }
                        .modifier(ChipCrown(isMember: track.tier == .member))
                    }
                    ForEach(imported, id: \.self) { url in
                        Chip(url.deletingPathExtension().lastPathComponent, isSelected: isSelected(.imported(fileName: url.lastPathComponent)), leadingIcon: .music) {
                            model.useImportedSong(fileName: url.lastPathComponent)
                            Haptics.detent()
                        }
                    }
                }
                .padding(.horizontal, Spacing.m)
                .padding(.vertical, 4)
            }

            if model.content.music.isEmpty && imported.isEmpty {
                Text("Import a song from Files to play under your video.")
                    .aurumText(.caption, color: AurumColor.textTertiary)
                    .padding(.horizontal, Spacing.m)
            }
            if importFailed {
                Text("That song couldn't be imported.")
                    .aurumText(.caption, color: AurumColor.textSecondary)
                    .padding(.horizontal, Spacing.m)
            }
            if model.project.music != nil {
                EditDial(model: model, label: String(localized: "Music volume"), range: 0...1, get: { model.project.music?.volume ?? 0 }, set: { model.setMusicVolume($0) })
            }
        }
        .onAppear { imported = LibraryMediaSource.importedSongs() }
        .fileImporter(isPresented: $isImporting, allowedContentTypes: [.audio], allowsMultipleSelection: false) { result in
            switch result {
            case .success(let urls):
                guard let url = urls.first else { return }
                do {
                    let name = try LibraryMediaSource.importSong(from: url)
                    imported = LibraryMediaSource.importedSongs()
                    importFailed = false
                    model.useImportedSong(fileName: name)
                } catch {
                    importFailed = true
                }
            case .failure:
                importFailed = true
            }
        }
    }

    private func isSelected(_ source: MusicSelection.Source) -> Bool {
        model.project.music?.source == source
    }
}

// MARK: - Text

/// Adds timed text and sets its words, its look and its time.
struct VideoTextSheet: View {
    @ObservedObject var model: VideoEditorViewModel
    let isWriting: FocusState<Bool>.Binding

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            if let layer = model.selectedLayer, case .text(let text) = layer.overlay.content {
                VideoTextEditor(model: model, layer: layer, text: text, isWriting: isWriting)
                    .id(layer.id)
            } else {
                Button { model.addText() } label: {
                    Label { Text("Add text") } icon: { IconView(.text, size: 18) }
                }
                .buttonStyle(GoldButtonStyle(compact: true))
                .padding(.horizontal, Spacing.m)
                .accessibilityIdentifier("video.addText")
                Text("Text shows for three seconds from the playhead. Tap it on the video to change it, drag it to move it, pinch to resize it.")
                    .aurumText(.caption, color: AurumColor.textTertiary)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, Spacing.m)
            }
        }
    }
}

/// The selected text: its words, then one row of choices at a time.
private struct VideoTextEditor: View {
    @ObservedObject var model: VideoEditorViewModel
    let layer: TimedLayer
    let text: TextOverlay
    let isWriting: FocusState<Bool>.Binding
    @State private var setting = Setting.font

    private enum Setting: CaseIterable {
        case font, colour, style, size, entrance, exit, timing

        var title: String {
            switch self {
            case .font: return String(localized: "Font")
            case .colour: return String(localized: "Colour")
            case .style: return String(localized: "Style")
            case .size: return String(localized: "Size")
            case .entrance: return String(localized: "In")
            case .exit: return String(localized: "Out")
            case .timing: return String(localized: "Timing")
            }
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            HStack(spacing: Spacing.xxs) {
                TextField("Your words", text: Binding(get: { text.text }, set: { model.setWords($0) }), axis: .vertical)
                    .lineLimit(1...3)
                    .focused(isWriting)
                    .font(AurumTextStyle.body.font)
                    .foregroundColor(AurumColor.textPrimary)
                    .padding(.horizontal, Spacing.s)
                    .padding(.vertical, Spacing.xs)
                    .frame(minHeight: Size.touch)
                    .background(RoundedRectangle(cornerRadius: Radius.chip).fill(AurumColor.surfaceRaised))
                    .accessibilityIdentifier("video.words")
                Button {
                    model.removeSelectedLayer()
                    Haptics.warning()
                } label: {
                    Image(systemName: "trash")
                        .font(.system(size: 17, weight: .light))
                        .foregroundColor(AurumColor.textPrimary)
                        .reachable()
                }
                .buttonStyle(.pressable)
                .accessibilityLabel("Delete text")
                Button("Done") {
                    isWriting.wrappedValue = false
                    model.putDownText()
                }
                .buttonStyle(TextActionButtonStyle())
                .fixedSize()
            }
            .padding(.horizontal, Spacing.m)

            ControlNames(items: Setting.allCases.map { ControlNames.Item(id: $0, name: $0.title, isChanged: isChanged($0)) }, selection: $setting)
            choices
        }
        // A text without words asks for them; one tapped to be moved or restyled leaves the keyboard down.
        .task { if layer.overlay.isBlank { isWriting.wrappedValue = true } }
    }

    private func isChanged(_ setting: Setting) -> Bool {
        let fresh = TextOverlay(text: "")
        switch setting {
        case .font: return text.fontID != fresh.fontID
        case .colour: return text.colorHex.caseInsensitiveCompare(fresh.colorHex) != .orderedSame
        case .style: return text.style != fresh.style
        case .size: return abs(layer.overlay.scale - 1) > 0.001
        case .entrance, .exit, .timing: return false
        }
    }

    @ViewBuilder
    private var choices: some View {
        switch setting {
        case .font:
            FontChoices(text: text) { id in model.restyleText { $0.fontID = id }; Haptics.detent() }
        case .colour:
            ColourChoices(text: text) { hex in model.restyleText { $0.colorHex = hex }; Haptics.detent() }
        case .style:
            StyleChoices(text: text) { style in model.restyleText { $0.style = style }; Haptics.detent() }
        case .size:
            EditDial(
                model: model, label: String(localized: "Size"), range: VideoEditorViewModel.textScales, step: 0.05,
                get: { model.selectedLayer?.overlay.scale ?? 1 }, set: { model.setTextScale($0) }
            )
        case .entrance:
            AnimationChoices(selected: layer.animationIn) { model.setTextAnimation($0, isIn: true) }
        case .exit:
            AnimationChoices(selected: layer.animationOut) { model.setTextAnimation($0, isIn: false) }
        case .timing:
            Actions {
                Button("Start here") { model.setSelectedLayerBound(atPlayhead: true) }
                    .buttonStyle(TextActionButtonStyle())
                Button("End here") { model.setSelectedLayerBound(atPlayhead: false) }
                    .buttonStyle(TextActionButtonStyle())
                Text(verbatim: "\(VideoEditorView.timecode(layer.start)) – \(VideoEditorView.timecode(layer.end))")
                    .aurumText(.caption, color: AurumColor.textSecondary)
                    .monospacedDigit()
            }
        }
    }
}

private struct AnimationChoices: View {
    let selected: LayerAnimation
    let choose: (LayerAnimation) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: Spacing.xs) {
                ForEach(LayerAnimation.allCases, id: \.self) { animation in
                    Chip(Localized.dynamic(animation.displayName), isSelected: animation == selected) {
                        choose(animation)
                        Haptics.detent()
                    }
                }
            }
            .padding(.horizontal, Spacing.m)
        }
    }
}

// MARK: - Effects

/// Animated effects over the whole video. Member effects carry a crown and
/// can be tried freely; membership is asked for only at export.
struct EffectsSheet: View {
    @ObservedObject var model: VideoEditorViewModel

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: Spacing.xs) {
                    ForEach(AnimatedEffect.Kind.allCases, id: \.self) { kind in
                        let effect = model.effect(of: kind)
                        Chip(Localized.dynamic(kind.displayName), isSelected: effect != nil, leadingIcon: .effects) {
                            if let effect, model.selectedEffectID != effect.id {
                                model.selectedEffectID = effect.id
                            } else {
                                model.toggleEffect(kind)
                            }
                            Haptics.apply()
                        }
                        .modifier(ChipCrown(isMember: VideoEditorViewModel.tier(for: kind) == .member))
                        .accessibilityHint(effect == nil ? String(localized: "Adds the effect") : String(localized: "Selects the effect; tap again to remove it"))
                    }
                }
                .padding(.horizontal, Spacing.m)
                .padding(.vertical, 4)
            }
            if let id = model.selectedEffectID, let effect = model.project.effects.first(where: { $0.id == id }) {
                EditDial(
                    model: model, label: Localized.dynamic(effect.kind.displayName), range: 0...1,
                    get: { model.project.effects.first { $0.id == id }?.intensity ?? 0 }, set: { model.setEffectIntensity($0) }
                ) {
                    Button("Remove") { model.removeEffect(id: id) }
                        .buttonStyle(TextActionButtonStyle())
                }
                .id(id)
            } else {
                Text("Tap an effect to add it to the whole video.")
                    .aurumText(.caption, color: AurumColor.textTertiary)
                    .padding(.horizontal, Spacing.m)
            }
        }
    }
}

// MARK: - Look

/// One look graded over every clip, from the same catalogue as photos.
struct VideoLookSheet: View {
    @ObservedObject var model: VideoEditorViewModel
    @State private var collectionID: String = ""
    @ScaledMetric(relativeTo: .caption2) private var nameHeight: CGFloat = 18

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: Spacing.xs) {
                    ForEach(model.catalog.collections) { collection in
                        Chip(Localized.dynamic(collection.name), isSelected: currentCollection == collection.id) {
                            collectionID = collection.id
                        }
                    }
                }
                .padding(.horizontal, Spacing.m)
            }
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: Spacing.s) {
                    OriginalTile(pictures: model.lookPictures, isSelected: model.activeLook == nil) {
                        if let look = model.activeLook { model.selectLook(look.lookID); Haptics.apply() }
                    }
                    ForEach(model.catalog.looks(in: currentCollection)) { look in
                        LookPictureTile(look: look, pictures: model.lookPictures, isSelected: model.activeLook?.lookID == look.id) {
                            model.selectLook(look.id)
                            Haptics.apply()
                        }
                    }
                }
                .padding(.horizontal, Spacing.m)
                .padding(.vertical, 4)
            }
            .frame(height: 94 + nameHeight)
            if let look = model.activeLook {
                EditDial(model: model, label: String(localized: "Intensity"), range: 0...1, get: { model.activeLook?.intensity ?? 0 }, set: { model.setLookIntensity($0) })
                    .id(look.lookID)
            }
        }
        .task(id: model.firstFrameKey) { await model.pictureLooks() }
    }

    private var currentCollection: String {
        if !collectionID.isEmpty { return collectionID }
        if let id = model.activeLook?.lookID, let look = model.catalog.look(id: id) { return look.collection }
        return model.catalog.collections.first?.id ?? ""
    }
}

// MARK: - Intro and outro

struct BookendsSheet: View {
    @ObservedObject var model: VideoEditorViewModel
    let isWriting: FocusState<Bool>.Binding

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            row(String(localized: "Intro"), presets: model.introPresets, current: model.project.intro, isIntro: true)
            row(String(localized: "Outro"), presets: model.outroPresets, current: model.project.outro, isIntro: false)
        }
    }

    @ViewBuilder
    private func row(_ title: String, presets: [BookendPreset], current: BookendEffect?, isIntro: Bool) -> some View {
        Text(title).aurumText(.label, color: AurumColor.textTertiary).padding(.horizontal, Spacing.m)
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: Spacing.xs) {
                Chip(String(localized: "None"), isSelected: current == nil) {
                    if isIntro { model.setIntro(nil) } else { model.setOutro(nil) }
                }
                ForEach(presets) { preset in
                    Chip(Localized.dynamic(preset.name), isSelected: current?.presetID == preset.id) {
                        if isIntro { model.setIntro(preset) } else { model.setOutro(preset) }
                        Haptics.apply()
                    }
                    .modifier(ChipCrown(isMember: preset.tier == .member))
                }
            }
            .padding(.horizontal, Spacing.m)
            .padding(.vertical, 4)
        }
        if current != nil {
            TextField(isIntro ? String(localized: "Opening title (optional)") : String(localized: "Closing title (optional)"), text: Binding(
                get: { current?.title ?? "" },
                set: { model.setBookendTitle($0, intro: isIntro) }
            ))
            .focused(isWriting)
            .font(AurumTextStyle.body.font)
            .foregroundColor(AurumColor.textPrimary)
            .padding(.horizontal, Spacing.s)
            .frame(minHeight: Size.touch)
            .background(RoundedRectangle(cornerRadius: Radius.chip).fill(AurumColor.surfaceRaised))
            .padding(.horizontal, Spacing.m)
        }
    }
}

// MARK: - Aspect

struct VideoAspectSheet: View {
    @ObservedObject var model: VideoEditorViewModel

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: Spacing.xs) {
                ForEach(VideoEditorViewModel.aspects, id: \.self) { aspect in
                    Chip(Localized.dynamic(aspect.label), isSelected: model.project.aspect == aspect) {
                        model.setAspect(aspect)
                        Haptics.detent()
                    }
                }
            }
            .padding(.horizontal, Spacing.m)
        }
    }
}
