import Foundation

/// What a saved photo is printed on. Mirrors core/PrintFinish.kt, measure for measure.
public enum PrintFinish: String, CaseIterable, Codable, Sendable {
    /// The photo alone.
    case plain
    /// Warm white paper with a slightly heavier foot.
    case paper
    /// A card with a deep foot, the picture set a little below its face.
    case instant
    /// A strip of film: perforations, frame number and the look's name.
    case film
}

/// A date without a time or a zone: what a camera writes on a photo.
public struct CalendarDay: Equatable, Hashable, Sendable {
    public var year: Int
    public var month: Int
    public var day: Int

    public init(year: Int, month: Int, day: Int) {
        self.year = year
        self.month = month
        self.day = day
    }

    /// Reads "2024:07:19 18:03:11". Nil for blanks and for dates no camera can have written.
    public init?(exif: String?) {
        guard let date = exif?.trimmingCharacters(in: .whitespaces).split(separator: " ").first else { return nil }
        let parts = date.split(omittingEmptySubsequences: false) { $0 == ":" || $0 == "-" }.map { Int($0) }
        guard parts.count == 3, let y = parts[0], let m = parts[1], let d = parts[2],
              (1900...9999).contains(y), (1...12).contains(m), (1...31).contains(d) else { return nil }
        self.init(year: y, month: m, day: d)
    }
}

/// The date as it is put on a print.
public struct DateStamp: Equatable, Hashable, Sendable {
    public var day: CalendarDay
    /// "dmy", "mdy" or "ymd".
    public var order: String
    /// The date in words, in the person's language, for paper and card.
    public var words: String

    public init(day: CalendarDay, order: String, words: String) {
        self.day = day
        self.order = order
        self.words = words
    }

    /// The figures a camera burns into the picture: two for each part, and a mark before the year.
    public var figures: String {
        func two(_ n: Int) -> String { n < 10 ? "0\(n)" : "\(n)" }
        return order.map { part in
            switch part {
            case "y": return "'" + two(day.year % 100)
            case "m": return two(day.month)
            default: return two(day.day)
            }
        }.joined(separator: " ")
    }

    /// The order of day, month and year in a date pattern such as "d.MM.y".
    public static func order(pattern: String) -> String {
        func place(_ letters: String) -> Int? {
            pattern.firstIndex { letters.contains($0) }.map { pattern.distance(from: pattern.startIndex, to: $0) }
        }
        guard let d = place("d"), let m = place("ML"), let y = place("yu") else { return "ymd" }
        return [("d", d), ("m", m), ("y", y)].sorted { $0.1 < $1.1 }.map(\.0).joined()
    }
}

/// What the film strip says about its picture.
public struct FilmFrame: Equatable, Hashable, Sendable {
    public var number: Int
    public var name: String?

    public init(number: Int = 1, name: String? = nil) {
        self.number = number
        self.name = name
    }
}

/// A photo in its finish: where everything goes, in pixels of the finished
/// picture, measured from its upper left corner.
public struct FinishLayout: Equatable, Sendable {
    public struct Point: Equatable, Sendable {
        public var x: Double
        public var y: Double
    }

    public struct Box: Equatable, Sendable {
        public var x: Double
        public var y: Double
        public var width: Double
        public var height: Double
    }

    public enum Align: Sendable { case start, center, end }

    /// One line of text. `tracking` is in ems; `isTurned` reads from top to bottom.
    public struct Words: Equatable, Sendable {
        public var text: String
        public var fontID: String
        public var size: Double
        /// On the baseline.
        public var at: Point
        public var color: UInt32
        public var tracking: Double = 0
        public var align: Align = .center
        public var isTurned = false
    }

    /// Colours are 0xAARRGGBB.
    public enum Mark: Equatable, Sendable {
        case fill(Box, color: UInt32, radius: Double)
        /// A blend from one side of the box to the other.
        case shade(Box, from: UInt32, to: UInt32, isVertical: Bool)
        /// The tooth of the paper; `scale` is how many pixels one grain covers.
        case grain(Box, scale: Double)
        case shape([Point], color: UInt32)
        /// Light burnt into the picture: shapes with a glow around them.
        case burn([[Point]], color: UInt32, glow: UInt32, radius: Double)
        case words(Words)
    }

    public var width: Int
    public var height: Int
    /// Where the photo goes, always on whole pixels.
    public var picture: Box
    /// Drawn before the photo, back to front.
    public var under: [Mark]
    /// Drawn on the photo.
    public var over: [Mark]

    /// The photo's place as fractions of the finished picture.
    public var window: NormalizedRect {
        NormalizedRect(x: picture.x / Double(width), y: picture.y / Double(height), width: picture.width / Double(width), height: picture.height / Double(height))
    }

    private static let paper: UInt32 = 0xFFF6F2E9
    private static let card: UInt32 = 0xFFF7F6F2
    private static let base: UInt32 = 0xFF261B13
    private static let hole: UInt32 = 0xFF0B0807
    private static let amber: UInt32 = 0xFFE8A33D

    /// The unit all measures come from: the short side, but never a sliver for a very long photo.
    private static func unit(_ width: Int, _ height: Int) -> Double {
        max(Double(min(width, height)), Double(max(width, height)) * 0.45)
    }

    private static func margins(_ finish: PrintFinish, _ width: Int, _ height: Int) -> (left: Int, top: Int, right: Int, bottom: Int) {
        let s = unit(width, height)
        func px(_ part: Double) -> Int { Int((part * s).rounded()) }
        switch finish {
        case .plain: return (0, 0, 0, 0)
        case .paper: return (px(0.06), px(0.06), px(0.06), px(0.085))
        case .instant: return (px(0.055), px(0.06), px(0.055), px(0.225))
        case .film: return width >= height ? (px(0.03), px(0.17), px(0.03), px(0.17)) : (px(0.17), px(0.03), px(0.17), px(0.03))
        }
    }

    /// The largest size the photo may have so that the finished picture is at
    /// most `longest` pixels. Never larger than the photo.
    public static func pictureSize(_ finish: PrintFinish, width: Int, height: Int, longest: Int?) -> PixelSize {
        guard let longest else { return PixelSize(width: width, height: height) }
        func total(_ w: Int, _ h: Int) -> Int {
            let m = margins(finish, w, h)
            return max(w + m.left + m.right, h + m.top + m.bottom)
        }
        var scale = min(1, Double(longest) / Double(total(width, height)))
        while true {
            let w = max(1, Int((Double(width) * scale).rounded()))
            let h = max(1, Int((Double(height) * scale).rounded()))
            // Rounding can add a pixel.
            if total(w, h) <= longest || max(w, h) == 1 { return PixelSize(width: w, height: h) }
            scale *= 1 - 0.5 / Double(longest)
        }
    }

    /// Lays out a photo of `width` × `height` pixels. `isCornerTaken` says that
    /// the lower right corner holds AURUM's mark, so the date goes to the other side.
    public init(_ finish: PrintFinish, width: Int, height: Int, stamp: DateStamp? = nil, frame: FilmFrame = FilmFrame(), isCornerTaken: Bool = false) {
        let m = Self.margins(finish, width, height)
        let s = Self.unit(width, height)
        let w = width + m.left + m.right
        let h = height + m.top + m.bottom
        let all = Box(x: 0, y: 0, width: Double(w), height: Double(h))
        let picture = Box(x: Double(m.left), y: Double(m.top), width: Double(width), height: Double(height))
        var under: [Mark] = []
        var over: [Mark] = []
        switch finish {
        case .plain:
            break
        case .paper:
            under.append(.fill(all, color: Self.paper, radius: 0))
            under.append(.grain(all, scale: s / 900))
            under += Self.edge(picture, s * 0.0012, 0x2E3A3020)
            if let stamp {
                let size = s * 0.026
                under.append(.words(Words(text: stamp.words, fontID: "inter", size: size, at: Point(x: Double(w) / 2, y: Double(h) - Double(m.bottom) / 2 + size * 0.36), color: 0xFF756C5E, tracking: 0.1)))
            }
        case .instant:
            under.append(.fill(all, color: Self.card, radius: 0))
            under.append(.shade(all, from: 0x00000000, to: 0x0C3A2E1C, isVertical: true))
            under.append(.grain(all, scale: s / 900))
            under += Self.recess(picture, s * 0.009)
            if let stamp {
                let size = s * 0.064
                under.append(.words(Words(text: stamp.words, fontID: "cormorant.italic", size: size, at: Point(x: Double(w) / 2, y: Double(h) - Double(m.bottom) * 0.5 + size * 0.24), color: 0xE6302D38)))
            }
        case .film:
            under = Self.film(w, h, isLying: width >= height, s: s, frame: frame)
        }
        if let stamp, finish == .plain || finish == .film {
            over.append(Self.burn(stamp.figures, picture, s, atEnd: !isCornerTaken))
        }
        self.width = w
        self.height = h
        self.picture = picture
        self.under = under
        self.over = over
    }

    /// A hairline around the picture, outside it.
    private static func edge(_ p: Box, _ t: Double, _ color: UInt32) -> [Mark] {
        [
            .fill(Box(x: p.x - t, y: p.y - t, width: p.width + 2 * t, height: t), color: color, radius: 0),
            .fill(Box(x: p.x - t, y: p.y + p.height, width: p.width + 2 * t, height: t), color: color, radius: 0),
            .fill(Box(x: p.x - t, y: p.y, width: t, height: p.height), color: color, radius: 0),
            .fill(Box(x: p.x + p.width, y: p.y, width: t, height: p.height), color: color, radius: 0)
        ]
    }

    /// The step from the card's face down to the picture, lit from above.
    private static func recess(_ p: Box, _ t: Double) -> [Mark] {
        [
            .shade(Box(x: p.x - t, y: p.y - t, width: p.width + 2 * t, height: t), from: 0x00000000, to: 0x4D1E1A14, isVertical: true),
            .shade(Box(x: p.x - t, y: p.y, width: t, height: p.height), from: 0x00000000, to: 0x331E1A14, isVertical: false),
            .shade(Box(x: p.x + p.width, y: p.y, width: t, height: p.height), from: 0x331E1A14, to: 0x00000000, isVertical: false),
            .shade(Box(x: p.x - t, y: p.y + p.height, width: p.width + 2 * t, height: t), from: 0x1F1E1A14, to: 0x00000000, isVertical: true)
        ]
    }

    /// Laid out as a strip lying on its side; an upright photo turns the whole strip a quarter to the right.
    private static func film(_ w: Int, _ h: Int, isLying: Bool, s: Double, frame: FilmFrame) -> [Mark] {
        let length = Double(isLying ? w : h)
        let across = Double(isLying ? h : w)
        func point(_ x: Double, _ y: Double) -> Point { isLying ? Point(x: x, y: y) : Point(x: across - y, y: x) }
        func box(_ x: Double, _ y: Double, _ bw: Double, _ bh: Double) -> Box {
            isLying ? Box(x: x, y: y, width: bw, height: bh) : Box(x: across - y - bh, y: x, width: bh, height: bw)
        }
        func words(_ text: String, _ x: Double, _ baseline: Double) -> Mark {
            .words(Words(text: text, fontID: "inter", size: s * 0.033, at: point(x, baseline), color: amber, tracking: 0.12, align: .start, isTurned: !isLying))
        }

        var out: [Mark] = [.fill(Box(x: 0, y: 0, width: Double(w), height: Double(h)), color: base, radius: 0)]
        let count = max(4, Int((length / (s * 0.142)).rounded()))
        let pitch = length / Double(count)
        let holeLength = s * 0.06
        let holeAcross = s * 0.08
        for i in 0..<count {
            let x = (Double(i) + 0.5) * pitch - holeLength / 2
            out.append(.fill(box(x, s * 0.06, holeLength, holeAcross), color: hole, radius: s * 0.014))
            out.append(.fill(box(x, across - s * 0.06 - holeAcross, holeLength, holeAcross), color: hole, radius: s * 0.014))
        }
        let upper = s * 0.0425
        let lower = across - s * 0.0185
        // The name on one edge, the frame's number on the other, each beside a hole as on a real strip.
        if let name = frame.name { out.append(words(name, pitch * 1.5 - holeLength / 2, upper)) }
        for (place, text) in [(0.0, "\(frame.number)"), (0.5, "\(frame.number)A")] {
            let x = (Double(Int(place * Double(count))) + 1.5) * pitch - holeLength / 2
            let r = s * 0.0105
            let y = lower - s * 0.0119
            out.append(.shape([point(x, y - r), point(x + r * 1.7, y), point(x, y + r)], color: amber))
            out.append(words(text, x + r * 3, lower))
        }
        return out
    }

    /// The camera's date in its lower corner, in seven-bar figures.
    private static func burn(_ figures: String, _ p: Box, _ s: Double, atEnd: Bool) -> Mark {
        let tall = s * 0.036
        let wide = tall * 0.54
        let advance = wide + tall * 0.24
        func step(_ c: Character) -> Double { c == " " ? tall * 0.42 : c == "'" ? tall * 0.3 : advance }
        let total = figures.reduce(0) { $0 + step($1) } - tall * 0.24
        let margin = s * 0.055
        var x = atEnd ? p.x + p.width - margin - total : p.x + margin
        let y = p.y + p.height - margin - tall
        var shapes: [[Point]] = []
        for c in figures {
            if c == "'" {
                shapes.append(bar(x + tall * 0.12, y, x + tall * 0.12, y + tall * 0.26, tall * 0.135, y, tall))
            } else if let digit = c.wholeNumberValue {
                for segment in segments[digit] {
                    let b = bars[segment]
                    shapes.append(bar(x + b.0 * wide, y + b.1 * tall, x + b.2 * wide, y + b.3 * tall, tall * 0.135, y, tall))
                }
            }
            x += step(c)
        }
        return .burn(shapes, color: 0xF5FFA24A, glow: 0xD9FF4B12, radius: tall * 0.3)
    }

    /// A bar with pointed ends, leaning like the figures on a camera back.
    private static func bar(_ x1: Double, _ y1: Double, _ x2: Double, _ y2: Double, _ t: Double, _ top: Double, _ tall: Double) -> [Point] {
        let r = t / 2
        let g = t * 0.12
        let points: [Point]
        if y1 == y2 {
            points = [
                Point(x: x1 + g, y: y1), Point(x: x1 + g + r, y: y1 - r), Point(x: x2 - g - r, y: y1 - r),
                Point(x: x2 - g, y: y1), Point(x: x2 - g - r, y: y1 + r), Point(x: x1 + g + r, y: y1 + r)
            ]
        } else {
            points = [
                Point(x: x1, y: y1 + g), Point(x: x1 + r, y: y1 + g + r), Point(x: x1 + r, y: y2 - g - r),
                Point(x: x1, y: y2 - g), Point(x: x1 - r, y: y2 - g - r), Point(x: x1 - r, y: y1 + g + r)
            ]
        }
        return points.map { Point(x: $0.x + (tall - ($0.y - top)) * 0.1, y: $0.y) }
    }

    /// Top, upper left, upper right, middle, lower left, lower right, bottom.
    private static let bars: [(Double, Double, Double, Double)] = [
        (0, 0, 1, 0), (0, 0, 0, 0.5), (1, 0, 1, 0.5), (0, 0.5, 1, 0.5), (0, 0.5, 0, 1), (1, 0.5, 1, 1), (0, 1, 1, 1)
    ]
    private static let segments: [[Int]] = [
        [0, 1, 2, 4, 5, 6], [2, 5], [0, 2, 3, 4, 6], [0, 2, 3, 5, 6], [1, 2, 3, 5],
        [0, 1, 3, 5, 6], [0, 1, 3, 4, 5, 6], [0, 2, 5], [0, 1, 2, 3, 4, 5, 6], [0, 1, 2, 3, 5, 6]
    ]
}

/// The tooth of paper: a small tile of soft noise that repeats without a seam.
public enum PaperGrain {
    public static let side = 128
    public static let depth = 8

    /// How dark each grain is, 0 to `depth`, row by row.
    public static let tile: [UInt8] = {
        var state: UInt32 = 0x2545F491
        let raw = (0..<side * side).map { _ -> Int in
            state ^= state << 13
            state ^= state >> 17
            state ^= state << 5
            return Int((state >> 8) & 0xFF)
        }
        // Averaged along the row more than down it, as fibres lie.
        return (0..<side * side).map { i in
            let x = i % side, y = i / side
            var sum = 0
            for dy in 0...1 { for dx in 0...2 { sum += raw[((y + dy) % side) * side + (x + dx) % side] } }
            return UInt8(min(max((sum / 6 - 128) * depth / 64 + depth / 2, 0), depth))
        }
    }()
}
