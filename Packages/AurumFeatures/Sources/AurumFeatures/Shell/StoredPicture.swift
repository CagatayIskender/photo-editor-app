import ImageIO
import SwiftUI
import AurumCore
import AurumDesign

/// Pictures AURUM keeps in its own storage (drafts and prints), decoded off
/// the main thread near the size they are shown at.
enum StoredPictures {
    static func read(_ url: URL, maxPixelSize: Int) -> CGImage? {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
        return CGImageSourceCreateThumbnailAtIndex(source, 0, [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixelSize
        ] as [CFString: Any] as CFDictionary)
    }

    /// `window` leaves out the paper or film around a print's photo.
    static func load(_ url: URL, maxPixelSize: Int, window: NormalizedRect? = nil) async -> CGImage? {
        await Task.detached(priority: .userInitiated) { () -> CGImage? in
            guard let whole = read(url, maxPixelSize: maxPixelSize) else { return nil }
            guard let window else { return whole }
            let w = CGFloat(whole.width), h = CGFloat(whole.height)
            // A pixel inside, so nothing of the paper is left at the edge.
            let photo = CGRect(x: window.x * w, y: window.y * h, width: window.width * w, height: window.height * h).insetBy(dx: 1, dy: 1).integral
            return whole.cropping(to: photo) ?? whole
        }.value
    }
}

/// The user's own picture, cropped to fill whatever size it is given.
struct StoredPicture: View {
    let url: URL?
    let maxPixelSize: Int
    /// Changes when the file behind `url` is written again.
    var version = ""
    /// Leaves out the paper or film around a print's photo.
    var window: NormalizedRect?
    @State private var image: CGImage?

    var body: some View {
        AurumColor.surfaceRaised
            .overlay {
                if let image {
                    Image(decorative: image, scale: 1).resizable().scaledToFill()
                        .transition(.aurumDevelop)
                }
            }
            .clipped()
            .animation(Motion.respectingReduceMotion(Motion.settle), value: image == nil)
            .task(id: "\(url?.path ?? "")|\(version)") {
                guard let url else { image = nil; return }
                if let loaded = await StoredPictures.load(url, maxPixelSize: maxPixelSize, window: window) { image = loaded }
            }
    }
}
