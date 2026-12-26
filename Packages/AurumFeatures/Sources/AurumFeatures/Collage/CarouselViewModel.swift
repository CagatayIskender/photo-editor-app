import CoreImage
import SwiftUI
import AurumCore
import AurumRender
import AurumServices

/// Panels a carousel can have.
let carouselPanelRange = 2...10

/// Drives the carousel splitter: one wide photo cut into 2–10 panels that
/// line up seamlessly when swiped, exported to Photos in order.
@MainActor
public final class CarouselViewModel: ObservableObject {
    public enum Phase: Equatable {
        case empty
        case loading
        case ready
        case exporting(done: Int, total: Int)
        case saved(Int)
        case failed(String)
    }

    /// Panel shapes offered: the common feed shapes.
    public static let aspects: [AspectPreset] = [.portrait, .square, .landscape]
    public static let countRange = carouselPanelRange

    @Published public private(set) var photo: PickedMedia?
    /// The photo at screen size; the panels are drawn from it.
    @Published public private(set) var preview: CGImage?
    @Published public private(set) var count: Int
    @Published public private(set) var aspect: AspectPreset
    /// Where the cut lies on the photo's free side: 0 left or top, 1 right or bottom.
    @Published public private(set) var position: Double
    @Published public private(set) var phase: Phase = .empty

    let deps: AppDependencies
    let currentEntitlement: () -> Entitlement
    /// The draft this is kept as.
    let id: UUID
    let keeper: AtelierKeeper
    /// Called when a save to the library is listed among the prints.
    var onPrinted: () -> Void = {}

    static let previewPixelSize: CGFloat = 1600
    /// Longest side of each exported panel for members.
    static let memberPanelSide: CGFloat = 2160

    /// `cut` and `opened` take a carousel up again as it was left.
    public init(deps: AppDependencies, entitlement: @escaping () -> Entitlement, cut: CarouselCut? = nil, opened: AtelierDraft? = nil) {
        self.deps = deps
        self.currentEntitlement = entitlement
        photo = cut.map { PickedMedia($0.source) }
        count = cut.map { Self.clampCount($0.count) } ?? 3
        aspect = cut?.aspect ?? .portrait
        position = cut?.position ?? 0.5
        keeper = AtelierKeeper(deps: deps, opened: opened)
        id = keeper.id
        keeper.work = { [weak self] in
            guard let self, let photo = self.photo else { return nil }
            return .carousel(CarouselCut(source: photo.source, count: self.count, aspect: self.aspect, position: self.position))
        }
        if let photo {
            phase = .loading
            Task { await load(photo) }
        }
    }

    public var entitlement: Entitlement { currentEntitlement() }

    public nonisolated static func clampCount(_ value: Int) -> Int {
        min(max(value, carouselPanelRange.lowerBound), carouselPanelRange.upperBound)
    }

    public var panelAspect: Double { aspect.ratio ?? 1 }

    /// Sets the number of panels, kept within `countRange`.
    public func setCount(_ value: Int) {
        let clamped = Self.clampCount(value)
        guard clamped != count else { return }
        count = clamped
        changed()
    }

    public func setAspect(_ value: AspectPreset) {
        guard value != aspect else { return }
        aspect = value
        changed()
    }

    /// Slides the cut along the photo's free side. `endSliding` keeps it.
    public func slide(to value: Double) {
        position = (0.0...1.0).clamp(value)
        changed(isMoving: true)
    }

    public func endSliding() { keeper.keep() }

    private func changed(isMoving: Bool = false) {
        switch phase {
        case .saved, .failed: if preview != nil { phase = .ready }
        default: break
        }
        if isMoving { keeper.keepAtRest() } else { keeper.keep() }
    }

    /// Panels as normalised rects of the photo.
    public var panelRects: [NormalizedRect] {
        guard let preview else { return [] }
        return Carousel.panels(for: Double(preview.width) / Double(preview.height), count: count, panelAspect: panelAspect, position: position)
    }

    public var canExport: Bool {
        switch phase {
        case .ready, .saved, .failed: return preview != nil
        default: return false
        }
    }

    // MARK: Photo

    public func setPhoto(_ picked: [PickedMedia]) async {
        guard let first = AtelierSupport.photosOnly(picked).first else { return }
        photo = first
        position = 0.5
        keeper.keep()
        await load(first)
    }

    private func load(_ item: PickedMedia) async {
        phase = .loading
        preview = nil
        var image: CGImage?
        if let photo = try? await deps.photos.image(for: item.id, maxPixelSize: Self.previewPixelSize) {
            image = await deps.engine.cgImage(photo)
        }
        // Another photo may have been picked meanwhile.
        guard photo?.id == item.id else { return }
        preview = image
        phase = image == nil ? .failed(String(localized: "This photo couldn't be opened.")) : .ready
    }

    // MARK: Export

    /// Free exports follow the photo rules (panels up to 2048 px); the small
    /// mark goes on the last panel only, so the swipe stays clean.
    public func export() async {
        guard let photo else { return }
        let isFree = entitlement == .free
        let panelSide = isFree ? CGFloat(ExportGate.freeMaxPixelSize) : Self.memberPanelSide
        let total = count
        phase = .exporting(done: 0, total: total)
        // What is printed is kept first, so the print is never older than the work.
        keeper.keep()
        let panelAspect = self.panelAspect, position = self.position
        deps.analytics.track(.exportStarted(format: "jpeg"))
        let started = Date()
        do {
            // Enough pixels for every panel at full panel size, within reason.
            let needed = min(panelSide * CGFloat(max(total, 1)) * 1.1, 12_000)
            let image = try await deps.photos.image(for: photo.id, maxPixelSize: needed)
            let cuts = CarouselRenderer.panels(image, count: total, panelAspect: panelAspect, position: position)
            var firstPanel: (data: Data, asset: String?)?
            for (index, panel) in cuts.enumerated() {
                var scaled = RenderEngine.proxy(of: panel, maxPixelSize: panelSide)
                scaled = scaled.transformed(by: CGAffineTransform(translationX: -scaled.extent.minX, y: -scaled.extent.minY))
                let mark = isFree && index == cuts.count - 1 ? deps.brand.watermarkText : nil
                let data = try await deps.engine.encode(scaled, watermark: mark)
                let asset = try await deps.photos.save(data, fileExtension: "jpg")
                if index == 0 { firstPanel = (data, asset) }
                phase = .exporting(done: index + 1, total: total)
            }
            // One print for the whole carousel, shown by its first panel.
            if let firstPanel { await deps.prints.record(kind: PrintRecord.carousel, documentID: keeper.id, assetID: firstPanel.asset, createdAt: started, picture: firstPanel.data) }
            onPrinted()
            phase = .saved(cuts.count)
            deps.analytics.track(.exportCompleted(format: "jpeg", watermark: isFree, seconds: Date().timeIntervalSince(started)))
        } catch {
            phase = .failed(AtelierSupport.saveFailureMessage(error))
        }
    }
}
