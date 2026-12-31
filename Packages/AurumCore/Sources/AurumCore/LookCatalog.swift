import Foundation

/// The full set of looks and collections, loaded from `catalog.json`.
public struct LookCatalog: Codable, Equatable, Sendable {
    public var version: Int
    public var collections: [LookCollection]
    public var looks: [LookRecipe]
    /// Ids of looks that left the catalogue, each with the look that opens in its place.
    public var retired: [String: String]

    public init(version: Int = 1, collections: [LookCollection], looks: [LookRecipe], retired: [String: String] = [:]) {
        self.version = version
        self.collections = collections
        self.looks = looks
        self.retired = retired
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        version = try c.decode(Int.self, forKey: .version)
        collections = try c.decode([LookCollection].self, forKey: .collections)
        looks = try c.decode([LookRecipe].self, forKey: .looks)
        retired = try c.decodeIfPresent([String: String].self, forKey: .retired) ?? [:]
    }

    public enum LoadError: Error, Equatable {
        case duplicateLookID(String)
        case unknownCollection(lookID: String, collection: String)
    }

    /// Decodes and validates a catalogue.
    public static func decode(from data: Data) throws -> LookCatalog {
        let catalog = try JSONDecoder().decode(LookCatalog.self, from: data)
        try catalog.validate()
        return catalog
    }

    /// Checks ids are unique and every look belongs to a known collection.
    public func validate() throws {
        var seen = Set<String>()
        let collectionIDs = Set(collections.map(\.id))
        for look in looks {
            guard seen.insert(look.id).inserted else { throw LoadError.duplicateLookID(look.id) }
            guard collectionIDs.contains(look.collection) else {
                throw LoadError.unknownCollection(lookID: look.id, collection: look.collection)
            }
        }
    }

    /// The look with this id, or the one that replaced it. Saved edits may
    /// name looks that have left the catalogue.
    public func look(id: String) -> LookRecipe? {
        if let look = looks.first(where: { $0.id == id }) { return look }
        guard let current = retired[id] else { return nil }
        return looks.first { $0.id == current }
    }

    /// The id this id goes by today.
    public func currentID(of id: String) -> String { look(id: id)?.id ?? id }

    /// The application under its look's id of today, so lists can mark it.
    public func current(_ application: LookApplication) -> LookApplication {
        var out = application
        out.lookID = currentID(of: application.lookID)
        return out
    }

    public func looks(in collectionID: String) -> [LookRecipe] {
        looks.filter { $0.collection == collectionID }
    }

    /// The look `offset` places away from `lookID` within its collection,
    /// wrapping around. Powers swipe-to-cycle on the Studio canvas.
    public func neighbour(of lookID: String, offset: Int) -> LookRecipe? {
        guard let current = look(id: lookID) else { return nil }
        let siblings = looks(in: current.collection)
        guard let index = siblings.firstIndex(where: { $0.id == current.id }), !siblings.isEmpty else { return nil }
        let count = siblings.count
        let next = ((index + offset) % count + count) % count
        return siblings[next]
    }

    // MARK: Search

    /// Words that should find each other, for example "90s" finds "retro".
    static let synonyms: [String: [String]] = [
        "90s": ["retro", "vhs", "camcorder"],
        "y2k": ["2000s", "chrome", "glossy"],
        "warm": ["golden", "sunlit", "amber"],
        "cool": ["blue", "cold", "frost"],
        "bw": ["monochrome", "black and white", "noir"],
        "sparkle": ["glitter", "bling", "diamond", "shimmer"],
        "dreamy": ["haze", "soft", "glow"],
        "moody": ["dark", "noir", "shadow"],
        "film": ["analog", "35mm", "grain"],
        // Turkish words people type; look names and tags are English.
        "sıcak": ["warm", "golden"],
        "soğuk": ["cool", "cold"],
        "siyah": ["bw"],
        "beyaz": ["bw"],
        "sinematik": ["cinematic", "movie"],
        "gece": ["night"],
        "yumuşak": ["soft"],
        "gren": ["grain"],
        "mavi": ["blue"],
        "yeşil": ["green"],
        "pastel": ["pastel"],
        "canlı": ["vivid"],
        "yaz": ["summer"],
        "kış": ["winter"],
        "sonbahar": ["autumn"],
        "ışıltı": ["sparkle"],
        "parıltı": ["glow", "sparkle"],
        "karanlık": ["dark", "moody"],
        "kaset": ["tape", "vhs"],
        "seyahat": ["travel"],
        "portre": ["portrait", "skin"]
    ]

    /// Ranks looks against a free-text query. Name matches rank above
    /// collection and tag matches. Returns all looks for an empty query.
    public func search(_ query: String) -> [LookRecipe] {
        let terms = Self.expand(query)
        guard !terms.isEmpty else { return looks }
        let names = Dictionary(collections.map { ($0.id, Self.folded($0.name)) }, uniquingKeysWith: { first, _ in first })
        let scored: [(LookRecipe, Int)] = looks.compactMap { look -> (LookRecipe, Int)? in
            let name = Self.folded(look.name)
            let collection = names[look.collection] ?? Self.folded(look.collection)
            let tags = look.tags.map(Self.folded)
            var score = 0
            for term in terms {
                if name.contains(term) { score += 3 }
                if collection.contains(term) { score += 2 }
                if tags.contains(where: { $0.contains(term) }) { score += 1 }
            }
            return score > 0 ? (look, score) : nil
        }
        return scored
            .sorted { $0.1 != $1.1 ? $0.1 > $1.1 : $0.0.name < $1.0.name }
            .map(\.0)
    }

    /// Fold before splitting words so the dot in İ never cuts a word in two.
    private static func folded(_ text: String) -> String {
        let lower = text.lowercased()
        if lower.utf8.allSatisfy({ $0 < 128 }) { return lower }
        var result = ""
        for scalar in lower.decomposedStringWithCanonicalMapping.unicodeScalars where !CharacterSet.nonBaseCharacters.contains(scalar) {
            result.unicodeScalars.append(scalar == "ı" ? "i" : scalar)
        }
        return result
    }

    // Different spellings can fold to the same key. Keep all their synonyms.
    private static let searchWords = synonyms.map { (folded($0.key), $0.value.map(folded)) }

    static func expand(_ query: String) -> [String] {
        let base = folded(query)
            .components(separatedBy: CharacterSet.alphanumerics.inverted)
            .filter { !$0.isEmpty }
        var out = base
        for word in base {
            for (key, values) in searchWords {
                if key == word { out.append(contentsOf: values) }
                if values.contains(word) { out.append(key) }
            }
        }
        var seen = Set<String>()
        return out.filter { seen.insert($0).inserted }
    }
}
