import SwiftUI
import AurumCore
import AurumDesign
import AurumRender
import AurumServices

/// The AURUM camera: a live preview wearing the chosen look, a strip of
/// looks to swap while framing, and one shutter for a photo or a video. A
/// pinch magnifies and a tap focuses. A photo opens in the Studio still
/// wearing its look (so it can be changed); a video opens in the video editor.
struct CameraView: View {
    @ObservedObject var app: AppModel
    @StateObject private var camera: CameraController
    @State private var selectedLookID: String?
    @State private var showsGrid = false
    @State private var timerSeconds = 0
    @State private var countdown: Int?
    @State private var isBusy = false
    /// The movie being recorded.
    @State private var recording: URL?
    /// The magnification when the fingers came down.
    @State private var pinchStart: Double?
    /// Where the preview was tapped to focus, in its own points.
    @State private var focusSpot: FocusSpot?
    @State private var message: String?
    @State private var flashOpacity: Double = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase

    init(app: AppModel) {
        self.app = app
        _camera = StateObject(wrappedValue: CameraController(catalog: app.catalog))
    }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            switch camera.state {
            case .denied:
                deniedState
            case .failed(let reason):
                failedState(reason)
            default:
                VStack(spacing: 0) {
                    topBar
                    preview
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                    lookStrip
                    controls
                }
            }
        }
        .preferredColorScheme(.dark)
        .statusBarHidden(true)
        .task { await camera.start() }
        .onDisappear { camera.stop() }
        .onChange(of: scenePhase) { phase in
            // The camera stops when the app leaves the screen, so the video ends there.
            if phase == .background, isRecording { Task { await finishRecording() } }
        }
    }

    private var isRecording: Bool { camera.state == .recording }

    // MARK: Top bar

    private var topBar: some View {
        HStack(spacing: Spacing.xs) {
            IconButton(.close, label: String(localized: "Close")) { app.closeFlow() }
                .disabled(isRecording || isBusy)
                .accessibilityIdentifier("camera.close")
            Spacer()
            if isRecording {
                HStack(spacing: 6) {
                    RecordingDot()
                    Text(verbatim: VideoEditorView.timecode(camera.recordingSeconds))
                        .aurumText(.caption)
                        .monospacedDigit()
                }
                .padding(.horizontal, Spacing.s)
                .frame(height: 28)
                .background(Capsule().fill(.black.opacity(0.5)))
                .accessibilityElement(children: .combine)
                .accessibilityLabel(String(localized: "Recording, \(VideoEditorView.timecode(camera.recordingSeconds))"))
            } else {
                if camera.hasFlash { flashButton }
                if camera.mode == .photo { timerButton }
                Button { showsGrid.toggle(); Haptics.detent() } label: {
                    Text("Grid")
                        .aurumText(.label, color: showsGrid ? AurumColor.accent : AurumColor.textSecondary)
                        .frame(minWidth: Size.touch, minHeight: Size.touch)
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(showsGrid ? .isSelected : [])
            }
            Spacer()
            IconButton(.flip, label: String(localized: "Switch camera"), isEnabled: !isRecording && !isBusy) {
                Haptics.detent()
                switchCamera { await camera.flip() }
            }
        }
        .padding(.horizontal, Spacing.s)
        .frame(height: 52)
    }

    /// Off, automatic, on. For video it is a steady light.
    private var flashButton: some View {
        Button { camera.cycleFlash(); Haptics.detent() } label: {
            HStack(spacing: 1) {
                IconView(camera.flash == .off ? .flashOff : .flash, size: 22)
                if camera.flash == .auto { Text(verbatim: "A").font(AurumTextStyle.label.font) }
            }
            .foregroundColor(camera.flash == .off ? AurumColor.textSecondary : AurumColor.accent)
            .frame(minWidth: Size.touch, minHeight: Size.touch)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Flash")
        .accessibilityValue(flashValue)
        .accessibilityIdentifier("camera.flash")
    }

    private var flashValue: String {
        switch camera.flash {
        case .off: return String(localized: "Off")
        case .auto: return String(localized: "Automatic")
        case .on: return String(localized: "On")
        }
    }

    private var timerButton: some View {
        Button { cycleTimer() } label: {
            Text(timerSeconds == 0 ? String(localized: "Timer off") : String(localized: "\(timerSeconds) s"))
                .aurumText(.label, color: timerSeconds == 0 ? AurumColor.textSecondary : AurumColor.accent)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .frame(minWidth: Size.touch, minHeight: Size.touch)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Self-timer")
        .accessibilityValue(timerSeconds == 0 ? String(localized: "Off") : String(localized: "\(timerSeconds) seconds"))
    }

    /// Changes the lens, the side or the mode. The shutter waits until the camera is ready again.
    private func switchCamera(_ change: @escaping () async -> Void) {
        guard !isBusy, !isRecording else { return }
        isBusy = true
        Task {
            await change()
            isBusy = false
        }
    }

    // MARK: Preview

    private var preview: some View {
        ZStack {
            if let image = camera.preview {
                Image(decorative: image, scale: 1)
                    .resizable()
                    .scaledToFit()
                    .clipShape(RoundedRectangle(cornerRadius: Radius.chip))
                    .accessibilityLabel(previewLabel)
                    .accessibilityAddTraits(.isImage)
                    .overlay { if showsGrid { CameraGrid().allowsHitTesting(false) } }
                    .overlay { focusArea }
                    .overlay(alignment: .bottom) { lensBar }
            } else {
                GoldProgressRing(progress: nil, size: 36)
            }
            Color.white.opacity(flashOpacity).allowsHitTesting(false).accessibilityHidden(true)
            if let countdown {
                Text(verbatim: "\(countdown)")
                    .font(AurumTextStyle.display.font.weight(.light))
                    .scaleEffect(2.4)
                    .foregroundColor(AurumColor.textPrimary)
                    .shadow(color: .black.opacity(0.5), radius: 12)
                    .id(countdown)
                    .transition(reduceMotion ? .opacity : .scale(scale: 1.4).combined(with: .opacity))
                    .accessibilityLabel(String(localized: "Taking photo in \(countdown)"))
            }
            if let message {
                NoticeBanner(text: message) { self.message = nil }
                    .frame(maxHeight: .infinity, alignment: .top)
                    .padding(.top, Spacing.s)
            }
        }
        .padding(.horizontal, Spacing.xs)
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: countdown)
    }

    /// Takes the taps and pinches on the picture itself, not on the bars beside it.
    private var focusArea: some View {
        GeometryReader { geo in
            ZStack {
                Color.clear.contentShape(Rectangle())
                    .gesture(SpatialTapGesture().onEnded { tap in
                        focusSpot = FocusSpot(point: tap.location)
                        camera.focus(at: CGPoint(x: tap.location.x / geo.size.width, y: tap.location.y / geo.size.height))
                        Haptics.detent()
                    })
                    .simultaneousGesture(
                        MagnificationGesture()
                            .onChanged { scale in
                                let start = pinchStart ?? camera.zoom
                                pinchStart = start
                                camera.setZoom(start * scale)
                            }
                            .onEnded { _ in pinchStart = nil }
                    )
                if let focusSpot { FocusRing().id(focusSpot.id).position(focusSpot.point) }
            }
        }
        .accessibilityElement()
        .accessibilityLabel("Zoom")
        .accessibilityValue(Self.magnification(camera.zoom))
        .accessibilityAdjustableAction { direction in
            camera.setZoom(direction == .increment ? camera.zoom * 1.25 : camera.zoom / 1.25)
        }
    }

    /// One button for each lens. The one in use shows how far the picture is magnified.
    private var lensBar: some View {
        HStack(spacing: 0) {
            ForEach(camera.lenses, id: \.self) { lens in
                let isCurrent = lens == camera.lens
                Button {
                    Haptics.detent()
                    if isCurrent { camera.setZoom(lens) } else { switchCamera { await camera.setLens(lens) } }
                } label: {
                    Text(verbatim: Self.magnification(isCurrent ? camera.zoom : lens))
                        .aurumText(.label, color: isCurrent ? AurumColor.accent : AurumColor.textPrimary)
                        .monospacedDigit()
                        .padding(.horizontal, Spacing.xs)
                        .frame(minWidth: 36, minHeight: 32)
                        .background(Capsule().fill(.black.opacity(isCurrent ? 0.6 : 0.4)))
                        .frame(minWidth: Size.touch, minHeight: Size.touch)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                // A movie keeps the lens it was started with.
                .disabled(isRecording && !isCurrent)
                .opacity(isRecording && !isCurrent ? 0 : 1)
                .accessibilityAddTraits(isCurrent ? .isSelected : [])
            }
        }
        .padding(.bottom, Spacing.xxs)
    }

    /// For example "1×", or "0,5×" in Turkish.
    static func magnification(_ zoom: Double) -> String {
        zoom.formatted(.number.precision(.fractionLength(0...1))) + "×"
    }

    private var previewLabel: String {
        if let id = selectedLookID, let look = app.catalog.look(id: id) {
            return String(localized: "Camera preview, with the \(look.name) look")
        }
        return String(localized: "Camera preview")
    }

    // MARK: Looks

    private var lookStrip: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(spacing: Spacing.s) {
                Button { selectLook(nil) } label: {
                    LookThumbnail(name: String(localized: "Original"), image: nil, swatch: [AurumColor.surfaceRaised, AurumColor.surface], isSelected: selectedLookID == nil, isPremium: false)
                }
                .buttonStyle(.pressable)
                ForEach(app.catalog.looks) { look in
                    Button { selectLook(look.id) } label: {
                        LookThumbnail(
                            name: look.name,
                            image: nil,
                            swatch: look.swatch.map(Color.init(hex:)),
                            isSelected: selectedLookID == look.id,
                            isPremium: look.tier == .member
                        )
                    }
                    .buttonStyle(.pressable)
                }
            }
            .padding(.horizontal, Spacing.m)
            .padding(.vertical, 4)
        }
        .frame(height: 112)
        .animation(Motion.respectingReduceMotion(Motion.atelier), value: selectedLookID)
        .disabled(isBusy)
    }

    private func selectLook(_ id: String?) {
        selectedLookID = id
        var doc = EditDocument(source: camera.document.source)
        if let id { doc.applyLook(id) }
        camera.document = doc
        camera.documentDidChange()
        Haptics.apply()
        if let id {
            app.deps.analytics.track(.lookApplied(lookID: id, premium: app.catalog.look(id: id)?.tier == .member))
        }
    }

    // MARK: Shutter

    private var controls: some View {
        VStack(spacing: 0) {
            shutter
            HStack(spacing: Spacing.l) {
                modeButton(.photo, String(localized: "Photo"))
                modeButton(.video, String(localized: "Video"))
            }
            .opacity(isRecording ? 0 : 1)
            .disabled(isRecording || isBusy || countdown != nil)
        }
        .padding(.bottom, Spacing.xs)
    }

    private func modeButton(_ mode: CameraController.Mode, _ title: String) -> some View {
        Button {
            Haptics.detent()
            switchCamera {
                await camera.setMode(mode)
                if camera.mode == .video, !camera.hasSound {
                    message = String(localized: "The microphone is off, so the video will be silent. You can allow it in Settings.")
                }
            }
        } label: {
            Text(title)
                .aurumText(.label, color: camera.mode == mode ? AurumColor.accent : AurumColor.textSecondary)
                .frame(minWidth: 64, minHeight: Size.touch)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(camera.mode == mode ? .isSelected : [])
        .accessibilityIdentifier(mode == .photo ? "camera.mode.photo" : "camera.mode.video")
    }

    private var shutter: some View {
        Button {
            Task { await shutterTapped() }
        } label: {
            ZStack {
                Circle()
                    .stroke(AurumColor.textPrimary.opacity(0.9), lineWidth: 3)
                    .frame(width: 78, height: 78)
                RoundedRectangle(cornerRadius: isRecording ? 8 : 31)
                    .fill(camera.mode == .video ? Color.red : AurumColor.textPrimary)
                    .frame(width: isRecording ? 30 : 62, height: isRecording ? 30 : 62)
                if isBusy {
                    ProgressView().tint(AurumColor.onAccent)
                }
            }
            .frame(width: 88, height: 88)
            .contentShape(Circle())
        }
        .buttonStyle(.pressable)
        .animation(Motion.respectingReduceMotion(Motion.atelier), value: isRecording)
        .animation(Motion.respectingReduceMotion(Motion.velvet), value: camera.mode)
        .allowsHitTesting(!isBusy && countdown == nil && camera.state != .idle)
        .accessibilityLabel(shutterLabel)
        .accessibilityIdentifier("camera.shutter")
    }

    private var shutterLabel: String {
        if isRecording { return String(localized: "Stop recording") }
        return camera.mode == .video ? String(localized: "Record video") : String(localized: "Shutter")
    }

    private func cycleTimer() {
        timerSeconds = timerSeconds == 0 ? 3 : (timerSeconds == 3 ? 10 : 0)
        Haptics.detent()
    }

    private func shutterTapped() async {
        guard !isBusy, countdown == nil else { return }
        if isRecording { return await finishRecording() }
        if camera.mode == .video { return startRecording() }
        if timerSeconds > 0 {
            for n in stride(from: timerSeconds, through: 1, by: -1) {
                countdown = n
                Haptics.detent()
                try? await Task.sleep(nanoseconds: 1_000_000_000)
            }
            countdown = nil
            // Closed while counting.
            guard camera.state == .running else { return }
        }
        await takePhoto()
    }

    // MARK: Capture

    /// Takes the photo at full resolution, keeps it in the app and opens it in
    /// the Studio. The look is kept as an edit, not burned in. Adding it to
    /// Photos comes after, so a missing permission can't lose it.
    private func takePhoto() async {
        isBusy = true
        defer { isBusy = false }
        let photo: CapturedPhoto
        do {
            photo = try await camera.capturePhoto()
        } catch {
            message = String(localized: "The photo couldn't be taken. Please try again.")
            return
        }
        Haptics.success()
        flashCapture()
        if await app.openNewPhoto(photo.data, fileExtension: photo.fileExtension, lookID: selectedLookID, source: "camera") {
            camera.stop()
            return
        }
        // No room left in the app's own storage, perhaps. Photos may still take it.
        do {
            try await app.deps.photos.save(photo.data, fileExtension: photo.fileExtension)
            message = String(localized: "Saved to Photos")
        } catch {
            message = String(localized: "The photo couldn't be saved. Free up some space and try again.")
        }
    }

    /// A brief white flash over the preview, like a shutter.
    private func flashCapture() {
        guard !reduceMotion else { return }
        flashOpacity = 0.7
        withAnimation(.easeOut(duration: 0.35)) { flashOpacity = 0 }
    }

    private func startRecording() {
        guard !isRecording else { return }
        guard let file = try? app.deps.files.newCapture(fileExtension: "mov") else {
            message = String(localized: "The video couldn't be saved. Please try again.")
            return
        }
        recording = file
        camera.startRecording(to: file)
        Haptics.apply()
        app.deps.analytics.track(.toolOpened(tool: "camera.record"))
    }

    /// Stops recording and opens the video in the video editor, which keeps it
    /// as a draft. Adding it to Photos comes after.
    private func finishRecording() async {
        guard isRecording, !isBusy, let file = recording else { return }
        isBusy = true
        defer { isBusy = false }
        await camera.stopRecording()
        recording = nil
        // Whatever reached the file counts, even if finishing it went wrong.
        guard await app.openRecording(file) else {
            message = String(localized: "The video couldn't be saved. Please try again.")
            return
        }
        Haptics.success()
        camera.stop()
    }

    // MARK: Denied and failed

    private var deniedState: some View {
        VStack(spacing: Spacing.m) {
            IconView(.camera, size: 40).foregroundColor(AurumColor.accent)
            Text("Camera access is off").aurumText(.title)
            Text("To shoot with a look applied, allow AURUM to use the camera in Settings. Your photos stay on your iPhone.")
                .aurumText(.body, color: AurumColor.textSecondary)
                .multilineTextAlignment(.center)
            Button("Open Settings") {
                if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
            }
            .buttonStyle(GoldButtonStyle(compact: true))
            Button("Not now") { app.closeFlow() }
                .buttonStyle(TextActionButtonStyle())
        }
        .padding(Spacing.xl)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(AurumColor.background.ignoresSafeArea())
    }

    private func failedState(_ reason: String) -> some View {
        VStack(spacing: Spacing.m) {
            Text("The camera couldn't start.").aurumText(.headline)
            Text(Localized.dynamic(reason)).aurumText(.caption, color: AurumColor.textTertiary)
            Button("Close") { app.closeFlow() }
                .buttonStyle(GoldButtonStyle(compact: true))
        }
        .padding(Spacing.xl)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(AurumColor.background.ignoresSafeArea())
    }
}

/// A red dot that pulses while recording. Still with Reduce Motion and in UI tests.
private struct RecordingDot: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var dim = false

    var body: some View {
        Circle().fill(Color.red)
            .frame(width: 8, height: 8)
            .opacity(dim ? 0.35 : 1)
            .onAppear {
                guard !reduceMotion, Motion.loopsEnabled else { return }
                withAnimation(.easeInOut(duration: 0.8).repeatForever(autoreverses: true)) { dim = true }
            }
    }
}

private struct FocusSpot {
    let id = UUID()
    let point: CGPoint
}

/// A thin gold ring where the preview was tapped. It settles onto the spot and
/// fades; with Reduce Motion it only fades.
private struct FocusRing: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var hasLanded = false
    @State private var isGone = false

    var body: some View {
        Circle()
            .stroke(AurumColor.accent, lineWidth: 1.5)
            .frame(width: 68, height: 68)
            .scaleEffect(hasLanded || reduceMotion ? 1 : 1.35)
            .opacity(isGone ? 0 : 1)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
            .task {
                withAnimation(Motion.respectingReduceMotion(Motion.atelier)) { hasLanded = true }
                try? await Task.sleep(nanoseconds: 900_000_000)
                withAnimation(.easeOut(duration: 0.4)) { isGone = true }
            }
    }
}

/// Rule-of-thirds lines over the preview.
struct CameraGrid: View {
    var body: some View {
        GeometryReader { geo in
            Path { path in
                for i in 1...2 {
                    let x = geo.size.width * CGFloat(i) / 3
                    let y = geo.size.height * CGFloat(i) / 3
                    path.move(to: CGPoint(x: x, y: 0))
                    path.addLine(to: CGPoint(x: x, y: geo.size.height))
                    path.move(to: CGPoint(x: 0, y: y))
                    path.addLine(to: CGPoint(x: geo.size.width, y: y))
                }
            }
            .stroke(AurumColor.textPrimary.opacity(0.35), lineWidth: 0.5)
        }
        .accessibilityHidden(true)
    }
}
