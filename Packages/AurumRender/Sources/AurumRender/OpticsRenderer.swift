import CoreGraphics
import CoreImage
import CoreImage.CIFilterBuiltins
import AurumCore

/// Draws `LookOptics` as Core Image filters. The numbers come from `Optics` in
/// AurumCore, which Android's `OpticsRenderer` shares.
///
/// `bend` moves the picture before the film, `light` runs in linear light
/// inside the film pass, `cover` lies over the developed picture and `frame`
/// is drawn last.
enum OpticsRenderer {
    // MARK: Geometry

    static func bend(_ input: CIImage, _ o: LookOptics) -> CIImage {
        let extent = input.extent
        guard o.bendsPicture, !extent.isEmpty, !extent.isInfinite else { return input }
        var image = FilmRenderer.clamp(input.matchedFromWorkingSpace(to: FilmRenderer.sRGB) ?? input)
        if o.split > 0 { image = split(image, amount: o.split, extent: extent) }
        if o.ghost > 0 { image = ghost(image, amount: o.ghost, extent: extent) }
        if o.facets > 0 { image = facets(image, amount: o.facets, extent: extent) }
        if o.hasTape { image = tape(image, o, extent: extent) }
        return (image.matchedToWorkingSpace(from: FilmRenderer.sRGB) ?? image).cropped(to: extent)
    }

    /// Each colour is magnified a little more than the last, so no edge runs dry.
    private static func split(_ image: CIImage, amount: Double, extent: CGRect) -> CIImage {
        func layer(_ channel: Int, _ scale: Double) -> CIImage {
            let k = CGFloat(scale)
            let zoomed = image.clampedToExtent().transformed(
                by: CGAffineTransform(translationX: -extent.midX, y: -extent.midY)
                    .concatenating(CGAffineTransform(scaleX: k, y: k))
                    .concatenating(CGAffineTransform(translationX: extent.midX, y: extent.midY))
            ).cropped(to: extent)
            func row(_ i: Int) -> CIVector {
                CIVector(x: i == 0 && channel == 0 ? 1 : 0, y: i == 1 && channel == 1 ? 1 : 0, z: i == 2 && channel == 2 ? 1 : 0, w: 0)
            }
            return FilmRenderer.matrix(zoomed, row(0), row(1), row(2), bias: 0)
        }
        let red = layer(0, 1 + 2 * amount * Optics.split)
        let green = layer(1, 1 + amount * Optics.split)
        return EffectRenderer.maximum(EffectRenderer.maximum(red, green), layer(2, 1))
    }

    /// Half a double exposure (the lighter wins), half two pale prints over each other.
    private static func ghost(_ image: CIImage, amount: Double, extent: CGRect) -> CIImage {
        let side = max(extent.width, extent.height)
        let dx = CGFloat(Optics.ghostX) * side, dy = CGFloat(Optics.ghostY) * side
        let a = moved(image, dx, -dy, extent: extent)
        let b = moved(image, -dx, dy, extent: extent)
        let lightest = EffectRenderer.maximum(image, EffectRenderer.maximum(a, b))
        let both = mix(lightest, mix(a, b, 0.5), 0.5)
        let mask = FilmRenderer.lightField(extent: extent) { u, v in
            let k = Optics.ghost(amount, 2 * u - 1, 2 * v - 1)
            return (k, k, k)
        }
        return blend(both, over: image, mask: mask)
    }

    private static let facetGrid = 512

    /// White where facet `k` lies, for each facet but the first.
    private static let facetWedges: [CIImage] = (1..<Optics.facets).map { k in
        plate(facetGrid, facetGrid) { u, v in Optics.facet(2 * u - 1, 2 * v - 1).index == k ? 1 : 0 }
    }
    /// How much of the facets shows, all together.
    private static let facetShare = plate(facetGrid, facetGrid) { u, v in Optics.facet(2 * u - 1, 2 * v - 1).share }

    private static func facets(_ image: CIImage, amount: Double, extent: CGRect) -> CIImage {
        func shifted(_ k: Int) -> CIImage {
            let n = Optics.facetNormal(k)
            // The shared numbers count down from the top, Core Image counts up.
            return moved(image, CGFloat(n.x * Optics.facetShift) * extent.width / 2, -CGFloat(n.y * Optics.facetShift) * extent.height / 2, extent: extent)
        }
        var ring = shifted(0)
        for k in 1..<Optics.facets {
            ring = blend(shifted(k), over: ring, mask: FilmRenderer.stretch(facetWedges[k - 1], over: extent))
        }
        let share = scaled(FilmRenderer.stretch(facetShare, over: extent), by: amount)
        return blend(ring, over: image, mask: share)
    }

    /// The picture as a tape signal: every row on its own, brightness and colour apart.
    private static func tape(_ input: CIImage, _ o: LookOptics, extent: CGRect) -> CIImage {
        let scale = Double(max(extent.width, extent.height)) / 1080
        var image = input
        for slip in Optics.slips(o.tear) {
            let top = (slip.top * extent.height - 0.5).rounded(.up), bottom = (slip.bottom * extent.height - 0.5).rounded(.up)
            guard bottom > top else { continue }
            let band = CGRect(x: extent.minX, y: extent.maxY - bottom, width: extent.width, height: bottom - top)
            let move = (slip.shift * extent.width).rounded()
            guard move != 0 else { continue }
            // The torn strip wraps round, as the line sync does.
            let strip = input.cropped(to: band)
            let wrapped = strip.transformed(by: CGAffineTransform(translationX: move > 0 ? move - extent.width : move + extent.width, y: 0))
            image = strip.transformed(by: CGAffineTransform(translationX: move, y: 0)).composited(over: wrapped.composited(over: image)).cropped(to: extent)
        }

        let weights = CIVector(x: 0.299, y: 0.587, z: 0.114, w: 0)
        var luma = FilmRenderer.matrix(image, weights, weights, weights, bias: 0)
        // Half the distance of each colour from the brightness, around 0.5.
        var colour = FilmRenderer.matrix(
            image,
            CIVector(x: 0.3505, y: -0.2935, z: -0.057, w: 0),
            CIVector(x: -0.1495, y: 0.2065, z: -0.057, w: 0),
            CIVector(x: -0.1495, y: -0.2935, z: 0.443, w: 0),
            bias: 0.5
        )
        if o.smear > 0 {
            colour = rowBlur(colour, sigma: Optics.smearRadius * o.smear * scale, extent: extent)
            colour = moved(colour, CGFloat(Optics.smearShift * o.smear * scale), 0, extent: extent)
        }
        luma = rowBlur(luma, sigma: Optics.lumaRadius * o.smear * scale, extent: extent)
        if o.echo > 0 {
            luma = mix(luma, moved(luma, CGFloat(Optics.echoShift * scale), 0, extent: extent), o.echo * Optics.echoGain)
        }
        // brightness + 2 · (colour − 0.5), as a weighted middle so nothing leaves the range in between.
        var signal = expanded(mix(luma, colour, 2.0 / 3), gain: 3, bias: -1, clamped: o.ringing <= 0)
        if o.ringing > 0 {
            let soft = rowBlur(luma, sigma: Optics.ringRadius * scale, extent: extent)
            let minus = CIVector(x: -1, y: 0, z: 0, w: 0)
            // Half the distance from the soft copy, around 0.5.
            let edge = mix(luma, FilmRenderer.matrix(soft, minus, minus, minus, bias: 1), 0.5)
            let gain = 2 * o.ringing * Optics.ringGain
            // signal + gain · (edge − 0.5), the same way.
            let total = 1 + gain
            signal = expanded(mix(signal, edge, gain / total), gain: total, bias: -gain / 2, clamped: true)
        }
        return signal.cropped(to: extent)
    }

    /// A Gaussian along the rows only: four close copies fill the gaps between nine wide ones.
    private static func rowBlur(_ image: CIImage, sigma: Double, extent: CGRect) -> CIImage {
        guard sigma >= 0.5 else { return image }
        let step = 0.75 * sigma
        let near = [-1.5, -0.5, 0.5, 1.5].map { (offset: $0 * step / 4, weight: 1.0) }
        let far = (-4...4).map { (offset: Double($0) * step, weight: exp(-0.5 * 0.5625 * Double($0 * $0))) }
        return average(average(image, near, extent: extent), far, extent: extent)
    }

    private static func average(_ image: CIImage, _ taps: [(offset: Double, weight: Double)], extent: CGRect) -> CIImage {
        var out = moved(image, CGFloat(taps[0].offset), 0, extent: extent)
        var sum = taps[0].weight
        for tap in taps.dropFirst() {
            sum += tap.weight
            out = mix(out, moved(image, CGFloat(tap.offset), 0, extent: extent), tap.weight / sum)
        }
        return out
    }

    // MARK: Light

    /// Everything that changes the light before it reaches the film. `image`
    /// is linear; `scene` is the same light before the vignette and leaks.
    static func light(_ image: CIImage, scene: CIImage, _ o: LookOptics, scale: Double, extent: CGRect) -> CIImage {
        var out = image
        if o.mist > 0 || o.edgeBlur > 0 {
            let soft = FilmRenderer.blur(scene, sigma: Optics.mistSigma * min(max(o.mistSize, 0.3), 3) * scale, extent: extent)
            let mask = FilmRenderer.lightField(extent: extent) { u, v in
                let k = Optics.mist(o, u: u, v: v)
                return (k, k, k)
            }
            out = blend(soft, over: out, mask: mask)
        }
        if o.gel > 0 {
            // Coloured light on a scene: half its own colours, half only its brightness.
            let half = FilmRenderer.matrix(
                out,
                CIVector(x: 0.6063, y: 0.3576, z: 0.0361, w: 0),
                CIVector(x: 0.1063, y: 0.8576, z: 0.0361, w: 0),
                CIVector(x: 0.1063, y: 0.3576, z: 0.5361, w: 0),
                bias: 0
            )
            let lamps = FilmRenderer.lightField(extent: extent) { u, v in
                let t = Optics.gelMix(u: u, v: v)
                func c(_ i: Int) -> Double { (o.gelLeft[i] + (o.gelRight[i] - o.gelLeft[i]) * t) / gelRange }
                return (c(0), c(1), c(2))
            }
            out = mix(out, scaled(multiply(half, lamps), by: gelRange), o.gel)
        }
        if o.bloom > 0 { out = bloom(out, scene: scene, o, scale: scale, extent: extent) }
        if o.star > 0, let stars = stars(scene, o, extent: extent) { out = EffectRenderer.screen(stars, over: FilmRenderer.clamp(out)) }
        if o.veil > 0 {
            let air = field(extent: extent) { u, v in
                let k = Optics.veil(shape: o.veilShape, amount: o.veil, u: u, v: v)
                return (o.veilTint[0] * k, o.veilTint[1] * k, o.veilTint[2] * k, k)
            }
            out = air.composited(over: out).cropped(to: extent)
        }
        if o.spectrum > 0 {
            let band = FilmRenderer.lightField(extent: extent) { u, v in
                let c = Optics.spectrum(o.spectrum, u: u, v: v)
                return (min(c.0, 1), min(c.1, 1), min(c.2, 1))
            }
            out = EffectRenderer.screen(band, over: FilmRenderer.clamp(out))
        }
        return out
    }

    /// Lamps may be brighter than white; they are stored within 0...1 and scaled back.
    private static let gelRange = 4.0

    /// Light spilling from the bright parts, near and far.
    private static func bloom(_ image: CIImage, scene: CIImage, _ o: LookOptics, scale: Double, extent: CGRect) -> CIImage {
        let k = 1 / (1 - o.bloomThreshold)
        let luma = CIVector(x: 0.2126 * k, y: 0.7152 * k, z: 0.0722 * k, w: 0)
        let mask = FilmRenderer.clamp(FilmRenderer.matrix(scene, luma, luma, luma, bias: -o.bloomThreshold * k))
        let bright = multiply(mask, scene).cropped(to: extent)
        let size = min(max(o.bloomSize, 0.3), 3) * scale
        let near = FilmRenderer.blur(bright, sigma: Optics.bloomNearSigma * size, extent: extent)
        let far = FilmRenderer.blur(bright, sigma: Optics.bloomFarSigma * size, extent: extent)
        let total = Optics.bloomNearGain + Optics.bloomFarGain
        let spill = mix(near, far, Optics.bloomFarGain / total)
        func row(_ i: Int) -> CIVector {
            let g = CGFloat(o.bloom * o.bloomTint[i] * total)
            return CIVector(x: i == 0 ? g : 0, y: i == 1 ? g : 0, z: i == 2 ? g : 0, w: 0)
        }
        let glow = FilmRenderer.clamp(FilmRenderer.matrix(spill, row(0), row(1), row(2), bias: 0))
        return EffectRenderer.screen(glow, over: FilmRenderer.clamp(image))
    }

    /// Reads the small picture the stars are looked for on.
    private static let reader = CIContext(options: [.cacheIntermediates: false])

    private static func stars(_ scene: CIImage, _ o: LookOptics, extent: CGRect) -> CIImage? {
        let longest = max(extent.width, extent.height)
        let k = min(1, CGFloat(Optics.starSide) / longest)
        let w = max(1, Int((extent.width * k).rounded())), h = max(1, Int((extent.height * k).rounded()))
        // The blur stands for averaging the pixels that fall into one.
        let small = FilmRenderer.blur(scene, sigma: Double(0.35 / k), extent: extent).clampedToExtent().transformed(
            by: CGAffineTransform(translationX: -extent.minX, y: -extent.minY)
                .concatenating(CGAffineTransform(scaleX: CGFloat(w) / extent.width, y: CGFloat(h) / extent.height))
        )
        var pixels = [Float](repeating: 0, count: w * h * 4)
        reader.render(small, toBitmap: &pixels, rowBytes: w * 16, bounds: CGRect(x: 0, y: 0, width: w, height: h), format: .RGBAf, colorSpace: nil)
        let luma: [Float] = (0..<(w * h)).map { (i: Int) -> Float in
            let r = 0.2126 * pixels[i * 4], g = 0.7152 * pixels[i * 4 + 1], b = 0.0722 * pixels[i * 4 + 2]
            return r + g + b
        }
        let found = Optics.stars(luma: luma, width: w, height: h)
        guard !found.isEmpty else { return nil }

        let big = min(1, CGFloat(Optics.starPlaneSide) / longest)
        let bw = max(1, Int((extent.width * big).rounded())), bh = max(1, Int((extent.height * big).rounded()))
        let plane = single(Optics.starPlane(found, amount: o.star, width: bw, height: bh), bw, bh)
        func row(_ i: Int) -> CIVector { CIVector(x: CGFloat(0.7 + 0.3 * o.bloomTint[i]), y: 0, z: 0, w: 0) }
        return FilmRenderer.matrix(FilmRenderer.stretch(plane, over: extent), row(0), row(1), row(2), bias: 0).cropped(to: extent)
    }

    // MARK: Screen and frame

    /// Lines, stripes and tape noise over the developed picture, in encoded sRGB.
    static func cover(_ image: CIImage, _ o: LookOptics, seed: UInt64, extent: CGRect) -> CIImage {
        var out = image
        let w = max(1, Int(extent.width.rounded())), h = max(1, Int(extent.height.rounded()))
        if o.hasScreen {
            let gain = 1.5
            let rows = picture(1, h) { _, v in
                let k = Optics.row(lines: o.lines, v: v, height: h) / gain
                return (k, k, k, 1)
            }
            let stripes = picture(w, 1) { u, _ in
                func k(_ c: Int) -> Double { Optics.stripe(phosphor: o.phosphor, u: u, channel: c, width: w, height: h) / gain }
                return (k(0), k(1), k(2), 1)
            }
            out = multiply(FilmRenderer.stretch(rows, over: extent), out)
            out = multiply(FilmRenderer.stretch(stripes, over: extent), out)
            out = FilmRenderer.clamp(scaled(out, by: gain * gain))
        }
        if o.tapeNoise > 0 {
            let plane = Optics.noise(imageWidth: w, imageHeight: h, amount: o.tapeNoise, seed: seed)
            var bytes = [UInt8](repeating: 0, count: plane.data.count * 4)
            for (i, a) in plane.data.enumerated() where a > 0 {
                let c = UInt8(Double(a) * 0.96)
                bytes[i * 4] = c
                bytes[i * 4 + 1] = c
                bytes[i * 4 + 2] = c
                bytes[i * 4 + 3] = a
            }
            let marks = CIImage(
                bitmapData: Data(bytes), bytesPerRow: plane.width * 4,
                size: CGSize(width: plane.width, height: plane.height), format: .RGBA8, colorSpace: nil
            )
            out = FilmRenderer.stretch(marks, over: extent).composited(over: out)
        }
        return out.cropped(to: extent)
    }

    /// Black outside the picture. Drawn last and always whole: a weaker look has no see-through frame.
    static func frame(_ image: CIImage, style: Int) -> CIImage {
        let extent = image.extent
        guard style > 0, !extent.isEmpty, !extent.isInfinite else { return image }
        let k = min(1, 720 / max(extent.width, extent.height))
        let w = Double(extent.width), h = Double(extent.height)
        let border = picture(max(1, Int(extent.width * k)), max(1, Int(extent.height * k))) { u, v in
            (0, 0, 0, 1 - Optics.frame(style: style, u: u, v: v, width: w, height: h))
        }
        return FilmRenderer.stretch(border, over: extent).composited(over: image).cropped(to: extent)
    }

    // MARK: Building blocks

    private static func mix(_ a: CIImage, _ b: CIImage, _ amount: Double) -> CIImage {
        guard amount > 0 else { return a }
        guard amount < 1 else { return b }
        let f = CIFilter.dissolveTransition()
        f.inputImage = a
        f.targetImage = b
        f.time = Float(amount)
        return f.outputImage ?? a
    }

    private static func blend(_ top: CIImage, over bottom: CIImage, mask: CIImage) -> CIImage {
        let f = CIFilter.blendWithMask()
        f.inputImage = top
        f.backgroundImage = bottom
        f.maskImage = mask
        return f.outputImage ?? bottom
    }

    private static func multiply(_ a: CIImage, _ b: CIImage) -> CIImage {
        let f = CIFilter.multiplyCompositing()
        f.inputImage = a
        f.backgroundImage = b
        return f.outputImage ?? b
    }

    private static func moved(_ image: CIImage, _ dx: CGFloat, _ dy: CGFloat, extent: CGRect) -> CIImage {
        image.clampedToExtent().transformed(by: CGAffineTransform(translationX: dx, y: dy)).cropped(to: extent)
    }

    private static func scaled(_ image: CIImage, by k: Double) -> CIImage { expanded(image, gain: k, bias: 0, clamped: false) }

    private static func expanded(_ image: CIImage, gain: Double, bias: Double, clamped: Bool) -> CIImage {
        let g = CGFloat(gain)
        let out = FilmRenderer.matrix(image, CIVector(x: g, y: 0, z: 0, w: 0), CIVector(x: 0, y: g, z: 0, w: 0), CIVector(x: 0, y: 0, z: g, w: 0), bias: bias)
        return clamped ? FilmRenderer.clamp(out) : out
    }

    /// A smooth pattern with its own (premultiplied) alpha, stretched over the frame.
    private static func field(extent: CGRect, _ value: (Double, Double) -> (Double, Double, Double, Double)) -> CIImage {
        FilmRenderer.stretch(picture(96, 96, value), over: extent)
    }

    /// Raw premultiplied values, top row first. `value` gets normalised coordinates with a top-left origin.
    private static func picture(_ w: Int, _ h: Int, _ value: (Double, Double) -> (Double, Double, Double, Double)) -> CIImage {
        var data = [Float](repeating: 0, count: w * h * 4)
        for y in 0..<h {
            for x in 0..<w {
                let c = value((Double(x) + 0.5) / Double(w), (Double(y) + 0.5) / Double(h))
                let i = (y * w + x) * 4
                data[i] = Float(c.0)
                data[i + 1] = Float(c.1)
                data[i + 2] = Float(c.2)
                data[i + 3] = Float(c.3)
            }
        }
        return CIImage(
            bitmapData: data.withUnsafeBufferPointer { Data(buffer: $0) }, bytesPerRow: w * 16,
            size: CGSize(width: w, height: h), format: .RGBAf, colorSpace: nil
        )
    }

    /// One value per point, the same in every colour.
    private static func plate(_ w: Int, _ h: Int, _ value: (Double, Double) -> Double) -> CIImage {
        picture(w, h) { u, v in
            let k = value(u, v)
            return (k, k, k, 1)
        }
    }

    /// A plane of single values; only the red channel holds them.
    private static func single(_ values: [Float], _ w: Int, _ h: Int) -> CIImage {
        CIImage(
            bitmapData: values.withUnsafeBufferPointer { Data(buffer: $0) }, bytesPerRow: w * 4,
            size: CGSize(width: w, height: h), format: .Rf, colorSpace: nil
        )
    }
}
