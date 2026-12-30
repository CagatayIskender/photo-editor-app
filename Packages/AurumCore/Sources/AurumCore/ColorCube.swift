import Foundation

/// Bakes per-colour HSL shifts, tone curves and split toning into a 3D colour
/// lookup table. One LUT lookup on the GPU then applies all three at once.
///
/// This lives in AurumCore (not the renderer) because it is pure maths: it is
/// unit-tested on Linux, and Android can port it line for line.
public enum ColorCube {
    /// Returns RGBA float data in the layout `CIColorCube` expects
    /// (red varies fastest, then green, then blue), or nil when the
    /// adjustments are neutral and no cube is needed.
    public static func make(for adjustments: AdjustmentSet, dimension: Int = 32) -> [Float]? {
        let hsl = adjustments.hsl
        let curves = adjustments.curves
        let split = adjustments.splitToning
        let hasSplit = split.shadowSaturation > 0 || split.highlightSaturation > 0
        guard !hsl.shifts.isEmpty || !curves.isIdentity || hasSplit else { return nil }

        let master = ToneCurveSampler(curves.master)
        let red = ToneCurveSampler(curves.red)
        let green = ToneCurveSampler(curves.green)
        let blue = ToneCurveSampler(curves.blue)
        let shadowRGB = rgb(hue: split.shadowHue, saturation: 1, lightness: 0.5)
        let highlightRGB = rgb(hue: split.highlightHue, saturation: 1, lightness: 0.5)

        var data = [Float]()
        data.reserveCapacity(dimension * dimension * dimension * 4)
        let maxIndex = Double(dimension - 1)
        for bi in 0..<dimension {
            for gi in 0..<dimension {
                for ri in 0..<dimension {
                    var r = Double(ri) / maxIndex
                    var g = Double(gi) / maxIndex
                    var b = Double(bi) / maxIndex

                    if !hsl.shifts.isEmpty {
                        (r, g, b) = applyHSL(r, g, b, hsl)
                    }
                    if !curves.isIdentity {
                        r = red.value(master.value(r))
                        g = green.value(master.value(g))
                        b = blue.value(master.value(b))
                    }
                    if hasSplit {
                        let luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
                        // Shadows weight falls from 1 at black; highlights rise to 1 at white.
                        // Balance moves the crossover point.
                        let pivot = 0.5 + split.balance * 0.25
                        let sw = max(0, 1 - luma / max(pivot, 0.01)) * split.shadowSaturation * 0.5
                        let hw = max(0, (luma - pivot) / max(1 - pivot, 0.01)) * split.highlightSaturation * 0.5
                        r = r + (shadowRGB.0 - 0.5) * sw + (highlightRGB.0 - 0.5) * hw
                        g = g + (shadowRGB.1 - 0.5) * sw + (highlightRGB.1 - 0.5) * hw
                        b = b + (shadowRGB.2 - 0.5) * sw + (highlightRGB.2 - 0.5) * hw
                    }
                    data.append(Float(clamp01(r)))
                    data.append(Float(clamp01(g)))
                    data.append(Float(clamp01(b)))
                    data.append(1)
                }
            }
        }
        return data
    }

    // MARK: HSL

    /// Centre hue (degrees) of each band, in order round the wheel.
    private static let bandCentres: [Double] = [0, 30, 60, 120, 180, 225, 270, 315]
    private static let bands = Array(HSLAdjustments.Band.allCases.enumerated())

    public static func centre(of band: HSLAdjustments.Band) -> Double {
        bands.first { $0.element == band }.map { bandCentres[$0.offset] } ?? 0
    }

    /// How much a hue belongs to a band: 1 at its centre, falling smoothly to 0
    /// at the next centre on either side. The weights of a hue always add up to
    /// 1, so changing one colour leaves its neighbours' own colour alone.
    public static func weight(hue: Double, of band: HSLAdjustments.Band) -> Double {
        bands.first { $0.element == band }.map { weight(hue: hue, index: $0.offset) } ?? 0
    }

    private static func weight(hue: Double, index i: Int) -> Double {
        let n = bandCentres.count
        // From the band's centre upwards, 0..<360.
        let up = turn(hue - bandCentres[i])
        let toNext = turn(bandCentres[(i + 1) % n] - bandCentres[i])
        if up < toNext { return 1 - smooth(up / toNext) }
        let toLast = turn(bandCentres[i] - bandCentres[(i + n - 1) % n])
        let down = 360 - up
        return down < toLast ? 1 - smooth(down / toLast) : 0
    }

    private static func turn(_ degrees: Double) -> Double {
        let t = degrees.truncatingRemainder(dividingBy: 360)
        return t < 0 ? t + 360 : t
    }

    private static func smooth(_ t: Double) -> Double {
        let c = clamp01(t)
        return c * c * (3 - 2 * c)
    }

    /// The colour of the mix that a colour in the photo belongs to; nil when it is too grey to tell.
    public static func band(_ r: Double, _ g: Double, _ b: Double) -> HSLAdjustments.Band? {
        guard max(r, g, b) - min(r, g, b) >= 0.05 else { return nil }
        let hue = hslFrom(r, g, b).0
        return bands.max { weight(hue: hue, index: $0.offset) < weight(hue: hue, index: $1.offset) }?.element
    }

    /// A band's own colour after its shift, for showing it on a control.
    public static func sample(of band: HSLAdjustments.Band, _ hsl: HSLAdjustments = HSLAdjustments()) -> (Double, Double, Double) {
        let c = rgb(hue: centre(of: band), saturation: 0.52, lightness: 0.54)
        return applyHSL(c.0, c.1, c.2, hsl)
    }

    /// A pure hue at the strength the tint controls show it.
    public static func swatch(hue: Double, saturation: Double = 0.5, lightness: Double = 0.54) -> (Double, Double, Double) {
        rgb(hue: hue, saturation: saturation, lightness: lightness)
    }

    static func applyHSL(_ r: Double, _ g: Double, _ b: Double, _ hsl: HSLAdjustments) -> (Double, Double, Double) {
        var (h, s, l) = hslFrom(r, g, b)
        guard s > 0.0001 else { return (r, g, b) } // greys have no hue to shift
        var dh = 0.0, ds = 0.0, dl = 0.0
        for (i, band) in bands {
            guard let shift = hsl.shifts[band.rawValue] else { continue }
            let w = weight(hue: h, index: i)
            dh += shift.hue * w * 30          // up to ±30°
            ds += shift.saturation * w
            dl += shift.luminance * w * 0.6
        }
        h = turn(h + dh)
        s = clamp01(s * (1 + ds))
        // Greys and near-whites barely move, or a pale sky would break into patches.
        dl *= smooth((max(r, g, b) - min(r, g, b)) / 0.25)
        // Towards white or black by a share of the way there, so nothing is cut off.
        l += dl * (dl > 0 ? 1 - l : l)
        return rgb(hue: h, saturation: s, lightness: l)
    }

    static func hslFrom(_ r: Double, _ g: Double, _ b: Double) -> (Double, Double, Double) {
        let maxV = max(r, g, b), minV = min(r, g, b)
        let l = (maxV + minV) / 2
        let d = maxV - minV
        guard d > 0 else { return (0, 0, l) }
        let s = l > 0.5 ? d / (2 - maxV - minV) : d / (maxV + minV)
        var h: Double
        if maxV == r { h = (g - b) / d + (g < b ? 6 : 0) }
        else if maxV == g { h = (b - r) / d + 2 }
        else { h = (r - g) / d + 4 }
        h *= 60
        return (h, s, l)
    }

    static func rgb(hue: Double, saturation s: Double, lightness l: Double) -> (Double, Double, Double) {
        guard s > 0 else { return (l, l, l) }
        let q = l < 0.5 ? l * (1 + s) : l + s - l * s
        let p = 2 * l - q
        let h = hue / 360
        func channel(_ t0: Double) -> Double {
            var t = t0
            if t < 0 { t += 1 }
            if t > 1 { t -= 1 }
            if t < 1.0 / 6 { return p + (q - p) * 6 * t }
            if t < 0.5 { return q }
            if t < 2.0 / 3 { return p + (q - p) * (2.0 / 3 - t) * 6 }
            return p
        }
        return (channel(h + 1.0 / 3), channel(h), channel(h - 1.0 / 3))
    }

    static func clamp01(_ v: Double) -> Double { min(max(v, 0), 1) }
}

/// A tone curve drawn smoothly through its points, with implicit (0, 0) and
/// (1, 1) ends. Between two points it never goes above or below both (Steffen's
/// monotone cubic), so a curve can't overshoot what was drawn.
public struct ToneCurveSampler: Sendable {
    let points: [CurvePoint]
    private let slopes: [Double]
    private let isIdentity: Bool

    public init(_ points: [CurvePoint]) {
        var pts = points.map { CurvePoint(x: ColorCube.clamp01($0.x), y: ColorCube.clamp01($0.y)) }
        if !pts.contains(where: { $0.x == 0 }) { pts.append(CurvePoint(x: 0, y: 0)) }
        if !pts.contains(where: { $0.x == 1 }) { pts.append(CurvePoint(x: 1, y: 1)) }
        var p: [CurvePoint] = []
        for point in pts.sorted(by: { $0.x < $1.x }) where p.last?.x != point.x { p.append(point) }
        self.points = p
        isIdentity = p.allSatisfy { $0.x == $0.y }
        let n = p.count
        let width = (0..<n - 1).map { p[$0 + 1].x - p[$0].x }
        let rise = (0..<n - 1).map { (p[$0 + 1].y - p[$0].y) / width[$0] }
        slopes = (0..<n).map { i in
            if n == 2 { return rise[0] }
            if i == 0 { return Self.end(near: rise[0], far: rise[1], width[0], width[1]) }
            if i == n - 1 { return Self.end(near: rise[n - 2], far: rise[n - 3], width[n - 2], width[n - 3]) }
            let a = rise[i - 1], b = rise[i]
            guard a * b > 0 else { return 0 }
            let mean = (a * width[i] + b * width[i - 1]) / (width[i - 1] + width[i])
            let size = min(min(abs(a), abs(b)) * 2, abs(mean))
            return a < 0 ? -size : size
        }
    }

    private static func end(near: Double, far: Double, _ nearWidth: Double, _ farWidth: Double) -> Double {
        let t = nearWidth / (nearWidth + farWidth)
        let slope = near * (1 + t) - far * t
        if slope * near <= 0 { return 0 }
        return abs(slope) > 2 * abs(near) ? 2 * near : slope
    }

    public func value(_ x: Double) -> Double {
        if isIdentity { return x }
        if x <= 0 { return points[0].y }
        if x >= 1 { return points[points.count - 1].y }
        var i = 0
        while points[i + 1].x < x { i += 1 }
        let a = points[i], b = points[i + 1]
        let h = b.x - a.x
        let t = (x - a.x) / h
        let u = 1 - t
        let rising = a.y * (1 + 2 * t) * u * u + slopes[i] * h * t * u * u
        let y = rising + b.y * t * t * (3 - 2 * t) - slopes[i + 1] * h * t * t * u
        return ColorCube.clamp01(y)
    }
}
