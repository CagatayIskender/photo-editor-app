import Foundation

// What the fine colour controls (colour mix, curve, split tone) do to the
// saved adjustments. Android's `FineColour.kt` is a port of this, line for line.

/// The groups of the Adjust tool, with the controls in each.
public enum AdjustmentGroup: String, CaseIterable, Sendable {
    case light, colour, detail, film

    public var displayName: String {
        switch self {
        case .light: return "Light"
        case .colour: return "Colour"
        case .detail: return "Detail"
        case .film: return "Film"
        }
    }

    public var controls: [AdjustmentControl] {
        switch self {
        case .light: return [.exposure, .brightness, .contrast, .highlights, .shadows, .whites, .blacks]
        case .colour: return [.warmth, .tint, .saturation, .vibrance]
        case .detail: return [.sharpness, .clarity, .structure]
        case .film: return [.grain, .fade, .vignette]
        }
    }

    /// The fine controls that open from this group.
    public var tools: [ColourTool] {
        switch self {
        case .light: return [.curve]
        case .colour: return [.mix, .splitTone]
        default: return []
        }
    }
}

/// A control with a screen of its own inside Adjust.
public enum ColourTool: String, CaseIterable, Sendable {
    case mix, curve, splitTone

    public var displayName: String {
        switch self {
        case .mix: return "Colour mix"
        case .curve: return "Curve"
        case .splitTone: return "Split tone"
        }
    }

    public func isChanged(in a: AdjustmentSet) -> Bool {
        switch self {
        case .mix: return !a.hsl.shifts.isEmpty
        case .curve: return !a.curves.isIdentity
        case .splitTone: return a.splitToning.strength > 0
        }
    }

    /// Takes off what this tool did.
    public func reset(_ a: inout AdjustmentSet) {
        switch self {
        case .mix: a.hsl = HSLAdjustments()
        case .curve: a.curves = ToneCurves()
        case .splitTone: a.splitToning = SplitToning()
        }
    }
}

// MARK: - Colour mix

/// What can be changed about one colour.
public enum MixProperty: String, CaseIterable, Sendable {
    case hue, saturation, lightness

    public var displayName: String {
        switch self {
        case .hue: return "Hue"
        case .saturation: return "Saturation"
        case .lightness: return "Lightness"
        }
    }

    private var key: WritableKeyPath<HSLAdjustments.Shift, Double> {
        switch self {
        case .hue: return \.hue
        case .saturation: return \.saturation
        case .lightness: return \.luminance
        }
    }

    public func value(in shift: HSLAdjustments.Shift) -> Double { shift[keyPath: key] }

    public func setting(_ value: Double, in shift: HSLAdjustments.Shift) -> HSLAdjustments.Shift {
        var next = shift
        next[keyPath: key] = (-1.0...1.0).clamp(value)
        return next
    }
}

extension HSLAdjustments.Band {
    public var displayName: String {
        switch self {
        case .red: return "Red"
        case .orange: return "Orange"
        case .yellow: return "Yellow"
        case .green: return "Green"
        case .aqua: return "Aqua"
        case .blue: return "Blue"
        case .purple: return "Purple"
        case .magenta: return "Magenta"
        }
    }
}

// MARK: - Curve

public enum CurveChannel: String, CaseIterable, Sendable {
    case all, red, green, blue

    public var displayName: String {
        switch self {
        case .all: return "All"
        case .red: return "Red"
        case .green: return "Green"
        case .blue: return "Blue"
        }
    }
}

extension ToneCurves {
    public subscript(channel: CurveChannel) -> [CurvePoint] {
        get {
            switch channel {
            case .all: return master
            case .red: return red
            case .green: return green
            case .blue: return blue
            }
        }
        set {
            switch channel {
            case .all: master = newValue
            case .red: red = newValue
            case .green: green = newValue
            case .blue: blue = newValue
            }
        }
    }
}

/// A tone curve held by five points, one for each part of the light from
/// `Zone.blacks` to `Zone.whites`. The outer two slide along the edge of the
/// graph; the inner three move freely between their neighbours.
public struct CurveHandles: Equatable, Sendable {
    public enum Zone: Int, CaseIterable, Sendable {
        case blacks, shadows, midtones, highlights, whites

        public var displayName: String {
            switch self {
            case .blacks: return "Blacks"
            case .shadows: return "Shadows"
            case .midtones: return "Midtones"
            case .highlights: return "Highlights"
            case .whites: return "Whites"
            }
        }
    }

    /// The closest two points may come.
    public static let gap = 0.05
    public static let rest = CurveHandles(points: [0, 0.25, 0.5, 0.75, 1].map { CurvePoint(x: $0, y: $0) })

    public private(set) var points: [CurvePoint]

    private init(points: [CurvePoint]) { self.points = points }

    /// The points of a saved curve. One not made with these five is measured where they rest.
    public init(saved: [CurvePoint]) {
        guard !saved.isEmpty else {
            self = .rest
            return
        }
        let isOurs = saved.count == 5 && zip(saved, saved.dropFirst()).allSatisfy { $0.x < $1.x }
            && (saved[0].x == 0 || saved[0].y == 0) && (saved[4].x == 1 || saved[4].y == 1)
        if isOurs {
            points = saved
        } else {
            let curve = ToneCurveSampler(saved)
            points = Self.rest.points.map { CurvePoint(x: $0.x, y: Self.hundredth(curve.value($0.x))) }
        }
    }

    /// How far `zone` is raised (or lowered) from where it was.
    public func amount(_ zone: Zone) -> Double {
        let p = points[zone.rawValue]
        return Self.hundredth(p.y - p.x)
    }

    /// What `amount` can be for `zone` with the other points where they are.
    public func range(_ zone: Zone) -> ClosedRange<Double> {
        switch zone {
        case .blacks: return -Self.hundredth(points[1].x - Self.gap)...0.5
        case .whites: return -0.5...Self.hundredth(1 - Self.gap - points[3].x)
        default:
            let x = points[zone.rawValue].x
            return -x...Self.hundredth(1 - x)
        }
    }

    public func setting(_ zone: Zone, to amount: Double) -> CurveHandles {
        let a = Self.hundredth(range(zone).clamp(amount))
        switch zone {
        case .blacks: return placing(zone, a >= 0 ? CurvePoint(x: 0, y: a) : CurvePoint(x: -a, y: 0))
        case .whites: return placing(zone, a <= 0 ? CurvePoint(x: 1, y: Self.hundredth(1 + a)) : CurvePoint(x: Self.hundredth(1 - a), y: 1))
        default:
            let x = points[zone.rawValue].x
            return placing(zone, CurvePoint(x: x, y: Self.hundredth(x + a)))
        }
    }

    /// Follows a finger at (`x`, `y`), both 0...1 from the lower left.
    public func moving(_ zone: Zone, x: Double, y: Double) -> CurveHandles {
        if zone == .blacks || zone == .whites { return setting(zone, to: y - x) }
        let i = zone.rawValue
        // The ends may have been slid inwards, so the room between neighbours is measured, not fixed.
        let room = Self.hundredth(points[i - 1].x + Self.gap)...Self.hundredth(points[i + 1].x - Self.gap)
        return placing(zone, CurvePoint(x: Self.hundredth(room.clamp(x)), y: Self.hundredth((0.0...1.0).clamp(y))))
    }

    private func placing(_ zone: Zone, _ point: CurvePoint) -> CurveHandles {
        var next = self
        next.points[zone.rawValue] = point
        return next
    }

    /// As saved: nothing for a curve that leaves the photo as it is.
    public var saved: [CurvePoint] { self == .rest ? [] : points }
    /// `saved` once the finger is off: points moved along the diagonal alone change nothing.
    public var settled: [CurvePoint] { points.allSatisfy { $0.x == $0.y } ? [] : points }

    private static func hundredth(_ v: Double) -> Double { (v * 100).rounded(.toNearestOrEven) / 100 }
}

/// A curve to start from.
public enum CurveShape: String, CaseIterable, Sendable {
    case soft, deep, faded, lifted

    public var displayName: String {
        switch self {
        case .soft: return "Soft contrast"
        case .deep: return "Deep"
        case .faded: return "Faded"
        case .lifted: return "Lifted"
        }
    }

    public var points: [CurvePoint] {
        let pairs: [(Double, Double)]
        switch self {
        case .soft: pairs = [(0, 0), (0.25, 0.2), (0.5, 0.5), (0.75, 0.8), (1, 1)]
        case .deep: pairs = [(0.04, 0), (0.25, 0.16), (0.5, 0.42), (0.75, 0.72), (1, 1)]
        case .faded: pairs = [(0, 0.1), (0.25, 0.28), (0.5, 0.5), (0.75, 0.74), (1, 0.94)]
        case .lifted: pairs = [(0, 0), (0.25, 0.33), (0.5, 0.6), (0.75, 0.83), (1, 1)]
        }
        return pairs.map { CurvePoint(x: $0.0, y: $0.1) }
    }
}

// MARK: - Split tone

/// Two colours that go together, one for the shadows and one for the highlights.
public enum TonePair: String, CaseIterable, Sendable {
    case tealAmber, blueGold, violetPeach, forestRose, sepia, moonlight

    public var displayName: String {
        switch self {
        case .tealAmber: return "Teal and amber"
        case .blueGold: return "Blue and gold"
        case .violetPeach: return "Violet and peach"
        case .forestRose: return "Forest and rose"
        case .sepia: return "Sepia"
        case .moonlight: return "Moonlight"
        }
    }

    public var toning: SplitToning {
        switch self {
        case .tealAmber: return SplitToning(shadows: (190, 0.35), highlights: (38, 0.3))
        case .blueGold: return SplitToning(shadows: (222, 0.35), highlights: (46, 0.28))
        case .violetPeach: return SplitToning(shadows: (268, 0.3), highlights: (22, 0.26))
        case .forestRose: return SplitToning(shadows: (150, 0.28), highlights: (345, 0.22))
        case .sepia: return SplitToning(shadows: (28, 0.32), highlights: (40, 0.3))
        case .moonlight: return SplitToning(shadows: (228, 0.35), highlights: (205, 0.2))
        }
    }

    public func isIn(_ t: SplitToning) -> Bool {
        t.strength > 0 && t.shadowHue == toning.shadowHue && t.highlightHue == toning.highlightHue
    }
}

extension SplitToning {
    /// How strong a colour starts out when it is picked before its strength.
    public static let firstTint = 0.25

    init(shadows: (hue: Double, saturation: Double), highlights: (hue: Double, saturation: Double)) {
        self.init()
        shadowHue = shadows.hue
        shadowSaturation = shadows.saturation
        highlightHue = highlights.hue
        highlightSaturation = highlights.saturation
    }

    /// The stronger of the two tints.
    public var strength: Double { max(shadowSaturation, highlightSaturation) }

    /// Both tints at `value`, keeping the difference between them. Without any yet, the first pair.
    public func withStrength(_ value: Double) -> SplitToning {
        let v = (0.0...1.0).clamp(value)
        let now = strength
        var next = self
        if now > 0 {
            next.shadowSaturation = shadowSaturation * v / now
            next.highlightSaturation = highlightSaturation * v / now
            return next
        }
        guard v > 0 else { return self }
        if let pair = TonePair.allCases.first(where: { $0.toning.shadowHue == shadowHue && $0.toning.highlightHue == highlightHue }) {
            next = pair.toning
        } else if shadowHue == 0, highlightHue == 0 {
            next = TonePair.tealAmber.toning
        } else {
            next.shadowSaturation = 1
            next.highlightSaturation = 1
        }
        next.balance = balance
        return next.withStrength(v)
    }

    public func withShadowHue(_ hue: Double) -> SplitToning {
        var next = self
        next.shadowHue = hue
        if shadowSaturation <= 0 { next.shadowSaturation = Self.firstTint }
        return next
    }

    public func withHighlightHue(_ hue: Double) -> SplitToning {
        var next = self
        next.highlightHue = hue
        if highlightSaturation <= 0 { next.highlightSaturation = Self.firstTint }
        return next
    }
}
