import Foundation

/// The covers the collections are chosen by: which look the person's photo
/// wears on each, and which part of the photo it shows.
///
/// Mirrors `LookCovers.kt`; the tests assert the same numbers.
public enum LookCovers {
    /// Width over height of a cover: a film poster's.
    public static let aspect = 2.0 / 3

    /// The look that says most about its collection on any photo. Seasons shows one for each season.
    private static let chosen: [String: [String]] = [
        "film-analog": ["film-analog.amber-leader"],
        "cinematic": ["cinematic.opening-night"],
        "noir": ["noir.graphite"],
        "haze": ["haze.low-cloud"],
        "glow": ["glow.candlelight"],
        "retro": ["retro.tracking-2"],
        "riviera": ["riviera.limoncello"],
        "nocturne": ["nocturne.neon-rain"],
        "prism": ["prism.electric-rose-2"],
        "seasons": ["seasons.frost", "seasons.valentine", "seasons.evergreen", "seasons.harvest"]
    ]

    /// The six frames' cover before six have been chosen for the photo.
    private static let six = [
        "film-analog.sunday-roll", "nocturne.neon-rain", "noir.graphite", "riviera.lido", "glow.candlelight", "seasons.valentine"
    ]

    /// The looks on a collection's cover, left to right. A collection without a choice of its own is shown in its first look.
    public static func looks(for collectionID: String, catalog: LookCatalog) -> [LookRecipe] {
        let own = (chosen[collectionID] ?? []).compactMap { catalog.look(id: $0) }
        return own.isEmpty ? Array(catalog.looks(in: collectionID).prefix(1)) : own
    }

    /// The looks on the six frames' cover.
    public static func sixLooks(catalog: LookCatalog) -> [LookRecipe] { six.compactMap { catalog.look(id: $0) } }

    /// Skin counts as this much detail, so a face on a plain wall wins over the busy wall beside it.
    private static let skin = 14.0

    /// Where on the photo a window of `aspect` (width over height) shows its
    /// subject: the left and top edges, 0...1 of the photo, of the largest
    /// such window. `lab` is `LookPicks.signature` of a small copy, `width` x `height`.
    public static func window(lab: [Float], width: Int, height: Int, aspect: Double) -> NormalizedPoint {
        let start = NormalizedPoint(x: 0, y: 0)
        guard width >= 3, height >= 3, lab.count >= width * height * 3 else { return start }
        let isWide = Double(width) / Double(height) > aspect
        let length = isWide ? width : height
        let span = min(max(Int((isWide ? Double(height) * aspect : Double(width) / aspect).rounded()), 1), length)
        guard span < length else { return start }
        // How much there is to see in each column (or row) of the photo.
        var weight = [Double](repeating: 0, count: length)
        for y in 1..<(height - 1) {
            for x in 1..<(width - 1) {
                let i = (y * width + x) * 3
                let edge = abs(lab[i + 3] - lab[i - 3]) + abs(lab[i + width * 3] - lab[i - width * 3])
                let l = lab[i], a = lab[i + 1], b = lab[i + 2]
                let isLit = l > 20 && l < 92
                let isSkin = isLit && a > 6 && a < 34 && b > 6 && b < 42 && b > a * 0.5
                weight[isWide ? x : y] += min(Double(edge), 40) + (isSkin ? skin : 0)
            }
        }
        var sum = weight[..<span].reduce(0, +)
        let total = max(weight.reduce(0, +), 1e-6)
        let slack = length - span
        // Everything being equal: the middle of a wide photo, a little above the middle of a tall one.
        let rest = Double(slack) * (isWide ? 0.5 : 0.35)
        var best = 0
        var bestScore = -Double.infinity
        for place in 0...slack {
            if place > 0 { sum += weight[place + span - 1] - weight[place - 1] }
            let score = sum / total - 0.12 * abs(Double(place) - rest) / Double(slack)
            if score > bestScore {
                bestScore = score
                best = place
            }
        }
        let at = Double(best) / Double(length)
        return isWide ? NormalizedPoint(x: at, y: 0) : NormalizedPoint(x: 0, y: at)
    }
}
