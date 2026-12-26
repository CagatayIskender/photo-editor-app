import CoreImage
import SwiftUI
import AurumCore
import AurumDesign
import AurumRender

/// Small pictures of one frame in every look, for the look tiles of the video
/// editor and the camera. Each is made when its tile comes into view.
@MainActor
final class LookPictures: ObservableObject {
    /// The frame without a look.
    @Published private(set) var original: CGImage?
    @Published private var pictures: [String: CGImage] = [:]
    /// Which frame the pictures show, or nil before there is one.
    @Published private(set) var key: String?

    /// Longest side of a picture, in pixels: a tile is 78 pt high.
    nonisolated static let pixelSize = 320

    private let engine: RenderEngine
    private let intensity: Double
    private var frame: CIImage?

    init(engine: RenderEngine, intensity: Double) {
        self.engine = engine
        self.intensity = intensity
    }

    subscript(_ lookID: String) -> CGImage? { pictures[lookID] }

    /// Changes the frame. The old pictures are dropped, and the tiles in view ask again.
    func show(_ frame: CIImage, key: String) async {
        let small = RenderEngine.proxy(of: frame, maxPixelSize: CGFloat(Self.pixelSize))
        self.frame = small
        pictures = [:]
        self.key = key
        let plain = await engine.picture(of: small)
        if self.key == key { original = plain }
    }

    func make(_ lookID: String) async {
        guard let frame, pictures[lookID] == nil, !Task.isCancelled else { return }
        let key = self.key
        var document = EditDocument(source: SourceAsset(localIdentifier: "look.picture", pixelSize: PixelSize(width: Int(frame.extent.width), height: Int(frame.extent.height))))
        document.operations = [EditOperation(kind: .look(LookApplication(lookID: lookID, intensity: intensity)))]
        guard let picture = await engine.renderPreview(document, proxy: frame), self.key == key else { return }
        pictures[lookID] = picture
    }
}

/// A look tile that wears its own picture.
struct LookPictureTile: View {
    let look: LookRecipe
    @ObservedObject var pictures: LookPictures
    let isSelected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            LookThumbnail(
                name: look.name,
                image: pictures[look.id].map { Image(decorative: $0, scale: 1) },
                swatch: look.swatch.map(Color.init(hex:)),
                isSelected: isSelected,
                isPremium: look.tier == .member
            )
        }
        .buttonStyle(.pressable)
        .task(id: pictures.key) { await pictures.make(look.id) }
    }
}

/// The tile that takes the look off again.
struct OriginalTile: View {
    @ObservedObject var pictures: LookPictures
    let isSelected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            LookThumbnail(
                name: String(localized: "Original"),
                image: pictures.original.map { Image(decorative: $0, scale: 1) },
                swatch: [AurumColor.surfaceRaised, AurumColor.surface],
                isSelected: isSelected,
                isPremium: false
            )
        }
        .buttonStyle(.pressable)
    }
}
