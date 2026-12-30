import Foundation

/// Chooses the six looks a new photo is first shown in: two in the person's
/// own taste, two for the photo's light, and two surprises. Each candidate is
/// compared as it really renders on this photo, so no two frames look alike.
///
/// Mirrors `LookPicks.kt`; `LookPicksTests` asserts the same choices.
public enum LookPicks {
    public static let count = 6
    /// Looks nearer than this on the photo read as the same picture. Mean CIE Lab distance.
    static let distinct = 8.0
    /// A frame must also differ this much from the untouched photo.
    static let visible = 6.0
    /// Members' looks in one sheet, so most frames can be kept for free.
    static let maxMember = 2
    /// Candidates compared per frame, which bounds the time the sheet takes to appear.
    private static let weighed = 9

    public enum Reason: CaseIterable, Sendable { case taste, light, surprise }

    public struct Pick: Equatable, Sendable {
        public let lookID: String
        public let reason: Reason
    }

    /// What the photo's light is like, judged from its statistics.
    public enum Light: CaseIterable, Sendable { case mono, night, airy, flat, golden, vivid, day }

    public static func light(of stats: ImageStats) -> Light {
        if stats.saturation < 0.08 { return .mono }
        if stats.luminance < 0.3 { return .night }
        if stats.luminance > 0.68 { return .airy }
        if stats.contrast < 0.15 { return .flat }
        if stats.warmth > 0.1 { return .golden }
        if stats.saturation > 0.42 { return .vivid }
        return .day
    }

    /// Looks that suit each light, best first.
    static let forLight: [Light: [String]] = [
        .mono: ["film-analog.contact-sheet", "noir.graphite", "film-analog.plate-glass", "noir.silver-gelatin", "film-analog.linen", "noir.blue-plate"],
        .night: ["film-analog.night-bus", "nocturne.velvet-hour-2", "film-analog.gas-station", "glow.candlelight", "nocturne.nocturne", "nocturne.neon-rain"],
        .airy: ["film-analog.linen", "film-analog.seaside-roll", "haze.chiffon", "film-analog.peel-apart", "film-analog.snowmelt", "haze.velours"],
        .flat: ["film-analog.slide-night", "film-analog.flash-run", "film-analog.matinee", "cinematic.opening-night", "film-analog.postcard", "film-analog.silver-kept"],
        .golden: ["film-analog.sunday-roll", "film-analog.slide-night", "glow.gilt", "film-analog.amber-leader", "riviera.limoncello", "film-analog.half-frame"],
        .vivid: ["film-analog.slide-night", "film-analog.corner-store", "film-analog.postcard", "riviera.riviera", "film-analog.seaside-roll", "riviera.lido"],
        .day: ["film-analog.corner-store", "film-analog.slide-night", "film-analog.sunday-roll", "film-analog.matinee", "cinematic.last-reel-2", "film-analog.half-frame"]
    ]

    /// Looks with a strong character of their own.
    static let surprises = [
        "film-analog.contact-sheet", "film-analog.red-room", "nocturne.velvet-hour-2", "film-analog.cross-street",
        "glow.candlelight", "film-analog.past-date", "noir.silver-gelatin", "prism.prism",
        "film-analog.keepsake", "seasons.first-snow", "film-analog.darkroom", "retro.rewind",
        "film-analog.box-camera", "prism.spectre-2", "film-analog.silver-kept", "film-analog.plate-glass"
    ]

    /// Taste to start from before anything is known about the person.
    private static let defaultTaste = ["film-analog", "cinematic"]

    /// Picks six looks in sheet order.
    ///
    /// - Parameters:
    ///   - taste: Collection ids, favourite first.
    ///   - original: The signature of the untouched photo.
    ///   - seed: Varies the surprises between photos.
    ///   - shown: Looks already offered for this photo ("six more").
    ///   - signature: Renders a look on a small copy of the photo, at
    ///     `startingIntensity`, and returns `signature(ofRGBA:)` of its pixels.
    ///     Only asked for the candidates that are weighed.
    public static func pick(for stats: ImageStats, taste: [String], catalog: LookCatalog, original: [Float], seed: Int = 0, shown: Set<String> = [], signature: (String) -> [Float]) -> [Pick] {
        // The first sheet shows the photo in six lights; a rainbow or a torn tape over it waits for "six more".
        var unseen = catalog.looks.filter { !shown.contains($0.id) && !(shown.isEmpty && $0.params.optics?.crossesPicture == true) }
        if unseen.count < count { unseen = catalog.looks }
        let available = Dictionary(uniqueKeysWithValues: unseen.map { ($0.id, $0) })
        var known: [String: [Float]] = [:]
        func sig(_ id: String) -> [Float] {
            if let s = known[id] { return s }
            let s = signature(id)
            known[id] = s
            return s
        }
        var chosen: [Pick] = []

        func isChosen(_ look: LookRecipe) -> Bool { chosen.contains { $0.lookID == look.id } }
        func allowed(_ look: LookRecipe) -> Bool {
            guard !isChosen(look) else { return false }
            return look.tier == .free || chosen.filter { catalog.look(id: $0.lookID)?.tier == .member }.count < maxMember
        }

        /// 1 or more when the look stands apart from every chosen frame and from the photo itself.
        func separation(_ id: String) -> Double {
            let own = distance(original, sig(id)) / visible
            return chosen.map { distance(sig($0.lookID), sig(id)) / distinct }.min().map { min($0, own) } ?? own
        }

        /// The first candidate that stands apart from the frames already chosen, or the one that does so most.
        func choose(_ reason: Reason, from candidates: [LookRecipe], strongest: Bool = false) {
            let pool = candidates.lazy.filter { allowed($0) }.prefix(weighed).map { $0 }
            let apart = strongest ? nil : pool.first { separation($0.id) >= 1 }
            let pick = apart
                ?? pool.max { separation($0.id) < separation($1.id) }
                ?? unseen.first { allowed($0) }
                ?? unseen.first { !isChosen($0) }
            if let pick { chosen.append(Pick(lookID: pick.id, reason: reason)) }
        }

        func looks(_ ids: [String]) -> [LookRecipe] { ids.compactMap { available[$0] } }
        /// The collection's free looks, so a taste is offered in frames that can be kept; its members' looks once those are used up.
        func collection(_ id: String) -> [LookRecipe] {
            let all = unseen.filter { $0.collection == id }
            let free = all.filter { $0.tier == .free }
            return free.isEmpty ? all : free
        }

        var collections: [String] = []
        for id in taste + defaultTaste where catalog.collections.contains(where: { $0.id == id }) && !collections.contains(id) {
            collections.append(id)
        }
        let rest = unseen.filter { $0.tier == .free } + unseen
        choose(.taste, from: collections.first.map(collection) ?? rest)
        choose(.taste, from: collections.dropFirst().first.map(collection) ?? rest)
        let light = light(of: stats)
        let suited = looks(forLight[light] ?? []) + looks(forLight[.day] ?? []) + rest
        choose(.light, from: suited)
        choose(.light, from: suited)
        let turn = ((seed % surprises.count) + surprises.count) % surprises.count
        let rotated = looks(Array(surprises[turn...] + surprises[..<turn])) + rest
        let colour = rotated.filter { !isMonochrome($0) }
        // One frame in black and white, unless a taste or the photo already is.
        let hasMono = light == .mono || chosen.contains { catalog.look(id: $0.lookID).map(isMonochrome) == true }
        choose(.surprise, from: hasMono ? rotated : rotated.filter(isMonochrome) + colour, strongest: hasMono)
        choose(.surprise, from: colour, strongest: true)

        // Interleave, so the frames next to each other differ in kind too.
        let order = Reason.allCases.map { reason in chosen.filter { $0.reason == reason } }
        return (0..<2).flatMap { row in order.compactMap { $0.indices.contains(row) ? $0[row] : nil } }
    }

    /// Black and white and anything on the lens or the screen is meant whole; colour looks start with room to go further.
    public static func startingIntensity(of look: LookRecipe) -> Double { isMonochrome(look) || look.params.optics != nil ? 1 : 0.9 }

    private static func isMonochrome(_ look: LookRecipe) -> Bool { look.tags.contains("monochrome") }

    /// The strength `next` should take over from `current`: a strength the person set stays, a default does not.
    public static func intensity(after current: LookApplication?, for next: LookRecipe, catalog: LookCatalog) -> Double {
        guard let current, let from = catalog.look(id: current.lookID) else { return startingIntensity(of: next) }
        return current.intensity == startingIntensity(of: from) ? startingIntensity(of: next) : current.intensity
    }

    // MARK: Comparing pictures

    /// CIE Lab of every pixel, packed L, a, b.
    public static func signature(ofRGBA px: [UInt8]) -> [Float] {
        var out: [Float] = []
        out.reserveCapacity(px.count / 4 * 3)
        for i in stride(from: 0, to: px.count - 3, by: 4) {
            let r = linear[Int(px[i])], g = linear[Int(px[i + 1])], b = linear[Int(px[i + 2])]
            let x = labCurve((0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.9505)
            let y = labCurve(0.2126 * r + 0.7152 * g + 0.0722 * b)
            let z = labCurve((0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.089)
            out.append(Float(116 * y - 16))
            out.append(Float(500 * (x - y)))
            out.append(Float(200 * (y - z)))
        }
        return out
    }

    /// Mean Lab distance between two renders of the same photo.
    public static func distance(_ a: [Float], _ b: [Float]) -> Double {
        let n = min(a.count, b.count) / 3
        guard n > 0 else { return 0 }
        var sum = 0.0
        for i in 0..<n {
            let dl = Double(a[i * 3] - b[i * 3])
            let da = Double(a[i * 3 + 1] - b[i * 3 + 1])
            let db = Double(a[i * 3 + 2] - b[i * 3 + 2])
            sum += (dl * dl + da * da + db * db).squareRoot()
        }
        return sum / Double(n)
    }

    private static let linear: [Double] = (0..<256).map { v in
        let c = Double(v) / 255
        return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)
    }

    private static func labCurve(_ t: Double) -> Double { t > 0.008856 ? cbrt(t) : 7.787 * t + 16.0 / 116 }

    // MARK: The sheet

    /// How six frames are laid out for a photo's shape.
    public struct Layout: Equatable, Sendable {
        public let columns: Int
        public let rows: Int
        public let frameWidth: Double
        public let frameHeight: Double
    }

    /// The grid that shows the most of the photo: three across for tall
    /// photos, two for the rest. A frame may trim the photo by up to `maxTrim`
    /// to fill the sheet, never more. `caption` is the height kept under each
    /// frame for its name.
    public static func layout(aspect: Double, width: Double, height: Double, gapX: Double, gapY: Double, caption: Double, maxTrim: Double = 0.18) -> Layout {
        let safe = aspect.isFinite && aspect > 0 ? aspect : 0.8
        func shown(_ l: Layout) -> Double {
            let shape = l.frameWidth / l.frameHeight
            return l.frameWidth * l.frameHeight * min(shape / safe, safe / shape)
        }
        func grid(_ columns: Int, _ rows: Int) -> Layout {
            let w = max(1, (width - gapX * Double(columns - 1)) / Double(columns))
            let h = max(1, (height - gapY * Double(rows - 1)) / Double(rows) - caption)
            // Fill the cell, then give back height or width wherever that would trim too much.
            let shape = min(max(w / h, safe * (1 - maxTrim)), safe / (1 - maxTrim))
            return w / h > shape
                ? Layout(columns: columns, rows: rows, frameWidth: h * shape, frameHeight: h)
                : Layout(columns: columns, rows: rows, frameWidth: w, frameHeight: w / shape)
        }
        let two = grid(2, 3), three = grid(3, 2)
        return shown(three) > shown(two) ? three : two
    }
}
