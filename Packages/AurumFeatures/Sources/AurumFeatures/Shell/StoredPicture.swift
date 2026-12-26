import ImageIO
import SwiftUI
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

    static func load(_ url: URL, maxPixelSize: Int) async -> CGImage? {
        await Task.detached(priority: .userInitiated) { read(url, maxPixelSize: maxPixelSize) }.value
    }
}

/// The user's own picture, cropped to fill whatever size it is given.
struct StoredPicture: View {
    let url: URL?
    let maxPixelSize: Int
    /// Changes when the file behind `url` is written again.
    var version = ""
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
                if let loaded = await StoredPictures.load(url, maxPixelSize: maxPixelSize) { image = loaded }
            }
    }
}
