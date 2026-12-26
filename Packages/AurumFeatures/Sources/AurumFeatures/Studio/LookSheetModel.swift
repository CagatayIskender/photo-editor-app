import CoreImage
import SwiftUI
import AurumCore
import AurumRender

/// One photo on the contact sheet: which six looks it is shown in and their
/// pictures. Knows nothing about the Studio, so any screen can offer the six
/// frames for a photo.
@MainActor
public final class LookSheetModel: ObservableObject {
    /// The six looks on the sheet, in order; empty while they are being chosen.
    @Published public private(set) var looks: [LookRecipe] = []
    /// The untouched photo at frame size.
    @Published public private(set) var original: CGImage?
    @Published private var frames: [String: CGImage] = [:]
    @Published private var prints: [String: CGImage] = [:]
    /// Width over height.
    public let aspect: CGFloat

    private let photo: CIImage
    private let engine: RenderEngine
    private let catalog: LookCatalog
    private let taste: [String]
    private let seed: Int
    private var shown: Set<String> = []
    private var dealing: Task<Void, Never>?
    private var printing: Task<Void, Never>?

    /// Longest side of a frame on the sheet, in pixels.
    static let framePixelSize: CGFloat = 640

    /// - Parameters:
    ///   - taste: Collection ids the person likes, favourite first.
    ///   - seed: Varies the surprises from photo to photo; the same photo gets the same sheet.
    public init(photo: CIImage, engine: RenderEngine, catalog: LookCatalog, taste: [String], seed: Int) {
        self.photo = photo
        self.engine = engine
        self.catalog = catalog
        self.taste = taste
        self.seed = seed
        aspect = photo.extent.height > 0 ? photo.extent.width / photo.extent.height : 0.8
    }

    deinit {
        dealing?.cancel()
        printing?.cancel()
    }

    /// The photo in a look, at frame size, once developed.
    public func frame(_ lookID: String) -> CGImage? { frames[lookID] }
    /// The photo in a look at preview size once enlarged; the frame until then.
    public func print(_ lookID: String) -> CGImage? { prints[lookID] ?? frames[lookID] }

    /// Deals the next six looks.
    @discardableResult
    public func deal() -> Task<Void, Never> {
        dealing?.cancel()
        printing?.cancel()
        looks = []
        let task = Task { [weak self, engine, photo, taste, seed, shown] in
            let small = RenderEngine.proxy(of: photo, maxPixelSize: Self.framePixelSize)
            if self?.original == nil {
                let picture = await engine.picture(of: small)
                self?.original = picture
            }
            let picks = await engine.pickLooks(for: small, taste: taste, seed: seed, shown: shown)
            guard !Task.isCancelled, let chosen = self?.take(picks) else { return }
            for look in chosen {
                guard !Task.isCancelled else { return }
                let picture = await engine.sheetPicture(lookID: look.id, proxy: small)
                self?.frames[look.id] = picture
            }
        }
        dealing = task
        return task
    }

    private func take(_ picks: [LookPicks.Pick]) -> [LookRecipe] {
        // Starting over once every look has been offered.
        shown = shown.count + picks.count > catalog.looks.count ? [] : shown.union(picks.map(\.lookID))
        looks = picks.compactMap { catalog.look(id: $0.lookID) }
        return looks
    }

    /// Renders a look at preview size, for the enlarged frame.
    public func enlarge(_ lookID: String) {
        guard prints[lookID] == nil else { return }
        printing?.cancel()
        printing = Task { [weak self, engine, photo] in
            guard let picture = await engine.sheetPicture(lookID: lookID, proxy: photo), !Task.isCancelled, let self else { return }
            // Two are enough: the one in hand and the one just left.
            if self.prints.count >= 2, let old = self.prints.keys.first { self.prints[old] = nil }
            self.prints[lookID] = picture
        }
    }
}
