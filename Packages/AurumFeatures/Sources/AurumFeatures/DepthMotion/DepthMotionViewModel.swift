import CoreImage
import SwiftUI
import AurumCore
import AurumRender
import AurumServices

extension DepthMotionPreset {
    /// Dolly and Float are free; Orbit and Swing are members' moves. As with
    /// every member item, they can be previewed freely and membership is asked
    /// for only at export.
    public var tier: Tier {
        switch self {
        case .dolly, .float: return .free
        case .orbit, .swing: return .member
        }
    }

    public var title: String {
        switch self {
        case .orbit: return String(localized: "Orbit")
        case .dolly: return String(localized: "Dolly")
        case .swing: return String(localized: "Swing")
        case .float: return String(localized: "Float")
        }
    }
}

/// Drives 3D Motion: one photo, a camera move and its intensity, a live
/// looping preview, and export as a video to Photos.
@MainActor
public final class DepthMotionViewModel: ObservableObject {
    public enum Phase: Equatable {
        case empty
        case loading
        case ready
        case exporting(Double)
        case saved
        case failed(String)
    }

    @Published public private(set) var photo: PickedMedia?
    @Published public private(set) var preset: DepthMotionPreset
    @Published public private(set) var intensity: Double
    @Published public private(set) var frame: CGImage?
    @Published public private(set) var phase: Phase = .empty
    @Published public private(set) var usesRealDepth = false
    @Published public var isPaywallPresented = false

    let deps: AppDependencies
    let currentEntitlement: () -> Entitlement
    let previewer = DepthMotionPreviewer()
    /// The draft this is kept as.
    let id: UUID
    let keeper: AtelierKeeper
    /// Called when a save to the library is listed among the prints.
    var onPrinted: () -> Void = {}
    private var disparity: CIImage?

    /// Preview proxy size, loop length and export size.
    static let previewPixelSize: CGFloat = 900
    static let duration: Seconds = DepthMotion.defaultDuration
    static let exportLongestSide: CGFloat = 1920

    /// `scene` and `opened` take a move up again as it was left.
    public init(deps: AppDependencies, entitlement: @escaping () -> Entitlement, scene: DepthScene? = nil, opened: AtelierDraft? = nil) {
        self.deps = deps
        self.currentEntitlement = entitlement
        photo = scene.map { PickedMedia($0.source) }
        preset = scene?.preset ?? .dolly
        intensity = scene?.intensity ?? 0.6
        keeper = AtelierKeeper(deps: deps, opened: opened)
        id = keeper.id
        keeper.work = { [weak self] in
            guard let self, let photo = self.photo else { return nil }
            return .depthMotion(DepthScene(source: photo.source, preset: self.preset, intensity: self.intensity))
        }
        if let photo {
            phase = .loading
            Task { await load(photo) }
        }
    }

    // MARK: The move

    public func choosePreset(_ value: DepthMotionPreset) {
        guard value != preset else { return }
        preset = value
        endPhase()
        keeper.keep()
    }

    /// Turns the depth. `endTurning` keeps it.
    public func turnIntensity(_ value: Double) {
        intensity = (0.0...1.0).clamp(value)
        endPhase()
        keeper.keepAtRest()
    }

    public func endTurning() { keeper.keep() }

    /// Puts away what the status line said about the last save.
    private func endPhase() {
        switch phase {
        case .saved: phase = .ready
        case .failed: if frame != nil { phase = .ready }
        default: break
        }
    }

    public var isExporting: Bool {
        if case .exporting = phase { return true }
        return false
    }

    public var canExport: Bool {
        switch phase {
        case .ready, .saved, .failed: return frame != nil
        default: return false
        }
    }

    public var entitlement: Entitlement { currentEntitlement() }

    public var motion: DepthMotion { DepthMotion(preset: preset, intensity: intensity) }

    /// True when exporting the chosen move needs membership.
    public var requiresMembership: Bool {
        Self.requiresMembership(preset: preset, entitlement: entitlement)
    }

    public nonisolated static func requiresMembership(preset: DepthMotionPreset, entitlement: Entitlement) -> Bool {
        preset.tier == .member && entitlement == .free
    }

    // MARK: Loading

    public func setPhoto(_ picked: [PickedMedia]) async {
        guard let first = AtelierSupport.photosOnly(picked).first else { return }
        photo = first
        keeper.keep()
        await load(first)
    }

    private func load(_ item: PickedMedia) async {
        phase = .loading
        frame = nil
        do {
            let image = try await deps.photos.image(for: item.id, maxPixelSize: Self.previewPixelSize)
            disparity = await Self.embeddedDisparity(for: item.id, photos: deps.photos)
            // Another photo may have been picked meanwhile.
            guard photo?.id == item.id else { return }
            usesRealDepth = await previewer.prepare(image: image, disparity: disparity)
            frame = await previewer.frame(motion: motion, at: 0, duration: Self.duration)
            guard photo?.id == item.id else { return }
            phase = .ready
        } catch {
            guard photo?.id == item.id else { return }
            phase = .failed(String(localized: "This photo couldn't be opened."))
        }
    }

    /// Portrait-mode depth, when the library can give the original file.
    static func embeddedDisparity(for id: String, photos: PhotoLibraryService) async -> CIImage? {
        guard let live = photos as? LivePhotoLibrary, let data = try? await live.originalData(for: id) else { return nil }
        return DepthEstimator.embeddedDisparity(in: data)
    }

    // MARK: Preview

    /// Renders the loop until cancelled. With Reduce Motion, renders one
    /// still frame that shows the depth without moving.
    public func runPreview(reduceMotion: Bool) async {
        guard phase == .ready || phase == .saved else { return }
        if reduceMotion {
            frame = await previewer.frame(motion: motion, at: Self.duration / 4, duration: Self.duration)
            return
        }
        let start = Date()
        while !Task.isCancelled {
            let t = Date().timeIntervalSince(start)
            if let next = await previewer.frame(motion: motion, at: t, duration: Self.duration) { frame = next }
            try? await Task.sleep(nanoseconds: 33_000_000)
        }
    }

    // MARK: Export

    public func export() async {
        guard let photo else { return }
        if requiresMembership {
            isPaywallPresented = true
            deps.analytics.track(.paywallViewed(trigger: "depthMotion"))
            return
        }
        phase = .exporting(0)
        // What is printed is kept first, so the print is never older than the work.
        keeper.keep()
        let motion = self.motion
        deps.analytics.track(.exportStarted(format: "mp4"))
        let started = Date()
        let watermark = entitlement == .free ? deps.brand.watermarkText : nil
        do {
            let image = try await deps.photos.image(for: photo.id, maxPixelSize: Self.exportLongestSide)
            guard let depth = await previewer.depth else { throw DepthMotionExporter.ExportError.noPixelBuffer }
            let size = Self.exportSize(for: image.extent.size, longestSide: Self.exportLongestSide)
            let overlay = OverlayRasterizer.render([], canvasSize: size, watermark: watermark)
            let url = AtelierSupport.movieURL(prefix: "\(deps.brand.appName)-3D")
            try await DepthMotionExporter.export(image: image, depth: depth, motion: motion, duration: Self.duration, size: size, overlay: overlay, to: url) { [weak self] value in
                Task { @MainActor in
                    guard let self, case .exporting = self.phase else { return }
                    self.phase = .exporting(value)
                }
            }
            let asset = try await deps.photos.saveVideo(at: url)
            try? FileManager.default.removeItem(at: url)
            await recordPrint(of: motion, assetID: asset, at: started)
            phase = .saved
            deps.analytics.track(.exportCompleted(format: "mp4", watermark: watermark != nil, seconds: Date().timeIntervalSince(started)))
        } catch PhotoLibraryError.notAuthorized {
            phase = .failed(String(localized: "AURUM needs permission to add videos. You can allow it in Settings."))
        } catch {
            phase = .failed(String(localized: "The export didn't finish. Please try again."))
        }
    }

    /// Lists the video among the prints, shown by a still from the middle of the move.
    private func recordPrint(of motion: DepthMotion, assetID: String?, at date: Date) async {
        guard let still = await previewer.frame(motion: motion, at: Self.duration / 4, duration: Self.duration),
              let jpeg = StudioViewModel.jpegThumbnail(of: still) else { return }
        await deps.prints.record(kind: PrintRecord.video, documentID: keeper.id, assetID: assetID, createdAt: date, picture: jpeg)
        onPrinted()
    }

    /// The photo's shape at `exportLongestSide`, in even pixels.
    nonisolated static func exportSize(for size: CGSize, longestSide: CGFloat = 1920) -> CGSize {
        guard size.width > 0, size.height > 0 else { return CGSize(width: 1080, height: 1350) }
        let scale = min(1, longestSide / max(size.width, size.height))
        func even(_ v: CGFloat) -> CGFloat { max(2, (v * scale / 2).rounded(.down) * 2) }
        return CGSize(width: even(size.width), height: even(size.height))
    }

    /// Switches to a free move, for the paywall's alternative.
    public func useFreeMove() {
        choosePreset(.dolly)
        isPaywallPresented = false
    }
}
