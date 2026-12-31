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

    /// The photo exactly as Save will write it, before its finish: with the mark when the save is free.
    @Published public private(set) var proof: CGImage?
    /// What the photo is printed on. It starts where the last save ended.
    @Published public var finish: PrintFinish { didSet { deps.preferences.printFinish = finish } }
    @Published public var hasDate: Bool { didSet { deps.preferences.stampsDate = hasDate } }
    /// The day the photo was taken, and false until the photo has been asked for it.
    @Published public private(set) var day: CalendarDay?
    @Published public private(set) var knowsDay = false
    /// Where the photo is in `savedPicture`, when it has paper or film around it.
    @Published public private(set) var savedWindow: NormalizedRect?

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
    var onPrinted: (@MainActor (Date) async -> Void)?

    /// `touching` carries over what the Studio has already worked out for this photo.
    public init(document: EditDocument, deps: AppDependencies, entitlement: Entitlement, touching: PhotoTouching? = nil) {
        self.original = document
        self.deps = deps
        self.finish = deps.preferences.printFinish
        self.hasDate = deps.preferences.stampsDate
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
        guard picture == nil, phase != .saved, let source = try? await photo(maxPixelSize: Self.picturePixelSize, forPreview: true).image else { return }
        picture = await render(original, source: source, watermark: nil)
        if let alternative { alternativePicture = await render(alternative.document, source: source, watermark: deps.brand.watermarkText) }
    }

    private static let picturePixelSize: CGFloat = 900

    public var isMarked: Bool {
        if case .allowed(true, _) = decision { return true }
        return false
    }

    /// Renders what the sheet shows, as it would be saved now, and reads the photo's date.
    public func loadProof() async {
        await readDay()
        guard case .allowed = decision, let source = try? await photo(maxPixelSize: Self.picturePixelSize, forPreview: true).image else { return }
        proof = await render(document, source: source, watermark: isMarked ? deps.brand.watermarkText : nil)
    }

    func readDay() async {
        guard !knowsDay else { return }
        day = await deps.photos.dayTaken(for: original.source.localIdentifier)
        knowsDay = true
    }

    nonisolated static func finishing(_ document: EditDocument, finish: PrintFinish, day: CalendarDay?, number: Int, catalog: LookCatalog) -> Finishing {
        let look = document.lookApplications.last.flatMap { catalog.look(id: $0.lookID) }
        return Finishing(finish: finish, stamp: day.map(DateStamp.local), frame: FilmFrame(number: number, name: look?.name))
    }

    /// `photo`, a small picture of `document`, in a finish: the same drawing as the saved file.
    func finished(_ photo: CGImage, of document: EditDocument, finish: PrintFinish, isMarked: Bool) async -> FinishProof? {
        let finishing = Self.finishing(document, finish: finish, day: hasDate ? day : nil, number: 1, catalog: deps.catalog)
        return await Task.detached(priority: .userInitiated) {
            FinishPainter.picture(photo, finishing: finishing, isMarked: isMarked).map { FinishProof(finish: finish, picture: $0.image, window: $0.window) }
        }.value
    }

    /// The photo with the edit's touches made to it, and the colour space it came in.
    private func photo(maxPixelSize: CGFloat?, forPreview: Bool = false) async throws -> (image: CIImage, colorSpace: CGColorSpace?) {
        let photo = try await deps.photos.image(for: original.source.localIdentifier, maxPixelSize: maxPixelSize)
        return (try await touching.apply(original.photoTouches, to: photo, forPreview: forPreview), photo.colorSpace)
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
        guard var options = Self.options(for: decision, format: format, watermarkText: deps.brand.watermarkText) else {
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
            await readDay()
            options.finishing = Self.finishing(document, finish: finish, day: hasDate ? day : nil, number: 1, catalog: deps.catalog)
            let (data, window) = try await deps.engine.exportPrint(document, source: source.image, options: options, colorSpace: source.colorSpace)
            if toPhotos {
                let asset = try await deps.photos.save(data, fileExtension: format.fileExtension)
                // The edit must be on disk before the print can point to it.
                let printedAt = Date(timeIntervalSince1970: Date().timeIntervalSince1970.rounded(.down))
                await onPrinted?(printedAt)
                let print = await deps.prints.record(documentID: original.id, lookID: document.lookApplications.last?.lookID, assetID: asset, window: window, createdAt: printedAt, picture: data)
                savedPicture = print?.thumbnail
                savedWindow = window
                savedFile = Self.shareFile(data, id: document.id, format: format, appName: deps.brand.appName)
                if Roll.canContinue(document) || !options.finishing.isPlain {
                    roll = RollModel(document: document, format: format, finish: finish, hasDate: hasDate, deps: deps, entitlement: { [weak self] in self?.entitlement ?? .free })
                }
                phase = .saved
                deps.analytics.track(.shared(destination: "photos"))
            } else {
                guard let url = Self.shareFile(data, id: document.id, format: format, appName: deps.brand.appName) else { throw CocoaError(.fileWriteUnknown) }
                phase = .shareReady(url)
            }
            deps.analytics.track(.exportCompleted(format: format.rawValue, watermark: options.watermark != nil, seconds: Date().timeIntervalSince(started)))
        } catch PhotoTouching.BackgroundError.unavailable {
            phase = .failed(String(localized: "The background photo is no longer available. Choose another one."))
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
