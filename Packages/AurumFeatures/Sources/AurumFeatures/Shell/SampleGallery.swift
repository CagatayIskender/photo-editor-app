import CoreImage
import ImageIO
import SwiftUI
import AurumCore
import AurumDesign
import AurumRender

/// The bundled photos the Salon and onboarding show looks on.
enum SamplePhoto: String, CaseIterable, Sendable {
    case yellowCar = "sample-yellow-car"
    case openRoad = "sample-open-road"
    case umbrellas = "sample-umbrellas"
    case cove = "sample-cove"
    case ridge = "sample-ridge"
    case courtyard = "sample-courtyard"

    /// Cycles through the photos, so neighbours in a row differ.
    static func at(_ index: Int) -> SamplePhoto { allCases[index % allCases.count] }
}

extension LookCatalog {
    /// Every look made to feel shot on film, in catalogue order.
    var filmLooks: [LookRecipe] { looks.filter { $0.tags.contains("film") } }

    /// The look on the welcome page: slide film, whose deep colour reads at a glance.
    var welcomeLook: LookRecipe? {
        filmLooks.first { $0.id == "film-analog.slide-night" } ?? filmLooks.first ?? looks.first
    }

    /// The collection that holds the film looks.
    var filmCollectionID: String? { filmLooks.first?.collection }
}

/// Renders looks over the bundled photos. It has an engine of its own and
/// stops while the picker or a full-screen flow is open, so sample frames
/// never compete with the user's photo.
actor SampleGallery {
    private let engine: RenderEngine
    private let gate = RenderGate()
    private var originals: [String: CGImage] = [:]

    init(catalog: LookCatalog) {
        engine = RenderEngine(catalog: catalog)
    }

    /// The photo wearing a look, or untouched when `lookID` is nil. Rendered once, then cached.
    func image(_ sample: SamplePhoto, lookID: String?, maxPixelSize: Int) async -> CGImage? {
        let key = "\(sample.rawValue)@\(maxPixelSize)"
        guard let original = original(sample, key: key, maxPixelSize: maxPixelSize) else { return nil }
        guard let lookID else { return original }
        guard await gate.enter() else { return nil }
        let image = await engine.thumbnail(lookID: lookID, assetID: key, proxy: CIImage(cgImage: original))
        await gate.leave()
        return image
    }

    /// Holds new renders until resumed. One already running finishes.
    func setPaused(_ paused: Bool) async {
        await gate.setPaused(paused)
    }

    private func original(_ sample: SamplePhoto, key: String, maxPixelSize: Int) -> CGImage? {
        if let cached = originals[key] { return cached }
        guard let url = Bundle.main.url(forResource: sample.rawValue, withExtension: "jpg"),
              let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixelSize
        ]
        let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
        originals[key] = image
        return image
    }
}

/// A sample photo wearing a look. It shows the look's colours at once and the
/// picture develops over them when the render is ready.
struct SampleFrame: View {
    let gallery: SampleGallery
    let sample: SamplePhoto
    /// nil shows the photo untouched.
    let look: LookRecipe?
    var maxPixelSize = 480
    @State private var image: CGImage?

    var body: some View {
        // The colour layer sets the size; the photo fills and is cropped to it.
        LinearGradient(colors: swatch, startPoint: .topLeading, endPoint: .bottomTrailing)
            .overlay {
                if let image {
                    Image(decorative: image, scale: 1).resizable().scaledToFill()
                        .transition(.aurumDevelop)
                }
            }
            .clipped()
            .animation(Motion.settle, value: image == nil)
            .task(id: "\(sample.rawValue)|\(look?.id ?? "")") {
                if let rendered = await gallery.image(sample, lookID: look?.id, maxPixelSize: maxPixelSize) { image = rendered }
            }
            .accessibilityHidden(true)
    }

    private var swatch: [Color] {
        look?.swatch.map(Color.init(hex:)) ?? [AurumColor.surfaceRaised, AurumColor.surface]
    }
}

/// A look in a Salon row: its name under a sample photo wearing it.
struct SampleLookTile: View {
    let gallery: SampleGallery
    let sample: SamplePhoto
    let look: LookRecipe
    @State private var image: CGImage?

    var body: some View {
        LookThumbnail(
            name: look.name,
            image: image.map { Image(decorative: $0, scale: 1) },
            swatch: look.swatch.map(Color.init(hex:)),
            isSelected: false,
            isPremium: look.tier == .member
        )
        .task(id: look.id) {
            // UI tests time the whole import on a slow simulator; leave the swatches there.
            guard Motion.loopsEnabled else { return }
            if let rendered = await gallery.image(sample, lookID: look.id, maxPixelSize: 260) { image = rendered }
        }
    }
}
