import Foundation

/// How a photographic film responds to light. A look that carries a stock is
/// rendered by the film pipeline instead of the generic colour steps:
///
/// light (lens softness, vignette, light leak, halation) → grain → the film's
/// colour response (`FilmResponse`) → dust.
///
/// Halation, leaks and grain are added to the *exposure*, before the response
/// curve, so the curve compresses them in highlights and deep shadows the way
/// a real negative and print do. Everything here is pure maths shared line for
/// line with Android's `FilmStock.kt`, so both apps render the same film.
public struct FilmStock: Codable, Equatable, Hashable, Sendable {
    /// Slope of the red, green and blue layers in log exposure, 1.05...2.2.
    /// Unequal slopes make colour crossover.
    public var contrast: [Double] = [1.25, 1.25, 1.25]
    /// Where each layer places mid-grey, as a multiple of 18% grey.
    public var mid: [Double] = [1, 1, 1]
    /// Linear value each layer gives a white subject: the paper white.
    public var white: [Double] = [0.94, 0.94, 0.94]
    /// Linear value of each layer's deepest black: the base fog.
    public var black: [Double] = [0.004, 0.004, 0.004]
    /// Row-major 3x3 matrix in log exposure: how much each layer's exposure
    /// affects its neighbours. Rows sum to 1, so greys stay grey. Negative
    /// off-diagonals purify colour (developer couplers); positive ones mute it.
    public var couplers: [Double] = [1, 0, 0, 0, 1, 0, 0, 0, 1]
    /// Stops by which a fully saturated colour darkens: dye density.
    public var density: Double = 0
    /// Spectral weights of a black-and-white emulsion; nil for colour film.
    public var mono: [Double]?
    /// 0...1, the red-orange glow light makes when it bounces off the film base.
    public var halation: Double = 0
    /// 0.5...2, relative halo size; smaller film formats have larger halos.
    public var halationSize: Double = 1
    /// 0...1, lens and emulsion softness.
    public var softness: Double = 0
    /// 0...1, how much the grain differs between the colour layers.
    public var grainChroma: Double = 0.35
    /// 0...1, dust, hairs and scratches.
    public var dust: Double = 0
    /// Which light-leak shape to use, an index into `FilmLight.leaks`.
    public var leakStyle: Int = 0
    /// 0...1, how much the colours of skin are held back from the look: in the
    /// shade they get more light, and they keep their own hue. A look that goes
    /// dark or cold needs it, or it swallows darker skin. See `SkinTone`.
    public var skin: Double = 0

    public init() {}

    enum CodingKeys: String, CodingKey {
        case contrast, mid, white, black, couplers, density, mono
        case halation, halationSize, softness, grainChroma, dust, leakStyle, skin
    }

    /// Missing keys take their default. A list of the wrong length is an
    /// error, because the renderer indexes it.
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        func list(_ k: CodingKeys, _ fallback: [Double]) throws -> [Double] {
            guard let v = try c.decodeIfPresent([Double].self, forKey: k) else { return fallback }
            guard v.count == fallback.count else {
                throw DecodingError.dataCorruptedError(forKey: k, in: c, debugDescription: "expected \(fallback.count) values")
            }
            return v
        }
        func number(_ k: CodingKeys, _ fallback: Double) throws -> Double {
            try c.decodeIfPresent(Double.self, forKey: k) ?? fallback
        }
        contrast = try list(.contrast, contrast)
        mid = try list(.mid, mid)
        white = try list(.white, white)
        black = try list(.black, black)
        couplers = try list(.couplers, couplers)
        density = try number(.density, 0)
        if try c.decodeIfPresent([Double].self, forKey: .mono) != nil { mono = try list(.mono, [0, 0, 0]) }
        halation = try number(.halation, 0)
        halationSize = try number(.halationSize, 1)
        softness = try number(.softness, 0)
        grainChroma = try number(.grainChroma, 0.35)
        dust = try number(.dust, 0)
        leakStyle = try c.decodeIfPresent(Int.self, forKey: .leakStyle) ?? 0
        skin = try number(.skin, 0)
    }
}

/// Which colours are skin, from the palest to the deepest, and what `FilmStock.skin` does for them.
public enum SkinTone {
    /// Extra light at full strength, in stops, for skin in the shade.
    static let stops = 1.5
    /// Share of the look's colour mixing that skin escapes at full strength.
    static let own = 0.2

    /// How much a linear colour looks like skin, 0...1. Skin of every depth
    /// lies between red and yellow; how pure it is varies across one face, so
    /// the limits are wide and soft, or a cheek would break into patches.
    public static func likeness(_ r: Double, _ g: Double, _ b: Double) -> Double {
        guard r > b else { return 0 }
        let hue = (g - b) / (r - b)
        let pure = Optics.smooth((r - b) / r / 0.75)
        return pure * Optics.smooth((hue + 0.35) / 0.4) * (1 - Optics.smooth((hue - 0.40) / 0.55))
    }

    /// Share of `stops` a colour of linear luminance `y` gets: all of it in the shade, none when well lit.
    public static func shade(_ y: Double) -> Double { 1 - Optics.smooth(log(max(y, 1e-4) / 0.02) / log(2) / 5) }
}

/// The colour half of the film pipeline: one pure function of a colour.
public struct FilmResponse: Sendable {
    struct Curve: Sendable {
        let n: Double, c: Double, a: Double, black: Double

        // y = a·Eⁿ / (Eⁿ + c), solved so 18% grey lands on `mid` and a white
        // subject on `white`. It has a film curve's toe and shoulder.
        init(slope: Double, mid: Double, white: Double, black: Double) {
            n = max(1.05, slope)
            let m = pow(grey, n)
            let g = grey * mid
            c = m * (white - g) / max(g - white * m, 1e-4)
            a = white * (1 + c)
            self.black = black
        }

        func value(_ log2E: Double) -> Double {
            let e = exp(log2E * ln2 * n)
            var y = a * e / (e + c)
            // Anything brighter than paper white rolls off instead of clipping.
            if y > knee { y = knee + (1 - knee) * (1 - exp(-(y - knee) / (1 - knee))) }
            return y * (1 - black) + black
        }
    }

    static let grey = 0.18
    static let flare = 0.002
    static let knee = 0.8
    static let ln2 = log(2.0)

    let red: Curve, green: Curve, blue: Curve
    let m: [Double]
    let density: Double
    let mono: [Double]?
    let skin: Double
    let fade: Double, fadeTop: Double
    let gain: (Double, Double, Double)

    public init(_ p: LookParameters, film: FilmStock) {
        func curve(_ i: Int) -> Curve {
            Curve(slope: film.contrast[i], mid: film.mid[i], white: film.white[i], black: film.black[i])
        }
        red = curve(0)
        green = curve(1)
        blue = curve(2)
        m = film.couplers
        density = film.density
        mono = film.mono
        skin = film.skin
        fade = p.fade * 0.18
        fadeTop = 1 - p.fade * 0.04
        // The colour of the light: exposure, warmth and tint act before the film.
        let ev = pow(2, p.exposure * 1.5)
        gain = (
            ev * (1 + 0.30 * p.warmth) * (1 + 0.08 * p.tint),
            ev * (1 - 0.16 * p.tint),
            ev * (1 - 0.34 * p.warmth) * (1 + 0.08 * p.tint)
        )
    }

    /// Maps an sRGB colour (components 0...1) to the finished sRGB colour.
    public func transform(_ r: Double, _ g: Double, _ b: Double) -> (Double, Double, Double) {
        develop(Self.toLinear(r), Self.toLinear(g), Self.toLinear(b))
    }

    /// The same, from linear light.
    func develop(_ r: Double, _ g: Double, _ b: Double) -> (Double, Double, Double) {
        var er = r * gain.0, eg = g * gain.1, eb = b * gain.2
        let held = skin > 0 ? skin * SkinTone.likeness(r, g, b) : 0
        if let mono {
            let v = er * mono[0] + eg * mono[1] + eb * mono[2]
            er = v; eg = v; eb = v
        } else if density > 0 {
            let mx = max(er, eg, eb)
            if mx > 0 {
                let saturation = (mx - min(er, eg, eb)) / mx
                let k = pow(2, -density * saturation * saturation)
                er *= k; eg *= k; eb *= k
            }
        }
        if held > 0 {
            let k = pow(2, held * SkinTone.stops * SkinTone.shade(0.2126 * r + 0.7152 * g + 0.0722 * b))
            er *= k; eg *= k; eb *= k
        }
        // A little lens flare keeps the logarithm finite in pure colours.
        let l0 = log(er + Self.flare) / Self.ln2
        let l1 = log(eg + Self.flare) / Self.ln2
        let l2 = log(eb + Self.flare) / Self.ln2
        func finish(_ curve: Curve, _ mixed: Double, _ own: Double) -> Double {
            let x = mixed + (own - mixed) * held * SkinTone.own
            let y = Self.toSRGB(min(max(curve.value(x), 0), 1))
            return fade + y * (fadeTop - fade)
        }
        return (
            finish(red, m[0] * l0 + m[1] * l1 + m[2] * l2, l0),
            finish(green, m[3] * l0 + m[4] * l1 + m[5] * l2, l1),
            finish(blue, m[6] * l0 + m[7] * l1 + m[8] * l2, l2)
        )
    }

    /// The response as RGBA float data in the layout `CIColorCube` expects
    /// (red varies fastest), for sRGB-encoded input.
    public func cube(dimension: Int = 33) -> [Float] {
        let axis = (0..<dimension).map { Self.toLinear(Double($0) / Double(dimension - 1)) }
        var data = [Float]()
        data.reserveCapacity(dimension * dimension * dimension * 4)
        for b in axis {
            for g in axis {
                for r in axis {
                    let c = develop(r, g, b)
                    data.append(Float(c.0))
                    data.append(Float(c.1))
                    data.append(Float(c.2))
                    data.append(1)
                }
            }
        }
        return data
    }

    public static func toLinear(_ v: Double) -> Double { v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4) }
    public static func toSRGB(_ v: Double) -> Double { v <= 0.0031308 ? v * 12.92 : 1.055 * pow(v, 1 / 2.4) - 0.055 }
}

/// SplitMix64: the same random sequence in Swift and Kotlin for a seed.
public struct FilmRandom: Sendable {
    private var state: UInt64

    public init(seed: UInt64) { state = seed }

    public mutating func nextBits() -> UInt64 {
        state &+= 0x9E3779B97F4A7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58476D1CE4E5B9
        z = (z ^ (z >> 27)) &* 0x94D049BB133111EB
        return z ^ (z >> 31)
    }

    /// Uniform in 0..<1.
    public mutating func next() -> Double {
        Double(nextBits() >> 11) / Double(UInt64(1) << 53)
    }
}

/// Light that reaches the film without coming from the scene, or fails to.
public enum FilmLight {
    /// Linear red, green and blue of the halo close to a light and further out.
    public static let haloNear = [1.0, 0.30, 0.05]
    public static let haloFar = [1.0, 0.10, 0.02]
    /// Gaussian radii of the two halos, in pixels of a 1080 px image.
    public static let haloNearSigma = 5.0
    public static let haloFarSigma = 20.0
    /// Linear luminance where halation starts.
    public static let haloThreshold = 0.55
    /// Strengths at halation 1.
    public static let haloNearGain = 0.85
    public static let haloFarGain = 0.55
    /// Gaussian radius at softness 1, in pixels of a 1080 px image.
    public static let softSigma = 1.6

    public struct Leak: Sendable {
        /// 0 right, 1 left, 2 top, 3 bottom.
        let edge: Int
        let centre: Double, spread: Double, reach: Double, phase: Double
    }

    public static let leaks = [
        Leak(edge: 0, centre: 0.30, spread: 0.34, reach: 0.20, phase: 0.4),
        Leak(edge: 1, centre: 0.72, spread: 0.36, reach: 0.17, phase: 2.1),
        Leak(edge: 2, centre: 0.80, spread: 0.30, reach: 0.18, phase: 4.0),
        Leak(edge: 3, centre: 0.22, spread: 0.60, reach: 0.15, phase: 5.2)
    ]

    /// Leak exposure at a point, normalised with a top-left origin: linear RGB
    /// to screen over the scene.
    public static func leak(style: Int, amount: Double, u: Double, v: Double) -> (Double, Double, Double) {
        let s = leaks[((style % leaks.count) + leaks.count) % leaks.count]
        let d: Double
        switch s.edge {
        case 0: d = 1 - u
        case 1: d = u
        case 2: d = v
        default: d = 1 - v
        }
        let t = s.edge < 2 ? v : u
        let wobble = 0.045 * sin(6.2 * t + s.phase) + 0.02 * sin(14 * t + 2 * s.phase)
        let fall = exp(-pow(max(d + wobble, 0) / s.reach, 1.4))
        let along = (t - s.centre) / s.spread
        let a = fall * (0.25 + 0.75 * exp(-along * along)) * min(max(amount, 0), 1)
        // Red saturates first, then orange, then a yellow-white core.
        return (min(1, a * 1.1), a * a * 0.62, a * a * a * a * 0.30)
    }

    /// Lens fall-off (a gentle cos⁴ shape): the share of light kept at squared
    /// distance `r2`, which is 1 in the corners.
    public static func falloff(_ amount: Double, r2: Double) -> Double {
        let k = 1 + 1.1 * amount * r2
        return 1 / (k * k)
    }
}

/// Grain as a tileable texture of clumped crystals, one plane per colour
/// layer, zero mean and unit variance. Built once.
public enum FilmGrain {
    public static let size = 512
    /// Values are limited to ± this many standard deviations.
    public static let limit: Float = 3

    /// Interleaved RGB.
    public static let tile: [Float] = build()

    /// Standard deviation of the soft-light layer blended before the film
    /// curve. Soft light fades towards black and white, so grain lives in the
    /// midtones, as it does on a print.
    public static func amplitude(_ amount: Double, cell: Double) -> Double {
        // Below one pixel per crystal, averaging hides grain; thumbnails stay clean.
        min(max(amount, 0), 1) * 0.12 * min(1, cell)
    }

    /// Pixels per grain cell for an image whose longest side is `scale` × 1080.
    public static func cell(scale: Double, size: Double) -> Double {
        0.85 * scale * min(max(size, 0.5), 2)
    }

    /// The two weights (shared, per layer) for a chroma amount, keeping the variance at 1.
    public static func weights(chroma: Double) -> (shared: Double, own: Double) {
        let c = min(max(chroma, 0), 1)
        let norm = 1 / ((1 - c) * (1 - c) + c * c).squareRoot()
        return ((1 - c) * norm, c * norm)
    }

    /// The tile as RGBA bytes for the GPU: 0.5 is zero, ±0.5 is ±`limit` deviations.
    public static func tileBytes() -> [UInt8] {
        let count = size * size
        var bytes = [UInt8](repeating: 255, count: count * 4)
        tile.withUnsafeBufferPointer { source in
            bytes.withUnsafeMutableBufferPointer { out in
                let src = source.baseAddress!, dst = out.baseAddress!
                let k = 255 * 0.5 / limit
                var i = 0
                while i < count {
                    dst[i &* 4] = UInt8(src[i &* 3] * k + 128)
                    dst[i &* 4 &+ 1] = UInt8(src[i &* 3 &+ 1] * k + 128)
                    dst[i &* 4 &+ 2] = UInt8(src[i &* 3 &+ 2] * k + 128)
                    i &+= 1
                }
            }
        }
        return bytes
    }

    // These loops visit millions of values, so they use plain pointers and
    // `while`: ranges, closures and array subscripts cost seconds in an
    // unoptimised build, on the first film preview.

    private static func build() -> [Float] {
        let count = size * size
        var out = [Float](repeating: 0, count: count * 3)
        out.withUnsafeMutableBufferPointer { buffer in
            let out = buffer.baseAddress!
            for channel in 0..<3 {
                let grain = layer(channel)
                grain.withUnsafeBufferPointer { values in
                    let grain = values.baseAddress!
                    var sum = 0.0, squares = 0.0
                    var i = 0
                    while i < count {
                        sum += Double(grain[i])
                        squares += Double(grain[i] * grain[i])
                        i &+= 1
                    }
                    let mean = sum / Double(count)
                    let sd = (squares / Double(count) - mean * mean).squareRoot()
                    let low = -limit, high = limit
                    i = 0
                    while i < count {
                        let v = Float((Double(grain[i]) - mean) / sd)
                        out[i &* 3 &+ channel] = v < low ? low : (v > high ? high : v)
                        i &+= 1
                    }
                }
            }
        }
        return out
    }

    /// One colour layer before normalising: fine crystals plus soft clumps.
    private static func layer(_ channel: Int) -> [Float] {
        let count = size * size
        var random = FilmRandom(seed: 0x4155 + UInt64(channel) * 7919)
        var white = [Float](repeating: 0, count: count)
        white.withUnsafeMutableBufferPointer { buffer in
            let white = buffer.baseAddress!
            var i = 0
            while i < count {
                white[i] = Float(random.next() - 0.5)
                i &+= 1
            }
        }
        var grain = wrapBlur(white, sigma: 0.6)
        let clump = wrapBlur(white, sigma: 1.5)
        grain.withUnsafeMutableBufferPointer { a in
            clump.withUnsafeBufferPointer { b in
                let grain = a.baseAddress!, clump = b.baseAddress!
                var i = 0
                while i < count {
                    grain[i] += 0.8 * clump[i]
                    i &+= 1
                }
            }
        }
        return grain
    }

    /// A separable Gaussian that wraps at the edges.
    private static func wrapBlur(_ source: [Float], sigma: Double) -> [Float] {
        let r = Int((sigma * 2.5).rounded(.up))
        var kernel = (-r...r).map { Float(exp(-Double($0 * $0) / (2 * sigma * sigma))) }
        let total = kernel.reduce(0, +)
        kernel = kernel.map { $0 / total }
        // Each pass blurs along rows and transposes, so two passes blur both ways.
        return blurRowsTransposed(blurRowsTransposed(source, kernel: kernel, radius: r), kernel: kernel, radius: r)
    }

    private static func blurRowsTransposed(_ source: [Float], kernel: [Float], radius: Int) -> [Float] {
        let n = size, mask = size - 1, taps = 2 * radius + 1
        var out = [Float](repeating: 0, count: n * n)
        source.withUnsafeBufferPointer { s in
            kernel.withUnsafeBufferPointer { k in
                out.withUnsafeMutableBufferPointer { o in
                    let kernel = k.baseAddress!
                    var y = 0
                    while y < n {
                        let row = s.baseAddress! + y &* n
                        let column = o.baseAddress! + y
                        var x = 0
                        while x < n {
                            var acc: Float = 0
                            var i = 0
                            while i < taps {
                                acc += row[(x &+ i &- radius) & mask] * kernel[i]
                                i &+= 1
                            }
                            column[x &* n] = acc
                            x &+= 1
                        }
                        y &+= 1
                    }
                }
            }
        }
        return out
    }
}

/// Dust, hairs and scratches: marks on the negative, so they print light.
public enum FilmDust {
    /// Opacity of a mark at its core.
    public static let opacity = 0.8
    /// The sRGB colour of a mark.
    public static let colour = [0.97, 0.95, 0.90]

    /// A coverage plane (0...255, top row first) whose longest side is at most 1080.
    public struct Plane: Equatable, Sendable {
        public let width: Int
        public let height: Int
        public fileprivate(set) var data: [UInt8]

        /// The marks as premultiplied RGBA: colour × coverage, with the coverage as alpha.
        public func premultipliedRGBA() -> [UInt8] {
            let count = data.count
            var bytes = [UInt8](repeating: 0, count: count * 4)
            data.withUnsafeBufferPointer { source in
                bytes.withUnsafeMutableBufferPointer { out in
                    guard let src = source.baseAddress, let dst = out.baseAddress else { return }
                    var i = 0
                    while i < count {
                        if src[i] > 0 {
                            let a = Double(src[i]) * FilmDust.opacity
                            for c in 0..<3 { dst[i &* 4 &+ c] = UInt8(a * FilmDust.colour[c]) }
                            dst[i &* 4 &+ 3] = UInt8(a)
                        }
                        i &+= 1
                    }
                }
            }
            return bytes
        }

        mutating func dot(_ cx: Double, _ cy: Double, radius: Double, strength: Double) {
            // Marks thinner than a pixel fade instead of growing.
            let r = max(radius, 0.5)
            let v = strength * min(1, radius / 0.5)
            let y0 = max(0, Int((cy - r - 1).rounded(.down))), y1 = min(height - 1, Int((cy + r + 1).rounded(.up)))
            let x0 = max(0, Int((cx - r - 1).rounded(.down))), x1 = min(width - 1, Int((cx + r + 1).rounded(.up)))
            guard y0 <= y1, x0 <= x1 else { return }
            for y in y0...y1 {
                for x in x0...x1 {
                    let dx = Double(x) + 0.5 - cx, dy = Double(y) + 0.5 - cy
                    let cover = min(max(r + 0.5 - (dx * dx + dy * dy).squareRoot(), 0), 1) * v
                    let q = UInt8(cover * 255 + 0.5)
                    if q > data[y * width + x] { data[y * width + x] = q }
                }
            }
        }
    }

    public static func plane(imageWidth: Int, imageHeight: Int, amount: Double, seed: UInt64) -> Plane {
        let k = min(1, 1080 / Double(max(imageWidth, imageHeight, 1)))
        let w = max(1, Int((Double(imageWidth) * k).rounded(.down)))
        let h = max(1, Int((Double(imageHeight) * k).rounded(.down)))
        var plane = Plane(width: w, height: h, data: [UInt8](repeating: 0, count: w * h))
        let s = Double(max(w, h)) / 1080
        let a = min(max(amount, 0), 1)
        var random = FilmRandom(seed: seed ^ 0x44757374)
        let width = Double(w), height = Double(h)

        for _ in 0..<Int(a * 70 + 0.5) {
            let x = random.next() * width
            let y = random.next() * height
            let size = random.next()
            plane.dot(x, y, radius: (0.5 + 1.7 * size * size * size) * s, strength: 0.35 + 0.65 * random.next())
        }
        for _ in 0..<Int(a * 7 + 0.5) {
            // A hair: a short curve that bends as it goes.
            var x = random.next() * width
            var y = random.next() * height
            var angle = random.next() * 2 * Double.pi
            let bend = (random.next() - 0.5) * 0.09
            let steps = 25 + Int(random.next() * 60)
            let strength = 0.3 + 0.4 * random.next()
            for _ in 0..<steps {
                plane.dot(x, y, radius: 0.55 * s, strength: strength)
                x += cos(angle) * s
                y += sin(angle) * s
                angle += bend
            }
        }
        for _ in 0..<Int(a * 2.4) {
            // A scratch from the film transport: long, thin and nearly vertical.
            let x0 = random.next() * width
            let lean = (random.next() - 0.5) * 0.01
            let top = random.next() * 0.4 * height
            let bottom = height - random.next() * 0.4 * height
            let strength = 0.18 + 0.22 * random.next()
            var y = top
            while y < bottom {
                plane.dot(x0 + (y - top) * lean, y, radius: 0.4 * s, strength: strength * (0.6 + 0.4 * abs(sin(y * 0.021 / s))))
                y += max(0.5, s)
            }
        }
        return plane
    }
}
