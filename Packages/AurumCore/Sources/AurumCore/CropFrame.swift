import Foundation

/// Which part of the crop frame a finger holds: -1 is left or top, 1 is right
/// or bottom, 0 leaves that axis alone.
public enum CropHandle: String, CaseIterable, Sendable {
    case topLeft, topRight, bottomLeft, bottomRight, left, right, top, bottom

    public var horizontal: Int {
        switch self {
        case .topLeft, .bottomLeft, .left: return -1
        case .topRight, .bottomRight, .right: return 1
        case .top, .bottom: return 0
        }
    }

    public var vertical: Int {
        switch self {
        case .topLeft, .topRight, .top: return -1
        case .bottomLeft, .bottomRight, .bottom: return 1
        case .left, .right: return 0
        }
    }

    public var isCorner: Bool { horizontal != 0 && vertical != 0 }
}

/// The arithmetic behind dragging a crop frame. `CropSpec.rect` lives in the
/// photo before flips and quarter turns; fingers move over the photo as it is
/// shown, after them. Frames here are normalised to the shown photo unless
/// said otherwise. Mirrored in `CropFrame.kt`.
public enum CropFrame {
    /// The smallest side a frame can be dragged to, as a fraction of the photo.
    public static let minimumSide = 0.1

    /// The crop's frame as it lies over the photo on screen.
    public static func shown(_ crop: CropSpec) -> NormalizedRect {
        var r = crop.rect
        if crop.flipHorizontal { r.x = 1 - r.x - r.width }
        if crop.flipVertical { r.y = 1 - r.y - r.height }
        for _ in 0..<crop.quarterTurns {
            r = NormalizedRect(x: 1 - r.y - r.height, y: r.x, width: r.height, height: r.width)
        }
        return r
    }

    /// `crop` with its frame moved to `shown`, a frame on the photo as displayed.
    public static func placing(_ shown: NormalizedRect, in crop: CropSpec) -> CropSpec {
        var r = shown
        for _ in 0..<crop.quarterTurns {
            r = NormalizedRect(x: r.y, y: 1 - r.x - r.width, width: r.height, height: r.width)
        }
        if crop.flipVertical { r.y = 1 - r.y - r.height }
        if crop.flipHorizontal { r.x = 1 - r.x - r.width }
        var next = crop
        next.rect = r
        return next
    }

    /// Width over height of the whole photo as displayed.
    public static func shownRatio(_ crop: CropSpec, source: PixelSize) -> Double {
        crop.quarterTurns % 2 == 0 ? source.aspectRatio : 1 / source.aspectRatio
    }

    /// The frame's width over its height in normalised units that the aspect
    /// holds it to, or nil when free.
    public static func lock(_ crop: CropSpec, source: PixelSize) -> Double? {
        switch crop.aspect {
        case .free: return nil
        case .original: return 1
        default: return crop.aspect.ratio.map { $0 / shownRatio(crop, source: source) }
        }
    }

    /// The largest frame of shape `lock`, as near to `centre` as the photo allows.
    public static func largest(lock: Double, centre: NormalizedPoint = .center) -> NormalizedRect {
        let w = min(1, lock)
        let h = w / lock
        return inside(NormalizedRect(x: centre.x - w / 2, y: centre.y - h / 2, width: w, height: h))
    }

    public static func moved(_ frame: NormalizedRect, dx: Double, dy: Double) -> NormalizedRect {
        inside(NormalizedRect(x: frame.x + dx, y: frame.y + dy, width: frame.width, height: frame.height))
    }

    /// Drags `handle` by (`dx`, `dy`); the opposite corner or side stays where it is.
    public static func resized(_ frame: NormalizedRect, handle: CropHandle, dx: Double, dy: Double, lock: Double?, shownRatio: Double) -> NormalizedRect {
        let h = Double(handle.horizontal)
        let v = Double(handle.vertical)
        let roomX = h > 0 ? 1 - frame.x : frame.x + frame.width
        let roomY = v > 0 ? 1 - frame.y : frame.y + frame.height
        let width: Double
        let height: Double
        if let lock {
            // The finger's travel along the frame's diagonal, measured in the photo's true proportions.
            let w = frame.height * lock
            let wide = w * shownRatio
            let along = h * dx * shownRatio * wide + v * dy * frame.height
            let wanted = 1 + along / (wide * wide + frame.height * frame.height)
            let most = min(roomX / w, roomY / frame.height)
            let least = min(max(minimumSide / w, minimumSide / frame.height), most)
            let scale = min(max(wanted, least), most)
            width = w * scale
            height = frame.height * scale
        } else {
            width = h == 0 ? frame.width : hold(frame.width + h * dx, room: roomX)
            height = v == 0 ? frame.height : hold(frame.height + v * dy, room: roomY)
        }
        return NormalizedRect(
            x: h < 0 ? frame.x + frame.width - width : frame.x,
            y: v < 0 ? frame.y + frame.height - height : frame.y,
            width: width, height: height
        )
    }

    /// Grows or shrinks the frame around its middle, keeping its shape.
    public static func scaled(_ frame: NormalizedRect, by factor: Double) -> NormalizedRect {
        let most = min(1 / frame.width, 1 / frame.height)
        let least = min(max(minimumSide / frame.width, minimumSide / frame.height), most)
        let s = min(max(factor, least), most)
        let w = frame.width * s
        let h = frame.height * s
        return inside(NormalizedRect(x: frame.x + (frame.width - w) / 2, y: frame.y + (frame.height - h) / 2, width: w, height: h))
    }

    /// How many sides of the frame rest against the edge of the photo.
    public static func sidesAtEdge(_ frame: NormalizedRect) -> Int {
        let e = 1e-6
        return [frame.x < e, frame.y < e, frame.x + frame.width > 1 - e, frame.y + frame.height > 1 - e].filter { $0 }.count
    }

    /// Where `point`, normalised to the cropped photo as shown, lies in the whole photo before the crop.
    public static func sourcePoint(_ point: NormalizedPoint, crop: CropSpec, source: PixelSize) -> NormalizedPoint {
        let frame = shown(crop)
        var x = frame.x + point.x * frame.width
        var y = frame.y + point.y * frame.height
        for _ in 0..<crop.quarterTurns { (x, y) = (y, 1 - x) }
        if crop.flipVertical { y = 1 - y }
        if crop.flipHorizontal { x = 1 - x }
        if crop.straightenDegrees != 0 {
            let w = Double(source.width)
            let h = Double(source.height)
            let angle = crop.straightenDegrees * .pi / 180
            let scale = Straighten.coverScale(width: w, height: h, radians: angle)
            let dx = (x - 0.5) * w / scale
            let dy = (y - 0.5) * h / scale
            x = 0.5 + (dx * cos(angle) - dy * sin(angle)) / w
            y = 0.5 + (dx * sin(angle) + dy * cos(angle)) / h
        }
        return NormalizedPoint(x: x, y: y)
    }

    /// A length given as a fraction of the shown photo's width, as a fraction of the whole photo's shorter side.
    public static func sourceLength(_ length: Double, crop: CropSpec, source: PixelSize) -> Double {
        let wide = crop.quarterTurns % 2 == 0 ? Double(source.width) * crop.rect.width : Double(source.height) * crop.rect.height
        let scale = Straighten.coverScale(width: Double(source.width), height: Double(source.height), radians: crop.straightenDegrees * .pi / 180)
        return length * wide / scale / Double(min(source.width, source.height))
    }

    private static func hold(_ side: Double, room: Double) -> Double {
        min(max(side, min(minimumSide, room)), room)
    }

    private static func inside(_ r: NormalizedRect) -> NormalizedRect {
        NormalizedRect(
            x: min(max(r.x, 0), max(0, 1 - r.width)),
            y: min(max(r.y, 0), max(0, 1 - r.height)),
            width: r.width, height: r.height
        )
    }
}

extension CropSpec {
    /// Changes the shape of the frame. Free keeps the frame as it is and lets
    /// every side move alone.
    public func withAspect(_ aspect: AspectPreset, source: PixelSize) -> CropSpec {
        var next = self
        next.aspect = aspect
        guard let lock = CropFrame.lock(next, source: source) else { return next }
        return CropFrame.placing(CropFrame.largest(lock: lock), in: next)
    }

    /// Turns the photo 90 degrees clockwise. A frame with a set shape keeps
    /// that shape instead of lying down.
    public func turned(source: PixelSize) -> CropSpec {
        var next = self
        next.quarterTurns = (quarterTurns + 1) % 4
        guard aspect.ratio != nil, let lock = CropFrame.lock(next, source: source) else { return next }
        let f = CropFrame.shown(next)
        let centre = NormalizedPoint(x: f.x + f.width / 2, y: f.y + f.height / 2)
        return CropFrame.placing(CropFrame.largest(lock: lock, centre: centre), in: next)
    }

    /// Mirrors the photo left to right as it is shown, whichever way it is turned.
    public func mirrored() -> CropSpec {
        var next = self
        if quarterTurns % 2 == 0 { next.flipHorizontal.toggle() } else { next.flipVertical.toggle() }
        return next
    }
}
