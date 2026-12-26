import Foundation
import SwiftUI
import AurumCore
import AurumRender
import AurumServices

/// Drives the video Export sheet, with the same honest rules as photo
/// export: everything can be previewed, and membership is asked for only
/// here, naming exactly which member items the video uses.
@MainActor
public final class VideoExportViewModel: ObservableObject {
    public enum Phase: Equatable {
        case ready
        /// Rendering, with progress 0...1.
        case rendering(Double)
        /// Going into Photos, which can't be stopped halfway.
        case saving
        case saved
        case shareReady(URL)
        case failed(String)
    }

    @Published public private(set) var phase: Phase = .ready
    @Published public private(set) var entitlement: Entitlement
    @Published public var isPaywallPresented = false
    @Published public private(set) var withoutPremium = false
    /// The export was asked to stop and is winding down.
    @Published public private(set) var isCancelling = false
    /// The last export was stopped, so nothing was saved.
    @Published public private(set) var wasCancelled = false
    private var exporting: Task<Void, Never>?

    public let original: VideoProject
    let deps: AppDependencies
    let media: VideoMediaSource

    public init(project: VideoProject, deps: AppDependencies, media: VideoMediaSource, entitlement: Entitlement) {
        self.original = project
        self.deps = deps
        self.media = media
        self.entitlement = entitlement
    }

    /// The project that will actually be exported.
    public var project: VideoProject {
        withoutPremium ? Self.strippingPremium(from: original, catalog: deps.catalog, bookends: deps.content.bookends) : original
    }

    public var decision: VideoExportDecision {
        var decision = ExportGate.videoDecision(for: project, entitlement: entitlement, catalog: deps.catalog, templates: deps.content.templates)
        if entitlement == .free {
            for item in Self.premiumBookends(in: project, bookends: deps.content.bookends) where !decision.premiumItems.contains(item) {
                decision.premiumItems.append(item)
            }
        }
        return decision
    }

    /// Member items in the edit as made, before any are left out.
    public var premiumItems: [PremiumItem] {
        ExportGate.premiumItems(in: original, catalog: deps.catalog, templates: deps.content.templates)
            + Self.premiumBookends(in: original, bookends: deps.content.bookends)
    }

    /// A member template is the edit itself, so it can't be left out.
    public var canExportWithoutPremium: Bool {
        !premiumItems.contains { if case .template = $0 { return !$0.isBookend } else { return false } }
    }

    /// Member intro and outro styles. `ExportGate` doesn't list bookends, so
    /// they are reported here, as a named item, under the template case.
    nonisolated static func premiumBookends(in project: VideoProject, bookends: [BookendPreset]) -> [PremiumItem] {
        [project.intro, project.outro].compactMap { effect -> PremiumItem? in
            guard let effect, let preset = bookends.first(where: { $0.id == effect.presetID }), preset.tier == .member else { return nil }
            return .template(id: PremiumItem.bookendPrefix + preset.id, name: preset.name)
        }
    }

    /// The same video with every member look, effect, sticker and bookend removed.
    nonisolated static func strippingPremium(from project: VideoProject, catalog: LookCatalog, bookends: [BookendPreset]) -> VideoProject {
        var p = project
        p.operations.removeAll { op in
            if case .look(let l) = op.kind { return catalog.look(id: l.lookID)?.tier == .member }
            return false
        }
        p.effects.removeAll { $0.tier == .member }
        p.layers.removeAll { layer in
            if case .sticker(let s) = layer.overlay.content { return s.tier == .member }
            return false
        }
        func isMember(_ effect: BookendEffect?) -> Bool {
            guard let effect else { return false }
            return bookends.first { $0.id == effect.presetID }?.tier == .member
        }
        if isMember(p.intro) { p.intro = nil }
        if isMember(p.outro) { p.outro = nil }
        return p
    }

    public var summary: String {
        let d = decision
        if d.requiresMembership {
            return d.premiumItems.count == 1 ? String(localized: "1 member item in this video") : String(localized: "\(d.premiumItems.count) member items in this video")
        }
        if d.watermark {
            return String(localized: "Free export: up to \(d.maxPixelSize) px with a small \(deps.brand.watermarkText) mark")
        }
        return String(localized: "Up to 4K, no watermark")
    }

    public func exportWithoutPremium() {
        withoutPremium = true
        deps.analytics.track(.exportedWithoutPremium)
    }

    public func showPaywall() {
        isPaywallPresented = true
        deps.analytics.track(.paywallViewed(trigger: "video_export"))
    }

    public func membershipChanged(to entitlement: Entitlement) {
        self.entitlement = entitlement
        if entitlement == .member { withoutPremium = false }
    }

    public var progress: Double {
        if case .rendering(let p) = phase { return p }
        return 0
    }

    /// True while the sheet has to stay up.
    public var isBusy: Bool {
        switch phase {
        case .rendering, .saving: return true
        default: return false
        }
    }

    /// Starts an export that `cancelExport` can stop.
    public func startExport(toPhotos: Bool) {
        guard exporting == nil else { return }
        exporting = Task { [weak self] in
            await self?.export(toPhotos: toPhotos)
            self?.exporting = nil
        }
    }

    /// Stops the rendering. What was written of the movie is deleted.
    public func cancelExport() {
        guard case .rendering = phase, let exporting else { return }
        isCancelling = true
        exporting.cancel()
    }

    /// Renders the movie, then saves it to Photos or prepares it for sharing.
    public func export(toPhotos: Bool) async {
        let d = decision
        guard !d.requiresMembership else {
            showPaywall()
            return
        }
        phase = .rendering(0)
        wasCancelled = false
        defer { isCancelling = false }
        deps.analytics.track(.exportStarted(format: "mp4"))
        let started = Date()
        do {
            let watermark = d.watermark ? deps.brand.watermarkText : nil
            let built = try await VideoCompositionBuilder.build(project, media: media, catalog: deps.catalog, maxPixelSize: d.maxPixelSize, frameRate: 30, watermark: watermark)
            try Task.checkCancellation()
            let url = FileManager.default.temporaryDirectory
                .appendingPathComponent("\(deps.brand.appName)-\(original.id.uuidString.prefix(8))")
                .appendingPathExtension("mp4")
            try await VideoExporter.export(built, to: url) { [weak self] value in
                guard let self, case .rendering = self.phase else { return }
                self.phase = .rendering(min(max(value, 0), 1))
            }
            if toPhotos {
                phase = .saving
                let asset = try await deps.photos.saveVideo(at: url)
                await recordPrint(assetID: asset)
                phase = .saved
                deps.analytics.track(.shared(destination: "photos"))
            } else {
                phase = .shareReady(url)
            }
            deps.analytics.track(.exportCompleted(format: "mp4", watermark: watermark != nil, seconds: Date().timeIntervalSince(started)))
        } catch PhotoLibraryError.notAuthorized {
            phase = .failed(String(localized: "AURUM needs permission to add videos. You can allow it in Settings."))
        } catch {
            guard !Task.isCancelled else {
                phase = .ready
                wasCancelled = true
                return
            }
            phase = .failed(String(localized: "The export didn't finish. Please try again."))
        }
    }

    /// Lists the finished video among the prints, so its edit no longer waits to be finished.
    private func recordPrint(assetID: String?) async {
        // Pictured at the video's own shape; the store keeps a small copy.
        guard let poster = try? await VideoPoster.render(project, media: media, engine: deps.engine, maxPixelSize: Int(StudioViewModel.draftPixelSize)),
              let jpeg = StudioViewModel.jpegThumbnail(of: poster) else { return }
        await deps.prints.record(kind: PrintRecord.video, documentID: original.id, lookID: project.lookID, assetID: assetID, picture: jpeg)
    }

    public func reset() {
        phase = .ready
    }
}

extension PremiumItem {
    /// Bookends travel as `.template` items with this ID prefix.
    static let bookendPrefix = "bookend."

    var isBookend: Bool {
        if case .template(let id, _) = self { return id.hasPrefix(Self.bookendPrefix) }
        return false
    }
}
