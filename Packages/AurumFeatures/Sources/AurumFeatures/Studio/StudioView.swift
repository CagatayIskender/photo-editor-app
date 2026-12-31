import SwiftUI
import AurumCore
import AurumDesign
import AurumRender

/// The editor. The photo fills the space above a tool sheet and the tool rail.
///
/// Gestures on the photo:
/// - pinch zooms, and a double tap goes to the actual size and back;
/// - press and hold shows the original, and the button in the corner lays it
///   beside the edit;
/// - swipe left or right on the whole photo moves to the next or previous
///   look while Looks is open; zoomed in, a finger moves the photo;
/// - tap an overlay to select it, then drag, pinch and rotate it.
///
/// On regular width (iPad) the tool rail runs down the leading edge, the
/// photo takes the centre and the active tool's controls sit in a trailing
/// inspector. A hardware keyboard adds ⌘Z, ⇧⌘Z, ⌘E and the arrow keys.
struct StudioView: View {
    @ObservedObject var model: StudioViewModel
    let onClose: () -> Void
    @ObservedObject var app: AppModel
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @State private var chromeShown = false
    @State private var closing = false
    @State private var confirmExit = false

    var body: some View {
        Group {
            if model.isChoosingLook, let sheet = model.lookSheet {
                ContactSheet(
                    model: sheet, lookCount: model.catalog.looks.count,
                    onKeep: { look in withAnimation(Motion.velvet) { model.keepLook(look) } },
                    onShowAll: { withAnimation(Motion.velvet) { model.closeLookSheet() } },
                    onClose: { if model.isLookSheetFirst { close() } else { withAnimation(Motion.velvet) { model.closeLookSheet() } } }
                )
                .transition(.opacity)
            } else if horizontalSizeClass == .regular {
                regularLayout
            } else {
                compactLayout
            }
        }
        .animation(Motion.respectingReduceMotion(Motion.atelier), value: model.activeTool)
        .onAppear {
            guard !chromeShown else { return }
            withAnimation(Motion.respectingReduceMotion(Motion.atelier)) { chromeShown = true }
        }
        .background(AurumColor.background.ignoresSafeArea())
        .safeAreaInset(edge: .top, spacing: 0) {
            if model.saveFailed {
                HStack {
                    Text("Changes not saved")
                    Spacer()
                    Button("Try again") { model.keep(withPicture: true) }
                        .foregroundStyle(AurumColor.accent)
                }
                .padding(.horizontal, Spacing.s)
                .frame(minHeight: 44)
                .background(AurumColor.background)
            }
        }
        .disabled(closing)
        .interactiveDismissDisabled()
        .alert("Close without saving changes?", isPresented: $confirmExit) {
            Button("Try again") { close(retry: true) }
            Button("Close without saving", role: .destructive) {
                if model.needsExitConfirmation { onClose() }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Your latest changes couldn't be saved. Try again before closing.")
                + Text("\n\n") + Text("Your latest changes will be lost.")
        }
        .onChange(of: model.saveFailed) { failed in
            if !failed { confirmExit = false }
        }
        .preferredColorScheme(.dark)
        .task(id: model.isLoading || model.isChoosingLook) {
            // Once the photo is up and has settled, a look at what it could do with.
            guard !model.isLoading, !model.isChoosingLook, !model.loadFailed else { return }
            try? await Task.sleep(nanoseconds: 800_000_000)
            guard !Task.isCancelled else { return }
            await model.analyse()
        }
        // The system may end the app any time after it leaves the screen.
        .onChange(of: scenePhase) { phase in
            if phase == .background { model.keep(withPicture: true) }
        }
        .sheet(isPresented: $model.isExportPresented) {
            ExportSheet(model: model.makeExportModel(), app: app, picture: model.scheduler.image)
        }
    }

    private func close(retry: Bool = false) {
        guard !closing else { return }
        if model.needsExitConfirmation && !retry {
            confirmExit = true
            return
        }
        closing = true
        Task {
            if await model.saveDraft() {
                onClose()
            } else {
                closing = false
                confirmExit = true
            }
        }
    }

    private var compactLayout: some View {
        VStack(spacing: 0) {
            topBar
            StudioCanvas(model: model, scheduler: model.scheduler)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            if let tool = model.activeTool {
                toolSheet(tool)
                    .transition(.aurumSheet)
            }
            toolRail
        }
    }

    private var regularLayout: some View {
        VStack(spacing: 0) {
            topBar
            HStack(spacing: 0) {
                verticalToolRail
                ColumnHairline()
                StudioCanvas(model: model, scheduler: model.scheduler)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                if let tool = model.activeTool {
                    InspectorColumn(title: tool.title) {
                        toolContent(tool)
                    }
                    .transition(reduceMotion ? .opacity : .move(edge: .trailing).combined(with: .opacity))
                }
            }
        }
        .background { lookKeyCommands }
    }

    /// Arrow keys move through the looks, as a swipe on the photo does.
    @ViewBuilder
    private var lookKeyCommands: some View {
        if model.isChangingLooks {
            ZStack {
                Button("Previous look") { model.cycleLook(by: -1) }
                    .keyboardShortcut(.leftArrow, modifiers: [])
                Button("Next look") { model.cycleLook(by: 1) }
                    .keyboardShortcut(.rightArrow, modifiers: [])
            }
            .frame(width: 0, height: 0)
            .opacity(0)
            .accessibilityHidden(true)
        }
    }

    // MARK: Top bar

    private var topBar: some View {
        HStack(spacing: 0) {
            IconButton(.close, label: String(localized: "Close")) {
                close()
            }
            .accessibilityIdentifier("studio.close")
            Spacer(minLength: 0)
            IconButton(.undo, label: String(localized: "Undo"), isEnabled: model.canUndo) { model.undo() }
                .keyboardShortcut("z", modifiers: .command)
            IconButton(.redo, label: String(localized: "Redo"), isEnabled: model.canRedo) { model.redo() }
                .keyboardShortcut("z", modifiers: [.command, .shift])
            Spacer(minLength: Spacing.xxs)
            Button("Export") {
                model.openExport()
            }
            .buttonStyle(GoldButtonStyle(compact: true))
            .disabled(model.isLoading)
            .keyboardShortcut("e", modifiers: .command)
            .accessibilityIdentifier("studio.export")
        }
        .padding(.horizontal, Spacing.s)
        .frame(minHeight: 52)
        // Beyond this the bar would push its own buttons off a narrow phone.
        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
        .opacity(chromeShown ? 1 : 0)
        .offset(y: chromeShown || reduceMotion ? 0 : -10)
    }

    // MARK: Tools

    private func toolSheet(_ tool: StudioTool) -> some View {
        ToolSheet {
            // Beyond this the controls would leave no room for the photo.
            toolContent(tool).dynamicTypeSize(...DynamicTypeSize.accessibility1)
        }
    }

    @ViewBuilder
    private func toolContent(_ tool: StudioTool) -> some View {
        switch tool {
        case .fixes: FixesSheet(model: model, scheduler: model.scheduler, app: app)
        case .looks: LooksSheet(model: model)
        case .adjust: AdjustSheet(model: model)
        case .retouch: RetouchSheet(model: model)
        case .crop: CropSheet(model: model)
        case .text: TextSheet(model: model)
        case .stickers: StickersSheet(model: model, entitlement: app.entitlement)
        }
    }

    /// The tool rail down the leading edge, on iPad.
    private var verticalToolRail: some View {
        ScrollView(.vertical, showsIndicators: false) {
            VStack(spacing: Spacing.xs) {
                ForEach(StudioTool.allCases) { tool in
                    railItem(tool)
                }
            }
            .padding(.vertical, Spacing.s)
            .padding(.horizontal, Spacing.xxs)
        }
        .frame(width: 76)
        .background(AurumColor.background)
        .opacity(chromeShown ? 1 : 0)
    }

    private var toolRail: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 0) {
                ForEach(StudioTool.allCases) { tool in
                    // Narrow enough for all of them on a phone.
                    railItem(tool, fitting: 52).frame(maxWidth: .infinity)
                }
            }
            TickingRow {
                HStack(spacing: 0) {
                    ForEach(StudioTool.allCases) { tool in
                        railItem(tool)
                    }
                }
                .padding(.horizontal, Spacing.xs)
            }
        }
        .frame(height: 68)
        .background(AurumColor.background)
        .opacity(chromeShown ? 1 : 0)
        .offset(y: chromeShown || reduceMotion ? 0 : 14)
    }

    private func railItem(_ tool: StudioTool, fitting width: CGFloat = 64) -> some View {
        // A dot when something in this photo is worth putting right.
        let waits = tool == .fixes && model.hasNotableFix
        return ToolRailItem(icon: Self.icon(for: tool), title: tool.title, isActive: model.activeTool == tool, minWidth: width) {
            model.toolOpened(tool)
            Haptics.detent()
        }
        .overlay(alignment: .topTrailing) {
            if tool.isPremium {
                CrownBadge(size: 14).offset(x: -10, y: 2).allowsHitTesting(false)
            }
            if waits {
                Circle().fill(AurumColor.accent).frame(width: 5, height: 5).offset(x: -13, y: 9).allowsHitTesting(false)
                    .transition(.opacity)
            }
        }
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: waits)
        .accessibilityIdentifier("tool.\(tool.rawValue)")
    }

    static func icon(for tool: StudioTool) -> AurumIcon {
        switch tool {
        case .fixes: return .sparkle
        case .looks: return .looks
        case .adjust: return .adjust
        case .retouch: return .retouch
        case .crop: return .crop
        case .text: return .text
        case .stickers: return .stickers
        }
    }
}

// MARK: - Canvas

/// The photo: framed by `CropStage` while the crop tool is out, otherwise
/// zoomable, with its overlays and the look change played over it.
struct StudioCanvas: View {
    @ObservedObject var model: StudioViewModel
    @ObservedObject var scheduler: PreviewScheduler
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.displayScale) private var displayScale
    @StateObject private var change = LookChange()
    @StateObject private var zoom = PhotoZoom()
    /// Not watched here: a moving finger redraws only its own stroke.
    @State private var eraser = EraserHand()
    @State private var isHintShown = false
    /// How far across the part of the photo in view the original reaches, 0...1.
    @State private var split: CGFloat = 0.5

    var body: some View {
        GeometryReader { geo in
            let container = CGRect(origin: .zero, size: geo.size).insetBy(dx: Spacing.xs, dy: 0)
            ZStack {
                if model.activeTool == .crop, let stage = scheduler.stage {
                    CropStage(model: model, image: stage).transition(.opacity)
                } else if let image = scheduler.image {
                    photo(image, in: container, canvas: geo.size).transition(.opacity)
                } else if model.loadFailed {
                    Text("This photo couldn't be opened.").aurumText(.body, color: AurumColor.textTertiary)
                } else {
                    loadingPlaceholder(in: container)
                }
                if model.isComparing {
                    Text("ORIGINAL").aurumText(.label, color: AurumColor.textPrimary)
                        .padding(.horizontal, Spacing.xs).padding(.vertical, 4)
                        .background(Capsule().fill(.black.opacity(0.5)))
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                        .padding(.top, Spacing.s)
                        .allowsHitTesting(false)
                        .transition(.aurumPop)
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
            .animation(Motion.respectingReduceMotion(Motion.velvet), value: scheduler.image != nil)
            .animation(Motion.respectingReduceMotion(Motion.velvet), value: model.activeTool == .crop && scheduler.stage != nil)
            .animation(Motion.respectingReduceMotion(Motion.atelier), value: model.isComparing)
            .animation(Motion.respectingReduceMotion(Motion.velvet), value: model.openColourTool)
            .onChange(of: model.activeLook?.lookID) { _ in
                change.lookChanged(to: model.activeLookRecipe, catalog: model.catalog, showing: scheduler.image, animated: !reduceMotion && Motion.loopsEnabled)
            }
            .onChange(of: scheduler.image.map(ObjectIdentifier.init)) { _ in change.rendered() }
            .onChange(of: zoom.isZoomed) { model.setZoomed($0) }
            .onAppear {
                eraser.radius = { [weak model] in EraserHand.radius(for: model?.eraserSize ?? 0) }
                eraser.onStroke = { [weak model] stroke in
                    guard let model else { return 0 }
                    model.erase(stroke.points, radius: stroke.radius)
                    return model.document.photoTouches.removals
                }
            }
            .onChange(of: model.isDivided) { isDivided in
                guard isDivided else { return }
                split = reduceMotion ? 0.5 : 0
                withAnimation(Motion.respectingReduceMotion(Motion.settle)) { split = 0.5 }
            }
            .onChange(of: model.activeTool) { if $0 == .crop { zoom.fit() } }
            .task { await showHintOnce() }
        }
        .clipped()
    }

    private func photo(_ image: CGImage, in container: CGRect, canvas: CGSize) -> some View {
        let fitted = Self.fittedRect(imageSize: CGSize(width: image.width, height: image.height), in: container)
        let pixels = model.document.crop.outputSize(for: model.document.source.pixelSize)
        zoom.layout(viewport: canvas, photo: fitted.size, actual: fitted.width > 0 ? CGFloat(pixels.width) / (fitted.width * displayScale) : 1)
        let frame = zoom.frame
        // The look's name stays on the part of the photo in view.
        let inView = frame.intersection(CGRect(origin: .zero, size: canvas))
        return ZStack {
            Image(decorative: model.isComparing ? image : model.detail ?? image, scale: 1)
                .resizable()
                .frame(width: frame.width, height: frame.height)
                .position(x: frame.midX, y: frame.midY)
            if let outgoing = change.outgoing {
                LookSweep(outgoing: outgoing, progress: change.progress, towardsLeading: change.isForward)
                    .frame(width: frame.width, height: frame.height)
                    .position(x: frame.midX, y: frame.midY)
            }
            if let look = change.announced, !model.isComparing, !inView.isNull {
                LookTitleCard(look: look, isFilm: look.collection == model.catalog.filmCollectionID)
                    .frame(width: inView.width, height: inView.height, alignment: .bottomLeading)
                    .position(x: inView.midX, y: inView.midY)
                    .id(look.id)
                    .transition(.opacity)
            }
            EraserStrokes(hand: eraser, scheduler: scheduler, inDocument: model.document.photoTouches.removals)
                .frame(width: frame.width, height: frame.height)
                .position(x: frame.midX, y: frame.midY)
                .opacity(model.isComparing ? 0 : 1)
            PhotoSurface(
                zoom: zoom,
                eraser: model.isErasing ? eraser : nil,
                onTap: { at in
                    model.selectedOverlayID = nil
                    guard model.openColourTool == .mix, frame.contains(at), frame.width > 0, frame.height > 0 else { return }
                    model.pickColour(at: NormalizedPoint(x: (at.x - frame.minX) / frame.width, y: (at.y - frame.minY) / frame.height))
                },
                onSwipe: { offset in
                    guard model.isChangingLooks, model.selectedOverlayID == nil else { return }
                    model.cycleLook(by: offset)
                    Haptics.apply()
                },
                onCompare: { pressing in
                    model.isComparing = pressing
                    if pressing { Haptics.detent() }
                }
            )
            .accessibilityElement()
            .accessibilityLabel(imageLabel)
            .accessibilityHint(model.isChangingLooks ? Text("Swipe left or right with three fingers to change the look") : Text(verbatim: ""))
            .accessibilityAddTraits(.isImage)
            .accessibilityScrollAction { edge in if model.isChangingLooks { model.cycleLook(by: edge == .trailing ? -1 : 1) } }
            .accessibilityAction(named: zoom.isZoomed ? Text("Fit to screen") : Text("Actual size")) { zoom.toggle() }
            OverlayLayer(model: model, frame: frame)
                .opacity(model.isComparing ? 0 : 1)
                .allowsHitTesting(!model.isErasing)
            if model.isDivided, !model.isComparing, let original = model.original, !inView.isNull {
                Image(decorative: original, scale: 1)
                    .resizable()
                    .frame(width: frame.width, height: frame.height)
                    .position(x: frame.midX, y: frame.midY)
                    .mask {
                        Rectangle()
                            .frame(width: inView.width * split, height: inView.height)
                            .position(x: inView.minX + inView.width * split / 2, y: inView.midY)
                    }
                    .allowsHitTesting(false)
                CompareDivider(split: $split, view: inView)
            }
            if let pick = model.fine.pick, model.openColourTool == .mix {
                PickedColour(pick: pick)
                    .id(pick.id)
                    .position(x: frame.minX + frame.width * pick.point.x, y: frame.minY + frame.height * pick.point.y)
            }
            if model.openColourTool == .curve, !model.isComparing {
                CurveStage(model: model).transition(.opacity)
            }
            closeUpControls(image)
            if !inView.isNull {
                CompareButton(model: model)
                    .padding(4)
                    .frame(width: inView.width, height: inView.height, alignment: .bottomTrailing)
                    .position(x: inView.midX, y: inView.midY)
            }
            if model.openColourTool == .mix { PickHint(pick: model.fine.pick) }
            if model.isErasing { EraserSize(size: model.eraserSize) }
        }
    }

    /// Where the view is on the photo, and how close. Tapping the scale fits the photo again.
    @ViewBuilder
    private func closeUpControls(_ image: CGImage) -> some View {
        Group {
            if zoom.isZoomed {
                ZStack {
                    ZoomMap(image: image, zoom: zoom)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
                    Button { zoom.fit() } label: {
                        Text(verbatim: zoom.scale.formatted(.number.precision(.fractionLength(1))) + "×")
                            .aurumText(.headline)
                            .monospacedDigit()
                            .padding(.horizontal, Spacing.s).padding(.vertical, Spacing.xs)
                            .background(Capsule().fill(AurumColor.background.opacity(0.72)))
                            .reachable()
                    }
                    .buttonStyle(.plain)
                    .accessibilityHint("Fit to screen")
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
                }
                .padding(Spacing.s)
                .transition(.opacity)
            } else if isHintShown, model.openColourTool == nil, !model.isComparing {
                Text("Double-tap for actual size, pinch to zoom")
                    .aurumText(.caption, color: AurumColor.textPrimary)
                    .padding(.horizontal, Spacing.s).padding(.vertical, Spacing.xs)
                    .background(Capsule().fill(AurumColor.background.opacity(0.72)))
                    .multilineTextAlignment(.center)
                    // At the top: a look says its name at the bottom, beside the compare button.
                    .padding(.horizontal, Spacing.m)
                    .padding(.top, Spacing.s)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                    .allowsHitTesting(false)
                    .transition(.opacity)
            }
        }
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: zoom.isZoomed)
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: isHintShown)
    }

    /// Says once, on the first photo ever edited, that the photo can be looked at closely.
    private func showHintOnce() async {
        let preferences = model.deps.preferences
        guard !preferences.hasSeenZoomHint else { return }
        // After the look's name has come and gone.
        try? await Task.sleep(nanoseconds: 2_400_000_000)
        guard !Task.isCancelled else { return }
        preferences.hasSeenZoomHint = true
        isHintShown = true
        try? await Task.sleep(nanoseconds: 4_200_000_000)
        isHintShown = false
    }

    private func loadingPlaceholder(in container: CGRect) -> some View {
        ZStack {
            SkeletonBlock(cornerRadius: Radius.chip)
                .frame(width: container.width * 0.8, height: container.height * 0.8)
            GoldProgressRing(progress: nil, size: 36)
        }
        .transition(.opacity)
    }

    private var imageLabel: String {
        if let look = model.activeLookRecipe {
            return String(localized: "Your photo, with the \(look.name) look")
        }
        return String(localized: "Your photo")
    }

    /// The largest rect with the image's aspect ratio that fits in `container`.
    static func fittedRect(imageSize: CGSize, in container: CGRect) -> CGRect {
        guard imageSize.width > 0, imageSize.height > 0, container.width > 0, container.height > 0 else { return .zero }
        let scale = min(container.width / imageSize.width, container.height / imageSize.height)
        let size = CGSize(width: imageSize.width * scale, height: imageSize.height * scale)
        return CGRect(x: container.midX - size.width / 2, y: container.midY - size.height / 2, width: size.width, height: size.height)
    }
}
