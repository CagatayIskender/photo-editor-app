import CoreImage
import SwiftUI
import UIKit
import AurumCore
import AurumRender
import AurumServices

/// Drives the Export sheet. Export is the only place membership is asked for:
/// if the edit uses a member look, the sheet shows it beside the closest free
/// look on the user's own photo and offers both. The edit in the Studio stays
/// as it is either way. Nothing is hidden or pre-ticked.
@MainActor
public final class ExportViewModel: ObservableObject {
    public enum Phase: Equatable {
        case ready
        case rendering
        /// Saved to Photos.
        case saved
        /// Rendered to a file for the share sheet.
        case shareReady(URL)
        case failed(String)
    }

    @Published public var format: RenderEngine.ExportFormat = .jpeg
    @Published public private(set) var phase: Phase = .ready
    @Published public private(set) var entitlement: Entitlement
    @Published public var isPaywallPresented = false
    /// Which version of the edit this export saves.
    @Published public private(set) var version: Version = .original
    /// The photo as a member would save it, and as it would be saved with `alternative`.
    @Published public private(set) var picture: CGImage?
    @Published public private(set) var alternativePicture: CGImage?
    /// The finished print, small, and the same picture as a file for the share sheet.
    @Published public private(set) var savedPicture: CGImage?
    @Published public private(set) var savedFile: URL?
    /// The rest of the roll, once a print is saved whose look can carry over.
    @Published public private(set) var roll: RollModel?

    public enum Version: Equatable, Sendable {
        case original
        /// Each member look swapped for the closest free one, other member items left out.
        case closestFree
        /// Member items left out.
        case withoutPremium
    }

    public let original: EditDocument
    /// The same edit with the closest free look, when a member look is in it.
    public let alternative: FreeAlternative?
    let deps: AppDependencies
    private let touching: PhotoTouching
    /// Told when the edit was saved to the library.
    var onPrinted: ((Date) -> Void)?

    /// `touching` carries over what the Studio has already worked out for this photo.
    public init(document: EditDocument, deps: AppDependencies, entitlement: Entitlement, touching: PhotoTouching? = nil) {
        self.original = document
        self.deps = deps
        self.touching = touching ?? deps.touching(document)
        self.entitlement = entitlement
        self.alternative = entitlement == .free ? ExportGate.freeAlternative(for: document, catalog: deps.catalog) : nil
    }

    /// The document that will actually be exported.
    public var document: EditDocument {
        switch version {
        case .original: return original
        case .closestFree: return alternative?.document ?? original
        case .withoutPremium: return ExportGate.strippingPremium(from: original, catalog: deps.catalog)
        }
    }

    /// Renders the pictures for the gate and the membership page: overlays
    /// included, and the mark on the free one, exactly as they would be saved.
    public func loadPictures() async {
        guard picture == nil, phase != .saved, let source = try? await photo(maxPixelSize: Self.picturePixelSize).image else { return }
        picture = await render(original, source: source, watermark: nil)
        if let alternative { alternativePicture = await render(alternative.document, source: source, watermark: deps.brand.watermarkText) }
    }

    private static let picturePixelSize: CGFloat = 900

    /// The photo with the edit's touches made to it, and the colour space it came in.
    private func photo(maxPixelSize: CGFloat?) async throws -> (image: CIImage, colorSpace: CGColorSpace?) {
        let photo = try await deps.photos.image(for: original.source.localIdentifier, maxPixelSize: maxPixelSize)
        return (try await touching.apply(original.photoTouches, to: photo), photo.colorSpace)
    }

    private func render(_ document: EditDocument, source: CIImage, watermark: String?) async -> CGImage? {
        let options = RenderEngine.ExportOptions(format: .jpeg, maxPixelSize: Int(Self.picturePixelSize), watermark: watermark)
        guard let data = try? await deps.engine.export(document, source: source, options: options) else { return nil }
        return UIImage(data: data)?.cgImage
    }

    public var decision: ExportDecision {
        ExportGate.decision(for: document, entitlement: entitlement, catalog: deps.catalog)
    }

    public var premiumItems: [PremiumItem] {
        ExportGate.premiumItems(in: original, catalog: deps.catalog)
    }

    /// Render settings for a decision. Pure, so tests can check the rules.
    nonisolated static func options(for decision: ExportDecision, format: RenderEngine.ExportFormat, watermarkText: String) -> RenderEngine.ExportOptions? {
        guard case .allowed(let watermark, let maxPixelSize) = decision else { return nil }
        return RenderEngine.ExportOptions(format: format, maxPixelSize: maxPixelSize, watermark: watermark ? watermarkText : nil)
    }

    /// One line under the buttons that says exactly what the user will get.
    public var summary: String {
        switch decision {
        case .requiresMembership(let items):
            return items.count == 1 ? String(localized: "1 member item in this edit") : String(localized: "\(items.count) member items in this edit")
        case .allowed(let watermark, let maxPixelSize):
            if watermark, let maxPixelSize {
                return String(localized: "Free export: up to \(maxPixelSize) px with a small \(deps.brand.watermarkText) mark")
            }
            return String(localized: "Full resolution, no watermark")
        }
    }

    /// Switches to the version anyone can save: with the closest free look
    /// when there is one, otherwise without the member items.
    public func chooseFreeVersion() {
        version = alternative == nil ? .withoutPremium : .closestFree
        deps.analytics.track(.exportedWithoutPremium)
    }

    /// The free way out, in one tap.
    public func saveFreeVersion() async {
        isPaywallPresented = false
        chooseFreeVersion()
        await export(toPhotos: true)
    }

    public func showPaywall() {
        isPaywallPresented = true
        deps.analytics.track(.paywallViewed(trigger: "export"))
    }

    public func membershipChanged(to entitlement: Entitlement) {
        self.entitlement = entitlement
        if entitlement == .member, phase == .ready { version = .original }
    }

    /// Renders the export and either saves it to Photos or prepares it for sharing.
    public func export(toPhotos: Bool) async {
        guard let options = Self.options(for: decision, format: format, watermarkText: deps.brand.watermarkText) else {
            showPaywall()
            return
        }
        guard phase != .rendering else { return }
        phase = .rendering
        deps.analytics.track(.exportStarted(format: format.rawValue))
        let started = Date()
        do {
            // Load only the pixels needed: the free cap avoids decoding a 48 MP original.
            let longestNeeded = options.maxPixelSize.map { CGFloat($0) * 1.5 }
            let source = try await photo(maxPixelSize: longestNeeded)
            let data = try await deps.engine.export(document, source: source.image, options: options, colorSpace: source.colorSpace)
            if toPhotos {
                let asset = try await deps.photos.save(data, fileExtension: format.fileExtension)
                let print = await deps.prints.record(documentID: original.id, lookID: document.lookApplications.last?.lookID, assetID: asset, picture: data)
                onPrinted?(print?.record.createdAt ?? Date())
                savedPicture = print?.thumbnail
                savedFile = Self.shareFile(data, id: document.id, format: format, appName: deps.brand.appName)
                if Roll.canContinue(document) {
                    roll = RollModel(document: document, format: format, deps: deps, entitlement: { [weak self] in self?.entitlement ?? .free })
                }
                phase = .saved
                deps.analytics.track(.shared(destination: "photos"))
            } else {
                guard let url = Self.shareFile(data, id: document.id, format: format, appName: deps.brand.appName) else { throw CocoaError(.fileWriteUnknown) }
                phase = .shareReady(url)
            }
            deps.analytics.track(.exportCompleted(format: format.rawValue, watermark: options.watermark != nil, seconds: Date().timeIntervalSince(started)))
        } catch PhotoLibraryError.notAuthorized {
            phase = .failed(String(localized: "AURUM needs permission to add photos. You can allow it in Settings."))
        } catch {
            phase = .failed(String(localized: "The export didn't finish. Please try again."))
        }
    }

    /// Writes a finished picture where the share sheet can read it.
    static func shareFile(_ data: Data, id: UUID, format: RenderEngine.ExportFormat, appName: String) -> URL? {
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("\(appName)-\(id.uuidString.prefix(8))")
            .appendingPathExtension(format.fileExtension)
        do {
            try data.write(to: url, options: .atomic)
            return url
        } catch {
            return nil
        }
    }

    public func reset() {
        version = .original
        phase = .ready
    }
}
