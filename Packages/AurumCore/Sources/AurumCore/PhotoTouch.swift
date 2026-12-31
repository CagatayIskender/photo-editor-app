import Foundation

/// A change to the photo's own pixels, made before any look: something
/// brushed away, light on a face, a softer or different background. Only the
/// recipe is kept in the document, and the photo in the library is never
/// written to, so a touch can be changed or taken off at any time. Mirrored
/// in `PhotoTouch.kt`.
public struct PhotoTouch: Codable, Equatable, Sendable {
    /// In the order they are carried out, whatever order they were asked for.
    public enum Kind: String, Codable, CaseIterable, Sendable {
        case redEye, remove, light, blur, background

        var order: Int { Self.allCases.firstIndex(of: self) ?? 0 }
    }

    /// `background` when a photo goes behind the person.
    public static let photoBackground = "photo"

    /// A missing identifier doesn't turn a chosen photo into a swatch.
    public var requiresBackgroundPhoto: Bool { kind == .background && background == Self.photoBackground }

    public var kind: Kind
    /// 0...1, how strong.
    public var amount: Double
    /// For `light`: front, left, right or above.
    public var direction: String?
    /// For `background`: the name of a swatch, or `photoBackground`.
    public var background: String?
    /// For `background` with `photoBackground`: which photo goes behind.
    public var photo: String?
    /// For `remove`: what was brushed over, normalised to the whole photo before the crop.
    public var mask: BrushMask?

    public init(_ kind: Kind, amount: Double = 1, direction: String? = nil, background: String? = nil, photo: String? = nil, mask: BrushMask? = nil) {
        self.kind = kind
        self.amount = amount
        self.direction = direction
        self.background = background
        self.photo = photo
        self.mask = mask
    }

    private enum CodingKeys: String, CodingKey {
        case kind, amount, direction, background, photo, mask
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        kind = try c.decode(Kind.self, forKey: .kind)
        amount = try c.decodeIfPresent(Double.self, forKey: .amount) ?? 1
        direction = try c.decodeIfPresent(String.self, forKey: .direction)
        background = try c.decodeIfPresent(String.self, forKey: .background)
        photo = try c.decodeIfPresent(String.self, forKey: .photo)
        mask = try c.decodeIfPresent(BrushMask.self, forKey: .mask)
    }
}

extension EditDocument {
    /// The touches on the photo, in the order they are carried out.
    public var photoTouches: [PhotoTouch] { touches ?? [] }

    public func touch(_ kind: PhotoTouch.Kind) -> PhotoTouch? {
        photoTouches.last { $0.kind == kind }
    }

    /// Puts `touch` on the photo. All but removals replace the one of their
    /// kind; blur and background replace each other.
    public mutating func addTouch(_ touch: PhotoTouch) {
        let behind: Set<PhotoTouch.Kind> = [.blur, .background]
        var next = photoTouches.filter { old in
            if touch.kind == .remove { return true }
            return behind.contains(touch.kind) ? !behind.contains(old.kind) : old.kind != touch.kind
        }
        // After the last one of its kind, or of a kind before it.
        let place = next.firstIndex { $0.kind.order > touch.kind.order } ?? next.count
        next.insert(touch, at: place)
        touches = next
    }

    public mutating func removeTouch(_ kind: PhotoTouch.Kind) {
        let kept = photoTouches.filter { $0.kind != kind }
        touches = kept.isEmpty ? nil : kept
    }
}

/// What a suggestion does to an edit. Everything it sets can be found again
/// in its own tool (the crop, the adjustments, the retouch), and turning it
/// off puts those back. Mirrored in `PhotoTouch.kt`.
public enum AutoFix {
    /// The adjustments a colour or tone fix sets, chosen for this photo.
    public static func adjustments(for kind: AutoSuggestion.Kind, analysis: SceneAnalysis) -> [AdjustmentControl: Double] {
        switch kind {
        case .balanceColour:
            // Takes back two thirds of the cast, so a warm evening stays a little warm.
            let level = max(analysis.luminance, 0.15)
            return [.warmth: hundredths((-0.8...0.8).clamp(-0.67 * analysis.warmth / (0.26 * level)))]
        case .enhance:
            let light = (0.05...0.95).clamp(analysis.luminance)
            // Half way to a well lit photo, in stops; the exposure control spans two.
            let exposure = 0.55 * log(0.46 / light) / log(2)
            return [
                .exposure: hundredths((-0.25...0.3).clamp(exposure)),
                .shadows: light < 0.4 ? 0.3 : 0.12,
                .highlights: light > 0.55 ? -0.35 : -0.15,
                .contrast: hundredths((0.04...0.2).clamp((0.24 - analysis.contrast) * 1.6)),
                .vibrance: 0.15,
                .clarity: 0.2
            ]
        default:
            return [:]
        }
    }

    public static func isOn(_ kind: AutoSuggestion.Kind, in document: EditDocument, analysis: SceneAnalysis) -> Bool {
        switch kind {
        case .straighten:
            guard let tilt = analysis.horizonDegrees else { return false }
            return abs(document.crop.straightenDegrees + tilt) < 0.05
        case .balanceColour, .enhance:
            return adjustments(for: kind, analysis: analysis).allSatisfy { abs(document.adjustments[$0.key] - $0.value) < 0.005 }
        case .smoothSkin: return !document.retouch.isNeutral
        case .fixRedEye: return document.touch(.redEye) != nil
        case .brightenFaces: return document.touch(.light) != nil
        case .blurBackground: return document.touch(.blur) != nil
        }
    }

    /// Makes the fix, or takes it off.
    public static func turn(_ kind: AutoSuggestion.Kind, on: Bool, in document: inout EditDocument, analysis: SceneAnalysis) {
        func toggle(_ touch: PhotoTouch) {
            if on { document.addTouch(touch) } else { document.removeTouch(touch.kind) }
        }
        switch kind {
        case .straighten:
            document.crop.straightenDegrees = on ? -(analysis.horizonDegrees ?? 0) : 0
        case .balanceColour, .enhance:
            var set = document.adjustments
            for (control, value) in adjustments(for: kind, analysis: analysis) { set[control] = on ? value : 0 }
            document.adjustments = set
        case .smoothSkin: document.retouch = on ? RetouchSettings(global: .natural) : RetouchSettings()
        case .fixRedEye: toggle(PhotoTouch(.redEye))
        case .brightenFaces: toggle(PhotoTouch(.light, amount: 0.5, direction: "front"))
        case .blurBackground: toggle(PhotoTouch(.blur, amount: 0.6))
        }
    }

    private static func hundredths(_ v: Double) -> Double { (v * 100 + 0.5).rounded(.down) / 100 }
}
