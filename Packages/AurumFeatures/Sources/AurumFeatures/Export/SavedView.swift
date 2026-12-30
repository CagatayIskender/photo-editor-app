import SwiftUI
import AurumCore
import AurumDesign

/// After a save: the fresh print, and the offer to give the rest of the roll
/// the same look. New prints come out of the slot one after another.
struct SavedView: View {
    let app: AppModel
    @ObservedObject var model: ExportViewModel
    let picture: CGImage?
    let showPaywall: () -> Void
    let onDone: () -> Void
    private let roll: RollModel?

    init(app: AppModel, model: ExportViewModel, roll: RollModel?, picture: CGImage?, showPaywall: @escaping () -> Void, onDone: @escaping () -> Void) {
        self.app = app
        self.model = model
        self.roll = roll
        self.picture = picture
        self.showPaywall = showPaywall
        self.onDone = onDone
    }

    var body: some View {
        if let roll {
            RollView(app: app, model: model, roll: roll, picture: picture, showPaywall: showPaywall, onDone: onDone)
        } else {
            VStack(spacing: Spacing.m) {
                SavedBar(isCloseHidden: false, onClose: onDone)
                if let picture { FreshPrint(picture: picture, window: model.savedWindow).padding(.horizontal, Spacing.l) } else { DrawnCheckmark(size: 56) }
                VStack(spacing: Spacing.s) {
                    Button("Done", action: onDone).buttonStyle(GoldButtonStyle())
                    ShareButton(files: [model.savedFile].compactMap { $0 })
                }
                .padding([.horizontal, .bottom], Spacing.l)
            }
        }
    }
}

private struct SavedBar: View {
    let isCloseHidden: Bool
    let onClose: () -> Void

    var body: some View {
        HStack(spacing: Spacing.xs) {
            IconButton(.close, label: String(localized: "Close"), action: onClose)
                .opacity(isCloseHidden ? 0 : 1)
                .disabled(isCloseHidden)
            Spacer()
            DrawnCheckmark(size: 18)
            Text("Saved to Photos").aurumText(.body, color: AurumColor.textSecondary)
        }
        .padding(.leading, Spacing.xs)
        .padding(.trailing, Spacing.l)
        .padding(.top, Spacing.xs)
    }
}

private struct ShareButton: View {
    let files: [URL]

    var body: some View {
        if !files.isEmpty {
            ShareLink(items: files) {
                Label { Text("Share") } icon: { IconView(.share, size: 18) }
            }
            .buttonStyle(GlassButtonStyle())
        }
    }
}

private struct RollView: View {
    let app: AppModel
    @ObservedObject var model: ExportViewModel
    @ObservedObject var roll: RollModel
    let picture: CGImage?
    let showPaywall: () -> Void
    let onDone: () -> Void
    @State private var isPicking = false

    private static let margin: CGFloat = 20
    static let pictureSize = CGSize(width: 96, height: 120)

    private var chosen: Int { roll.count(.chosen) }
    private var printed: Int { roll.count(.printed) }
    private var failed: Int { roll.count(.failed) }
    private var isFinished: Bool { !roll.isPrinting && chosen == 0 && printed + failed > 0 }

    var body: some View {
        VStack(spacing: 0) {
            SavedBar(isCloseHidden: roll.isPrinting, onClose: onDone)
            GeometryReader { geo in
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        // What the words and the strip leave free.
                        stage.frame(height: min(max(geo.size.height - 330, 160), 460)).padding(.horizontal, Spacing.l)
                        header.padding(.horizontal, Spacing.l).padding(.top, Spacing.l).padding(.bottom, Spacing.m)
                        strip
                        Group {
                            if roll.canAskForSuggestions, !roll.isPrinting {
                                Button("Suggest photos from the same day") { Task { await roll.suggest() } }
                                    .buttonStyle(TextActionButtonStyle())
                            }
                            if model.entitlement == .free, !roll.isPrinting {
                                Button("\(Roll.freeFrames) frames free, no limit with membership", action: showPaywall)
                                    .buttonStyle(TextActionButtonStyle())
                            }
                        }
                        .padding(.horizontal, Spacing.l)
                    }
                }
            }
            buttons.padding(.horizontal, Spacing.l).padding(.vertical, Spacing.s)
        }
        .animation(Motion.respectingReduceMotion(Motion.atelier), value: roll.isPrinting)
        .task { await roll.load() }
        .interactiveDismissDisabled(roll.isPrinting)
        .sheet(isPresented: $isPicking) {
            MediaPickerView(app: app, required: roll.pickLimit, accepts: .photos, title: String(localized: "Choose photos")) { picked in
                isPicking = false
                roll.add(picked.map(\.photo))
            } onCancel: {
                isPicking = false
            }
        }
    }

    /// The newest print slides out of the slot over the one before it.
    @ViewBuilder
    private var stage: some View {
        ZStack {
            if let print = roll.latest {
                FreshPrint(picture: print.picture, window: print.window).id(print.id).transition(.asymmetric(insertion: .identity, removal: .opacity))
            } else if let picture {
                FreshPrint(picture: picture, window: model.savedWindow).transition(.asymmetric(insertion: .identity, removal: .opacity))
            }
        }
        .animation(Motion.respectingReduceMotion(Motion.settle), value: roll.latest?.id)
    }

    private var title: String {
        if roll.isPrinting { return String(localized: "Printing \(min(roll.done + 1, roll.total)) of \(roll.total)") }
        if isFinished { return printed > 0 ? String(localized: "\(printed) more saved to Photos") : String(localized: "Those photos couldn't be printed") }
        return chosen > 0 ? String(localized: "\(chosen) more in the same look") : String(localized: "Carry on in the same look")
    }

    private var detail: String? {
        if roll.isPrinting { return String(localized: "Finished prints are already in Photos.") }
        if failed > 0 { return String(localized: "\(failed) couldn't be opened or saved. The others are safe.") }
        if isFinished { return nil }
        if let look = roll.look, roll.finish != .plain { return String(localized: "Choose the rest of the roll and it all turns \(look.name), in the same finish.") }
        if let look = roll.look { return String(localized: "Choose the rest of the roll and it all turns \(look.name).") }
        return String(localized: "Choose the rest of the roll and it all gets the same settings.")
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: Spacing.xxs) {
            Text(title).aurumText(.title).accessibilityAddTraits(.isHeader)
            if let detail { Text(detail).aurumText(.body, color: AurumColor.textSecondary) }
        }
        .fixedSize(horizontal: false, vertical: true)
        .accessibilityElement(children: .combine)
        .aurumEntrance(2)
    }

    private var strip: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 10) {
                    if !roll.isPrinting { pickTile }
                    ForEach(Array(roll.frames.enumerated()), id: \.element.id) { index, frame in
                        Button { roll.toggle(frame.id); Haptics.detent() } label: { RollFrameView(frame: frame) }
                            .buttonStyle(.pressable)
                            .disabled(roll.isPrinting || !(frame.status == .chosen || frame.status == .skipped))
                            .accessibilityLabel("Frame \(index + 1)")
                            .accessibilityValue(value(of: frame.status))
                            .task { await roll.requestPicture(for: frame.id) }
                    }
                }
                .padding(.horizontal, Spacing.l)
                .frame(height: Self.pictureSize.height + Self.margin * 2)
                .background(FilmBase(margin: Self.margin))
            }
            .frame(height: Self.pictureSize.height + Self.margin * 2)
            .onChange(of: roll.frames.first { $0.status == .printing }?.id) { id in
                guard let id else { return }
                withAnimation(Motion.respectingReduceMotion(Motion.settle)) { proxy.scrollTo(id, anchor: .center) }
            }
        }
        .aurumEntrance(3)
    }

    /// Any other photo in the library. A free user whose frames are used up sees the membership instead.
    private var pickTile: some View {
        Button { if roll.pickLimit == 0 { showPaywall() } else { isPicking = true } } label: {
            VStack(spacing: Spacing.xs) {
                IconView(.plus, size: 22).foregroundColor(AurumColor.accent)
                Text("Choose others")
                    .aurumText(.label, color: AurumColor.textSecondary)
                    .multilineTextAlignment(.center)
                    .minimumScaleFactor(0.8)
            }
            .padding(Spacing.xs)
            .frame(width: Self.pictureSize.width, height: Self.pictureSize.height)
            .overlay { RoundedRectangle(cornerRadius: 3).strokeBorder(AurumColor.accent.opacity(0.6), lineWidth: 1) }
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressable)
        .accessibilityIdentifier("roll.choose")
    }

    private func value(of status: RollModel.Status) -> String {
        switch status {
        case .chosen: return String(localized: "Selected")
        case .skipped: return String(localized: "Not selected")
        case .waiting: return String(localized: "Waiting")
        case .printing: return String(localized: "Printing")
        case .printed: return String(localized: "Saved to Photos")
        case .failed: return String(localized: "Not saved")
        }
    }

    @ViewBuilder
    private var buttons: some View {
        VStack(spacing: Spacing.s) {
            if roll.isPrinting {
                Button(roll.isStopping ? String(localized: "Finishing this frame…") : String(localized: "Stop")) { roll.stop() }
                    .buttonStyle(GlassButtonStyle())
            } else {
                if isFinished, failed > 0 {
                    Button("Try again") { Task { await roll.retryFailed() } }.buttonStyle(GoldButtonStyle())
                } else if chosen > 0 {
                    Button("Print \(chosen)") { Task { await roll.print(); Haptics.success() } }
                        .buttonStyle(GoldButtonStyle())
                        .accessibilityIdentifier("roll.print")
                } else {
                    Button("Done", action: onDone).buttonStyle(GoldButtonStyle())
                }
                ShareButton(files: [model.savedFile].compactMap { $0 } + roll.files)
            }
        }
    }
}

private struct RollFrameView: View {
    let frame: RollModel.Frame

    private var fade: Double {
        switch frame.status {
        case .skipped, .failed: return 0.35
        case .waiting: return 0.6
        default: return 1
        }
    }

    var body: some View {
        ZStack {
            Color.black.opacity(0.35)
            if let picture = frame.picture {
                Image(decorative: picture, scale: 1).resizable().scaledToFill().opacity(fade).transition(.opacity)
            }
        }
        .frame(width: RollView.pictureSize.width, height: RollView.pictureSize.height)
        .clipShape(RoundedRectangle(cornerRadius: 3))
        .overlay {
            if frame.status == .printing { RoundedRectangle(cornerRadius: 3).strokeBorder(AurumColor.accent, lineWidth: 1.5) }
        }
        .overlay(alignment: .topTrailing) { badge.frame(width: 22, height: 22).padding(6) }
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: frame.status)
        .contentShape(Rectangle())
    }

    @ViewBuilder
    private var badge: some View {
        switch frame.status {
        case .chosen, .printed:
            Circle().fill(AurumColor.accent).frame(width: 20, height: 20)
                .overlay { IconView(.check, size: 13).foregroundColor(AurumColor.onAccent) }
        case .skipped:
            Circle().strokeBorder(AurumColor.accent, lineWidth: 1.5).frame(width: 20, height: 20)
        case .printing:
            GoldProgressRing(progress: nil, size: 22)
        case .failed:
            Circle().fill(AurumColor.textPrimary).frame(width: 20, height: 20)
                .overlay { IconView(.close, size: 12).foregroundColor(AurumColor.background) }
        case .waiting:
            EmptyView()
        }
    }
}
