import CoreGraphics
import CoreImage
import CoreImage.CIFilterBuiltins
import AurumCore

/// Builds the film pipeline as Core Image filters. The numbers all come from
/// AurumCore (`FilmResponse`, `FilmLight`, `FilmGrain`, `FilmDust`), which
/// Android's `FilmRenderer` shares, so the two apps render the same film.
///
/// The steps run on explicit sRGB values rather than in the context's working
/// space: light is added in linear sRGB, grain and the response in encoded
/// sRGB, and the result is converted back at the end.
enum FilmRenderer {
    private static let sRGB = CGColorSpace(name: CGColorSpace.sRGB)!

    static func apply(_ p: LookParameters, film: FilmStock, to input: CIImage, seed: UInt64) -> CIImage {
        let extent = input.extent
        guard !extent.isEmpty, !extent.isInfinite else { return input }
        let scale = FilterGraph.scale(of: input)

        var image = clamp(input.matchedFromWorkingSpace(to: sRGB) ?? input)
        if film.softness > 0 { image = blur(image, sigma: FilmLight.softSigma * film.softness * scale, extent: extent) }

        if p.vignette > 0 || p.lightLeak > 0 || film.halation > 0 {
            image = toLinear(image)
            if p.vignette > 0 { image = vignette(image, amount: p.vignette, extent: extent) }
            if p.lightLeak > 0 { image = lightLeak(image, amount: p.lightLeak, style: film.leakStyle, extent: extent) }
            if film.halation > 0 { image = halation(image, film: film, scale: scale, extent: extent) }
            image = toEncoded(image)
        }
        if p.grain > 0 { image = grain(image, amount: p.grain, size: p.grainSize, chroma: film.grainChroma, scale: scale, seed: seed, extent: extent) }
        image = respond(image, p, film: film)
        if film.dust > 0 { image = dust(image, amount: film.dust, seed: seed, extent: extent) }

        return (image.matchedToWorkingSpace(from: sRGB) ?? image).cropped(to: extent)
    }

    // MARK: Light

    static func vignette(_ image: CIImage, amount: Double, extent: CGRect) -> CIImage {
        let half = (x: extent.width / 2, y: extent.height / 2)
        let diagonal2 = Double(half.x * half.x + half.y * half.y)
        let field = lightField(extent: extent) { u, v in
            let dx = (u - 0.5) * Double(extent.width), dy = (v - 0.5) * Double(extent.height)
            let k = FilmLight.falloff(amount, r2: (dx * dx + dy * dy) / diagonal2)
            return (k, k, k)
        }
        let f = CIFilter.multiplyBlendMode()
        f.inputImage = field
        f.backgroundImage = image
        return f.outputImage ?? image
    }

    static func lightLeak(_ image: CIImage, amount: Double, style: Int, extent: CGRect) -> CIImage {
        let field = lightField(extent: extent) { u, v in
            FilmLight.leak(style: style, amount: amount, u: u, v: v)
        }
        return EffectRenderer.screen(field, over: image)
    }

    /// Light from bright areas, spread twice: a tight orange ring and a wide
    /// red one. The lights themselves stay clean.
    static func halation(_ image: CIImage, film: FilmStock, scale: Double, extent: CGRect) -> CIImage {
        let t = FilmLight.haloThreshold
        let k = 1 / (1 - t)
        let luma = CIVector(x: 0.2126 * k, y: 0.7152 * k, z: 0.0722 * k, w: 0)
        let mask = clamp(matrix(image, luma, luma, luma, bias: -t * k))
        let size = min(max(film.halationSize, 0.5), 2) * scale

        // The halo is smooth, so it is blurred on a reduced copy of the mask,
        // small enough to be fast and large enough to keep the tight ring round.
        let reduction = max(1, (FilmLight.haloNearSigma * size / 2).rounded(.down))
        let down = CGAffineTransform(scaleX: 1 / reduction, y: 1 / reduction)
        let smallExtent = extent.applying(down).integral
        let small = mask.clampedToExtent()
            .transformed(by: down, highQualityDownsample: true)
            .cropped(to: smallExtent)
            .insertingIntermediate(cache: true)

        func ring(_ sigma: Double, _ colour: [Double], _ gain: Double) -> CIImage {
            let spread = blur(small, sigma: sigma * size / reduction, extent: smallExtent)
            func row(_ i: Int) -> CIVector { CIVector(x: CGFloat(colour[i] * gain * film.halation), y: 0, z: 0, w: 0) }
            return matrix(spread, row(0), row(1), row(2), bias: 0)
        }
        let near = ring(FilmLight.haloNearSigma, FilmLight.haloNear, FilmLight.haloNearGain)
        let far = ring(FilmLight.haloFarSigma, FilmLight.haloFar, FilmLight.haloFarGain)
        let halo = EffectRenderer.screen(near, over: far)
            .clampedToExtent()
            .samplingLinear()
            .transformed(by: down.inverted())
            .cropped(to: extent)

        let outside = matrix(mask, CIVector(x: -1, y: 0, z: 0, w: 0), CIVector(x: -1, y: 0, z: 0, w: 0), CIVector(x: -1, y: 0, z: 0, w: 0), bias: 1)
        let limited = CIFilter.multiplyBlendMode()
        limited.inputImage = halo
        limited.backgroundImage = outside
        return EffectRenderer.screen((limited.outputImage ?? halo).cropped(to: extent), over: image)
    }

    // MARK: Grain

    /// The shared grain tile as an image: 0.5 is zero, ±0.5 is ±`limit` deviations.
    private static let grainTile: CIImage = {
        let n = FilmGrain.size
        let tile = FilmGrain.tile
        var bytes = [UInt8](repeating: 255, count: n * n * 4)
        for i in 0..<(n * n) {
            for c in 0..<3 {
                bytes[i * 4 + c] = UInt8(((tile[i * 3 + c] / FilmGrain.limit * 0.5 + 0.5) * 255).rounded())
            }
        }
        return CIImage(bitmapData: Data(bytes), bytesPerRow: n * 4, size: CGSize(width: n, height: n), format: .RGBA8, colorSpace: nil)
    }()

    static func grain(_ image: CIImage, amount: Double, size: Double, chroma: Double, scale: Double, seed: UInt64, extent: CGRect) -> CIImage {
        let cell = FilmGrain.cell(scale: scale, size: size)
        // On a thumbnail the crystals average out to less than one level.
        guard FilmGrain.amplitude(amount, cell: cell) >= 0.01 else { return image }
        let step = CGFloat(max(cell, 0.8))
        var random = FilmRandom(seed: seed)
        let ox = CGFloat(random.next() * Double(FilmGrain.size)), oy = CGFloat(random.next() * Double(FilmGrain.size))

        let tiled = CIFilter.affineTile()
        tiled.inputImage = grainTile
        tiled.transform = CGAffineTransform(translationX: -ox, y: -oy)
            .concatenating(CGAffineTransform(scaleX: step, y: step))
            .concatenating(CGAffineTransform(translationX: extent.minX, y: extent.minY))
        guard let noise = tiled.outputImage?.cropped(to: extent) else { return image }

        // Layer value = 0.5 + deviation · amplitude; the tile stores deviation / (2·limit) + 0.5.
        let k = FilmGrain.amplitude(amount, cell: cell) * 2 * Double(FilmGrain.limit)
        let w = FilmGrain.weights(chroma: chroma)
        let shared = CGFloat(w.shared * k), own = CGFloat(w.own * k)
        let layer = clamp(matrix(
            noise,
            CIVector(x: own, y: shared, z: 0, w: 0),
            CIVector(x: 0, y: shared + own, z: 0, w: 0),
            CIVector(x: 0, y: shared, z: own, w: 0),
            bias: 0.5 - Double(shared + own) / 2
        ))
        let blend = CIFilter.softLightBlendMode()
        blend.inputImage = layer
        blend.backgroundImage = image
        return blend.outputImage ?? image
    }

    // MARK: Response

    /// Everything that decides the cube, so equal looks share one.
    private struct CubeKey: Hashable {
        let film: FilmStock
        let exposure: Double, warmth: Double, tint: Double, fade: Double
    }

    private final class CubeCache: @unchecked Sendable {
        private let lock = NSLock()
        private var cubes: [CubeKey: Data] = [:]
        private var order: [CubeKey] = []

        /// Baking runs outside the lock; at worst two threads bake the same cube.
        func cube(_ key: CubeKey, bake: () -> Data) -> Data {
            lock.lock()
            let hit = cubes[key]
            lock.unlock()
            if let hit { return hit }
            let data = bake()
            lock.lock()
            defer { lock.unlock() }
            if cubes.updateValue(data, forKey: key) == nil { order.append(key) }
            if order.count > 48 { cubes[order.removeFirst()] = nil }
            return data
        }
    }

    private static let cache = CubeCache()
    private static let dimension = 33

    static func respond(_ image: CIImage, _ p: LookParameters, film: FilmStock) -> CIImage {
        // Halation and dust do not change the colours, so they stay out of the key.
        var colourOnly = film
        colourOnly.halation = 0
        colourOnly.dust = 0
        let key = CubeKey(film: colourOnly, exposure: p.exposure, warmth: p.warmth, tint: p.tint, fade: p.fade)
        let data = cache.cube(key) {
            FilmResponse(p, film: film).cube(dimension: dimension).withUnsafeBufferPointer { Data(buffer: $0) }
        }
        let f = CIFilter.colorCube()
        f.inputImage = clamp(image)
        f.cubeDimension = Float(dimension)
        f.cubeData = data
        return f.outputImage ?? image
    }

    // MARK: Dust

    static func dust(_ image: CIImage, amount: Double, seed: UInt64, extent: CGRect) -> CIImage {
        let plane = FilmDust.plane(imageWidth: Int(extent.width), imageHeight: Int(extent.height), amount: amount, seed: seed)
        // Premultiplied marks: colour × coverage, with the coverage as alpha.
        var bytes = [UInt8](repeating: 0, count: plane.data.count * 4)
        for (i, value) in plane.data.enumerated() where value > 0 {
            let a = Double(value) * FilmDust.opacity
            for c in 0..<3 { bytes[i * 4 + c] = UInt8(a * FilmDust.colour[c]) }
            bytes[i * 4 + 3] = UInt8(a)
        }
        let marks = CIImage(
            bitmapData: Data(bytes), bytesPerRow: plane.width * 4,
            size: CGSize(width: plane.width, height: plane.height), format: .RGBA8, colorSpace: nil
        )
        return stretch(marks, over: extent).composited(over: image).cropped(to: extent)
    }

    // MARK: Building blocks

    /// A smooth light pattern, sampled on a small grid and stretched over the
    /// frame. `value` gets normalised coordinates with a top-left origin.
    static func lightField(extent: CGRect, _ value: (Double, Double) -> (Double, Double, Double)) -> CIImage {
        let n = 96
        var data = [Float](repeating: 1, count: n * n * 4)
        for y in 0..<n {
            for x in 0..<n {
                let c = value((Double(x) + 0.5) / Double(n), (Double(y) + 0.5) / Double(n))
                let i = (y * n + x) * 4
                data[i] = Float(c.0)
                data[i + 1] = Float(c.1)
                data[i + 2] = Float(c.2)
            }
        }
        let image = CIImage(
            bitmapData: data.withUnsafeBufferPointer { Data(buffer: $0) }, bytesPerRow: n * 16,
            size: CGSize(width: n, height: n), format: .RGBAf, colorSpace: nil
        )
        return stretch(image, over: extent)
    }

    /// Scales an image to fill `extent`, repeating its edge pixels outwards so
    /// the border stays opaque.
    private static func stretch(_ image: CIImage, over extent: CGRect) -> CIImage {
        image.clampedToExtent()
            .samplingLinear()
            .transformed(by: CGAffineTransform(scaleX: extent.width / image.extent.width, y: extent.height / image.extent.height)
                .concatenating(CGAffineTransform(translationX: extent.minX, y: extent.minY)))
            .cropped(to: extent)
    }

    private static func blur(_ image: CIImage, sigma: Double, extent: CGRect) -> CIImage {
        guard sigma >= 0.3 else { return image }
        return image.clampedToExtent().applyingGaussianBlur(sigma: sigma).cropped(to: extent)
    }

    private static func matrix(_ image: CIImage, _ r: CIVector, _ g: CIVector, _ b: CIVector, bias: Double) -> CIImage {
        let f = CIFilter.colorMatrix()
        f.inputImage = image
        f.rVector = r
        f.gVector = g
        f.bVector = b
        f.aVector = CIVector(x: 0, y: 0, z: 0, w: 1)
        f.biasVector = CIVector(x: CGFloat(bias), y: CGFloat(bias), z: CGFloat(bias), w: 0)
        return f.outputImage ?? image
    }

    private static func clamp(_ image: CIImage) -> CIImage {
        let f = CIFilter.colorClamp()
        f.inputImage = image
        f.minComponents = CIVector(x: 0, y: 0, z: 0, w: 0)
        f.maxComponents = CIVector(x: 1, y: 1, z: 1, w: 1)
        return f.outputImage ?? image
    }

    private static func toLinear(_ image: CIImage) -> CIImage {
        let f = CIFilter.sRGBToneCurveToLinear()
        f.inputImage = image
        return f.outputImage ?? image
    }

    private static func toEncoded(_ image: CIImage) -> CIImage {
        let f = CIFilter.linearToSRGBToneCurve()
        f.inputImage = image
        return f.outputImage ?? image
    }
}
