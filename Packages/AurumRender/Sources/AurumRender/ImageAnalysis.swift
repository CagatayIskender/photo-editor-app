import CoreImage
import AurumCore

extension RenderEngine {
    /// Measures average luminance and its spread, per-pixel saturation and warmth.
    ///
    /// Renders the image down to 32×32 and averages on the CPU. Per-pixel
    /// saturation matters: a colourful photo can still have a grey average,
    /// and should not be mistaken for black and white.
    public func stats(of image: CIImage) -> ImageStats {
        let side: CGFloat = 32
        let e = image.extent
        guard e.width > 0, e.height > 0 else { return ImageStats(luminance: 0.5, saturation: 0.3, warmth: 0) }
        let small = image
            .transformed(by: CGAffineTransform(translationX: -e.minX, y: -e.minY))
            .transformed(by: CGAffineTransform(scaleX: side / e.width, y: side / e.height))
        var px = [UInt8](repeating: 0, count: Int(side * side) * 4)
        context.render(small, toBitmap: &px, rowBytes: Int(side) * 4, bounds: CGRect(x: 0, y: 0, width: side, height: side), format: .RGBA8, colorSpace: CGColorSpace(name: CGColorSpace.sRGB))
        return Self.stats(fromRGBA: px)
    }

    /// Pure helper, separated for testing.
    nonisolated static func stats(fromRGBA px: [UInt8]) -> ImageStats {
        var lum = 0.0, lumSquared = 0.0, sat = 0.0, warm = 0.0
        let count = px.count / 4
        guard count > 0 else { return ImageStats(luminance: 0.5, saturation: 0.3, warmth: 0) }
        for i in 0..<count {
            let r = Double(px[i * 4]) / 255, g = Double(px[i * 4 + 1]) / 255, b = Double(px[i * 4 + 2]) / 255
            let maxC = max(r, g, b), minC = min(r, g, b)
            let l = 0.2126 * r + 0.7152 * g + 0.0722 * b
            lum += l
            lumSquared += l * l
            sat += maxC == 0 ? 0 : (maxC - minC) / maxC
            warm += r - b
        }
        let n = Double(count)
        let mean = lum / n
        return ImageStats(luminance: mean, saturation: sat / n, warmth: warm / n, contrast: max(0, lumSquared / n - mean * mean).squareRoot())
    }

    // MARK: The six frames

    /// Chooses six looks for a photo by rendering candidates on a tiny copy of it.
    public func pickLooks(for proxy: CIImage, taste: [String], seed: Int, shown: Set<String>) -> [LookPicks.Pick] {
        let tiny = Self.proxy(of: proxy, maxPixelSize: 48)
        return LookPicks.pick(
            for: stats(of: proxy), taste: taste, catalog: graph.catalog,
            original: signature(of: tiny, extent: tiny.extent), seed: seed, shown: shown,
            signature: { id in signature(of: graph.applyLook(sheetApplication(of: id), to: tiny, seed: 7), extent: tiny.extent) }
        )
    }

    /// The photo in one look, at the strength the six frames use.
    public func sheetPicture(lookID: String, proxy: CIImage) -> CGImage? {
        context.createCGImage(graph.applyLook(sheetApplication(of: lookID), to: proxy, seed: 7), from: proxy.extent)
    }

    public func picture(of proxy: CIImage) -> CGImage? {
        context.createCGImage(proxy, from: proxy.extent)
    }

    private func sheetApplication(of lookID: String) -> LookApplication {
        LookApplication(lookID: lookID, intensity: graph.catalog.look(id: lookID).map(LookPicks.startingIntensity) ?? 1)
    }

    private func signature(of image: CIImage, extent: CGRect) -> [Float] {
        let w = max(1, Int(extent.width)), h = max(1, Int(extent.height))
        var px = [UInt8](repeating: 0, count: w * h * 4)
        context.render(image, toBitmap: &px, rowBytes: w * 4, bounds: CGRect(x: extent.minX, y: extent.minY, width: CGFloat(w), height: CGFloat(h)), format: .RGBA8, colorSpace: CGColorSpace(name: CGColorSpace.sRGB))
        return LookPicks.signature(ofRGBA: px)
    }
}
