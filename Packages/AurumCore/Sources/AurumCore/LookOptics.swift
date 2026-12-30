import Foundation

/// What stands between the scene and the picture besides film: glass on the
/// lens, light in the air, a tape signal, a screen. A look that carries optics
/// also carries a `FilmStock`, which gives it its colour.
///
/// Order: geometry (facets, ghost, split, tape signal) → light (mist, gel,
/// bloom, star, veil, spectrum) → the film's response → screen (lines,
/// phosphor) and tape noise → frame. Every size is relative to the picture.
/// All amounts are 0...1. Mirrors `LookOptics.kt`; change both together.
public struct LookOptics: Codable, Equatable, Hashable, Sendable {
    /// Red, green and blue drift apart towards the edges, as through a cheap prism.
    public var split: Double = 0
    /// Opacity of two pale copies, one to each side.
    public var ghost: Double = 0
    /// Opacity of six facets around the centre that repeat the subject.
    public var facets: Double = 0

    /// A video signal keeps brightness sharper than colour: how far colour runs sideways.
    public var smear: Double = 0
    /// The bright and dark outline a sharpening circuit draws around edges.
    public var ringing: Double = 0
    /// A second, fainter picture to the right, as on a copied tape.
    public var echo: Double = 0
    /// Bands that slip sideways where the tape is not tracked.
    public var tear: Double = 0
    /// White dashes in the slipped bands and along the bottom edge.
    public var tapeNoise: Double = 0

    /// Share of a blurred copy mixed into the light: diffusion.
    public var mist: Double = 0
    /// The same towards the edges only.
    public var edgeBlur: Double = 0
    /// 0.3...3, relative radius of the blurred copy.
    public var mistSize: Double = 1
    /// Light spilling from everything brighter than `bloomThreshold`.
    public var bloom: Double = 0
    public var bloomSize: Double = 1
    /// Linear luminance where bloom starts.
    public var bloomThreshold: Double = 0.35
    public var bloomTint: [Double] = [1, 1, 1]
    /// Four-point crosses on small bright lights.
    public var star: Double = 0
    /// Lit air: hides contrast and adds its own colour.
    public var veil: Double = 0
    public var veilTint: [Double] = [1, 1, 1]
    /// Where the air is thickest: 0 even, 1 top, 2 left side, 3 edges.
    public var veilShape: Int = 0
    /// A rainbow band across the lower corner.
    public var spectrum: Double = 0
    /// Two coloured lights, one from each side.
    public var gel: Double = 0
    public var gelLeft: [Double] = [1, 1, 1]
    public var gelRight: [Double] = [1, 1, 1]

    /// Dark lines between the picture's rows.
    public var lines: Double = 0
    /// Red, green and blue stripes of a picture tube.
    public var phosphor: Double = 0
    /// 0 none, 1 thin black bars at the sides, 2 rounded corners.
    public var frame: Int = 0

    public init() {}

    enum CodingKeys: String, CodingKey {
        case split, ghost, facets, smear, ringing, echo, tear, tapeNoise
        case mist, edgeBlur, mistSize, bloom, bloomSize, bloomThreshold, bloomTint, star
        case veil, veilTint, veilShape, spectrum, gel, gelLeft, gelRight, lines, phosphor, frame
    }

    /// Missing keys take their default. A colour without three values is an error, because the renderer indexes it.
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        func number(_ k: CodingKeys, _ fallback: Double = 0) throws -> Double {
            try c.decodeIfPresent(Double.self, forKey: k) ?? fallback
        }
        func colour(_ k: CodingKeys) throws -> [Double] {
            guard let v = try c.decodeIfPresent([Double].self, forKey: k) else { return [1, 1, 1] }
            guard v.count == 3 else {
                throw DecodingError.dataCorruptedError(forKey: k, in: c, debugDescription: "expected 3 values")
            }
            return v
        }
        split = try number(.split)
        ghost = try number(.ghost)
        facets = try number(.facets)
        smear = try number(.smear)
        ringing = try number(.ringing)
        echo = try number(.echo)
        tear = try number(.tear)
        tapeNoise = try number(.tapeNoise)
        mist = try number(.mist)
        edgeBlur = try number(.edgeBlur)
        mistSize = try number(.mistSize, 1)
        bloom = try number(.bloom)
        bloomSize = try number(.bloomSize, 1)
        bloomThreshold = try number(.bloomThreshold, 0.35)
        bloomTint = try colour(.bloomTint)
        star = try number(.star)
        veil = try number(.veil)
        veilTint = try colour(.veilTint)
        veilShape = try c.decodeIfPresent(Int.self, forKey: .veilShape) ?? 0
        spectrum = try number(.spectrum)
        gel = try number(.gel)
        gelLeft = try colour(.gelLeft)
        gelRight = try colour(.gelRight)
        lines = try number(.lines)
        phosphor = try number(.phosphor)
        frame = try c.decodeIfPresent(Int.self, forKey: .frame) ?? 0
    }

    /// Something of its own lies across the picture, whatever the picture shows.
    public var crossesPicture: Bool { spectrum > 0 || tear > 0 }
    public var hasTape: Bool { smear > 0 || ringing > 0 || echo > 0 || tear > 0 }
    public var bendsPicture: Bool { split > 0 || ghost > 0 || facets > 0 || hasTape }
    public var hasScreen: Bool { lines > 0 || phosphor > 0 }
    public var lightsAir: Bool { mist > 0 || edgeBlur > 0 || bloom > 0 || star > 0 || veil > 0 || spectrum > 0 || gel > 0 }

    /// The geometry follows the look's strength, so a weak look is not two pictures over each other.
    public func bent(by amount: Double) -> LookOptics {
        var o = self
        o.split *= amount
        o.ghost *= amount
        o.facets *= amount
        o.smear *= amount
        o.ringing *= amount
        o.echo *= amount
        o.tear *= amount
        return o
    }
}

/// The numbers and shapes of `LookOptics`, shared by both apps. Coordinates are 0...1 with a top-left origin.
public enum Optics {
    /// Gaussian radii in pixels of a 1080 px image, at size 1.
    public static let mistSigma = 14.0
    public static let bloomNearSigma = 9.0
    public static let bloomFarSigma = 38.0
    public static let bloomNearGain = 0.55
    public static let bloomFarGain = 0.65

    /// At most this many lights become stars, so the picture is not covered in crosses.
    public static let maxStars = 12
    /// Longest side of the plane the lights are looked for on.
    public static let starSide = 270
    /// Longest side of the plane the stars are drawn on.
    public static let starPlaneSide = 1080
    /// Direction of the first arm; the other is square to it.
    public static let starAngle = 0.35

    /// Colour drift at the corner for split 1, as a share of the half diagonal.
    public static let split = 0.022
    /// Offset of the pale copies as a share of the longest side: right and slightly down.
    public static let ghostX = 0.050
    public static let ghostY = 0.012

    public static let facets = 6
    /// Distance from the centre to a facet's edge and how far it moves the picture, in half sides.
    public static let facetInner = 0.76
    public static let facetShift = 0.60
    public static let facetFeather = 0.035

    /// Tape sizes in pixels of a 1080 px image.
    public static let smearRadius = 17.0
    public static let smearShift = 10.0
    /// Tape keeps brightness sharper than colour, but not sharp.
    public static let lumaRadius = 1.5
    public static let ringRadius = 3.0
    public static let ringGain = 1.9
    public static let echoShift = 17.0
    public static let echoGain = 0.45

    /// Rows of the screen over the picture's height.
    public static let rows = 150.0

    /// Unit vector of facet `k`.
    public static func facetNormal(_ k: Int) -> (x: Double, y: Double) {
        let a = (Double(k) + 0.5) * 2 * Double.pi / Double(facets)
        return (cos(a), sin(a))
    }

    private static let normals = (0..<facets).map(facetNormal)

    /// The facet a point lies in and how much of it shows there. `x`, `y` run from -1 to 1.
    public static func facet(_ x: Double, _ y: Double) -> (index: Int, share: Double) {
        var best = 0
        var d = -1e9
        for k in 0..<facets {
            let v = x * normals[k].x + y * normals[k].y
            if v > d { d = v; best = k }
        }
        return (best, smooth((d - facetInner) / facetFeather + 0.5))
    }

    /// How strongly the pale copies show at `x`, `y` (-1...1): least in the middle, where the subject is.
    public static func ghost(_ amount: Double, _ x: Double, _ y: Double) -> Double {
        amount * (0.22 + 0.38 * smooth((hypotenuse(x, y) - 0.15) / 0.65))
    }

    /// Share of the blurred copy at a point.
    public static func mist(_ o: LookOptics, u: Double, v: Double) -> Double {
        let x = 2 * u - 1, y = 2 * v - 1
        let edge = smooth((((x * x + y * y) / 2).squareRoot() - 0.38) / 0.5) * o.edgeBlur
        return 1 - (1 - o.mist) * (1 - edge)
    }

    /// A small light that gets a cross: its place and its strength, 0...1.
    public struct Star: Equatable, Sendable {
        public let u: Double
        public let v: Double
        public let strength: Double
    }

    /// The brightest small lights of a picture, given its linear luminance on a
    /// plane of at most `starSide`. Broad bright areas (sky, windows) are no
    /// stars, and two stars never sit on top of each other.
    public static func stars(luma: [Float], width w: Int, height h: Int) -> [Star] {
        let bright = luma.map { smooth((Double($0) - 0.30) / 0.55) }
        // Summed areas give the brightness around a pixel in constant time.
        var sums = [Double](repeating: 0, count: (w + 1) * (h + 1))
        for y in 0..<h {
            var row = 0.0
            for x in 0..<w {
                row += bright[y * w + x]
                sums[(y + 1) * (w + 1) + x + 1] = sums[y * (w + 1) + x + 1] + row
            }
        }
        let longest = Double(max(w, h))
        let r = max(2, Int(longest * 0.035 + 0.5))
        var score = [Double](repeating: 0, count: w * h)
        for y in 0..<h {
            let y0 = max(0, y - r) * (w + 1), y1 = min(h, y + r + 1) * (w + 1)
            for x in 0..<w {
                let x0 = max(0, x - r), x1 = min(w, x + r + 1)
                let area = sums[y1 + x1] - sums[y0 + x1] - sums[y1 + x0] + sums[y0 + x0]
                let count = Double((x1 - x0) * ((y1 - y0) / (w + 1)))
                score[y * w + x] = bright[y * w + x] - 1.5 * area / count
            }
        }
        var out: [Star] = []
        let apart = longest * 0.11
        while out.count < maxStars {
            var best = -1
            var top = 0.25
            for i in score.indices where score[i] > top { top = score[i]; best = i }
            if best < 0 { break }
            let cx = best % w, cy = best / w
            out.append(Star(u: (Double(cx) + 0.5) / Double(w), v: (Double(cy) + 0.5) / Double(h), strength: min(1, top) * (1 - 0.045 * Double(out.count))))
            for y in max(0, Int(Double(cy) - apart))...min(h - 1, Int(Double(cy) + apart)) {
                for x in max(0, Int(Double(cx) - apart))...min(w - 1, Int(Double(cx) + apart))
                where hypotenuse(Double(x - cx), Double(y - cy)) <= apart {
                    score[y * w + x] = 0
                }
            }
        }
        return out
    }

    /// Light of the stars, 0...1, on a `w` by `h` plane: four tapering arms and a round core each.
    public static func starPlane(_ stars: [Star], amount: Double, width w: Int, height h: Int) -> [Float] {
        var out = [Float](repeating: 0, count: w * h)
        let s = Double(max(w, h)) / 1080
        let ca = cos(starAngle), sa = sin(starAngle)
        for star in stars {
            let cx = star.u * Double(w), cy = star.v * Double(h)
            let reach = (26 + 62 * star.strength * star.strength) * s
            let thin = 1.15 * max(s, 0.6)
            let far = reach * 3.2
            func arm(_ along: Double, _ across: Double) -> Double {
                if along > far { return 0 }
                // The arm narrows to its tip.
                let q = across / (thin * (1.6 - 1.1 * along / far))
                return q > 3 ? 0 : exp(-along / (reach * 0.62) - q * q) * (1 - along / far)
            }
            for y in max(0, Int(cy - far))...min(h - 1, Int(cy + far)) {
                for x in max(0, Int(cx - far))...min(w - 1, Int(cx + far)) {
                    let dx = Double(x) + 0.5 - cx, dy = Double(y) + 0.5 - cy
                    let a = abs(dx * ca + dy * sa), b = abs(dy * ca - dx * sa)
                    let d2 = dx * dx + dy * dy
                    let core = 0.55 * exp(-d2 / (2 * (4.5 * s) * (4.5 * s))) + 0.10 * exp(-d2 / (2 * (18 * s) * (18 * s)))
                    let v = (arm(a, b) + arm(b, a) + core) * star.strength * amount
                    if v < 0.002 { continue }
                    let i = y * w + x
                    out[i] = Float(1 - (1 - Double(out[i])) * (1 - min(v, 1)))
                }
            }
        }
        return out
    }

    /// A band of the picture, top and bottom as shares of its height, shifted by a share of its width.
    public struct Slip: Equatable, Sendable {
        public let top: Double
        public let bottom: Double
        public let shift: Double
    }

    /// Slipped bands of a badly tracked tape: a torn strip in the lower quarter and a nudge near the bottom.
    public static func slips(_ amount: Double) -> [Slip] {
        guard amount > 0 else { return [] }
        var out: [Slip] = []
        let n = 9.0
        for i in stride(from: 0.0, to: n, by: 1) {
            let bump = sin(Double.pi * (i + 0.5) / n)
            let jitter = 0.35 * sin(i * 2.4 + 0.7)
            out.append(Slip(top: 0.80 + 0.07 * i / n, bottom: 0.80 + 0.07 * (i + 1) / n, shift: amount * 0.075 * bump * (0.8 + jitter)))
        }
        for i in stride(from: 0.0, to: 4, by: 1) {
            out.append(Slip(top: 0.968 + 0.008 * i, bottom: 0.968 + 0.008 * (i + 1), shift: -amount * (0.02 + 0.022 * i)))
        }
        out.append(Slip(top: 0.22, bottom: 0.228, shift: amount * 0.018))
        return out
    }

    /// White dashes of a tape signal, a coverage plane like `FilmDust.plane`.
    public static func noise(imageWidth: Int, imageHeight: Int, amount: Double, seed: UInt64) -> FilmDust.Plane {
        let k = min(1, 1080 / Double(max(imageWidth, imageHeight, 1)))
        let w = max(1, Int(Double(imageWidth) * k))
        let h = max(1, Int(Double(imageHeight) * k))
        var data = [UInt8](repeating: 0, count: w * h)
        let s = Double(max(w, h)) / 1080
        var random = FilmRandom(seed: seed ^ 0x54617065)
        let a = min(max(amount, 0), 1)
        // Three in five in the torn strip, the rest along the bottom edge and scattered.
        for _ in 0..<Int(a * 210 + 0.5) {
            let place = random.next()
            let v: Double
            if place < 0.60 {
                v = 0.79 + 0.09 * random.next()
            } else if place < 0.93 {
                v = 0.965 + 0.035 * random.next()
            } else {
                v = random.next()
            }
            let x = random.next() * Double(w)
            let long = random.next()
            let length = (5 + 75 * long * long) * s
            let strength = 0.25 + 0.65 * random.next()
            let thick = max(1, Int(1.6 * s + 0.5))
            let y0 = Int(v * Double(h))
            for y in y0..<max(y0, min(h, y0 + thick)) {
                for px in Int(x)..<min(w, Int(x + length) + 1) {
                    // A dash starts hard and fades out, as a lost signal does.
                    let fade = min(max(1 - (Double(px) - x) / (length + 1), 0), 1)
                    let q = UInt8(strength * fade * 255 + 0.5)
                    if q > data[y * w + px] { data[y * w + px] = q }
                }
            }
        }
        return FilmDust.Plane(width: w, height: h, data: data)
    }

    /// Share of the light the air replaces at a point.
    public static func veil(shape: Int, amount: Double, u: Double, v: Double) -> Double {
        let k: Double
        switch shape {
        case 1: k = 0.30 + 0.85 * (1 - smooth(v / 0.95))
        case 2: k = 0.22 + exp(-square((u + 0.12) / 0.55) - square((v - 0.30) / 0.75))
        case 3: k = 0.45 + 0.75 * smooth((hypotenuse(u - 0.5, v - 0.5) - 0.22) / 0.45)
        default: k = 1
        }
        return min(max(amount * k, 0), 1)
    }

    /// Light of the rainbow band, linear RGB.
    public static func spectrum(_ amount: Double, u: Double, v: Double) -> (Double, Double, Double) {
        // Across the band (0 in its middle) and along it, from the lower left to the right edge.
        let nx = 0.52, ny = 0.854
        let across = (u - 0.5) * nx + (v - 0.86) * ny + 0.10 * (u - 0.5) * (u - 0.5)
        let along = (u - 0.5) * ny - (v - 0.86) * nx
        let fade = 0.35 + 0.65 * exp(-square((along + 0.25) / 0.42))
        func line(_ centre: Double, _ width: Double) -> Double { exp(-square((across - centre) / width)) }
        let a = amount * fade
        let violet = line(0.092, 0.032)
        // A wide pale flare carries the band, or it would look drawn on.
        let flare = 0.12 * exp(-square(across / 0.26))
        return (
            a * (0.95 * line(-0.056, 0.042) + 0.30 * violet + flare),
            a * (0.62 * line(0.000, 0.036) + flare * 0.9),
            a * (0.95 * line(0.056, 0.040) + 0.35 * violet + flare * 1.1)
        )
    }

    /// 0 where only the left light falls, 1 where only the right one does.
    public static func gelMix(u: Double, v: Double) -> Double { smooth((u + 0.18 * (v - 0.5) - 0.18) / 0.64) }

    /// Brightness of a screen row at `v`; the lines fade out when a row has too few pixels.
    public static func row(lines: Double, v: Double, height: Int) -> Double {
        grille(lines * 0.60 * visible(height), 0.5 + 0.5 * cos(2 * Double.pi * v * rows))
    }

    /// Brightness of one colour's stripes at `u`. Three stripes are as wide as a row is high.
    public static func stripe(phosphor: Double, u: Double, channel: Int, width: Int, height: Int) -> Double {
        let count = rows * Double(width) / Double(height)
        return grille(phosphor * 0.55 * visible(height), 0.5 + 0.5 * cos(2 * Double.pi * (u * count - Double(channel) / 3) + Double.pi))
    }

    /// Darkens by `depth` where `dark` is 1 and lifts the rest, as a set is turned up to make up for its mask.
    private static func grille(_ depth: Double, _ dark: Double) -> Double { (1 - depth * dark) / (1 - depth * 0.42) }

    private static func visible(_ height: Int) -> Double { min(max((Double(height) / rows - 1.6) / 1.6, 0), 1) }

    /// 1 inside the frame, 0 outside. `w` and `h` are the picture's size in pixels.
    public static func frame(style: Int, u: Double, v: Double, width w: Double, height h: Double) -> Double {
        switch style {
        case 1:
            let d = min(u, 1 - u) * w - 0.022 * w
            return smooth(d / max(1, 0.004 * w) + 0.5)
        case 2:
            // The bulge of a picture tube: sides bow slightly, corners are round.
            let x = abs(u - 0.5) * 2, y = abs(v - 0.5) * 2
            let side = min(w, h) / 2
            let r = 0.16 * side
            let hx = w / 2 * (1 - 0.012 * y * y) - 0.012 * side
            let hy = h / 2 * (1 - 0.012 * x * x) - 0.012 * side
            let qx = x * w / 2 - (hx - r)
            let qy = y * h / 2 - (hy - r)
            let d = hypotenuse(max(qx, 0), max(qy, 0)) + min(max(qx, qy), 0) - r
            return smooth(0.5 - d / max(1, 0.012 * side))
        default:
            return 1
        }
    }

    public static func smooth(_ t: Double) -> Double {
        let x = min(max(t, 0), 1)
        return x * x * (3 - 2 * x)
    }

    private static func square(_ x: Double) -> Double { x * x }
    private static func hypotenuse(_ x: Double, _ y: Double) -> Double { (x * x + y * y).squareRoot() }
}
