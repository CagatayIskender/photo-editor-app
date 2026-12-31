import Foundation

/// Which photo a carousel is cut from, and how.
public struct CarouselCut: Codable, Equatable, Sendable {
    public var source: SourceAsset
    public var count: Int
    public var aspect: AspectPreset
    /// Where the strip lies on the photo's free side: 0 left or top, 1 right or bottom.
    public var position: Double

    public init(source: SourceAsset, count: Int = 3, aspect: AspectPreset = .portrait, position: Double = 0.5) {
        self.source = source
        self.count = count
        self.aspect = aspect
        self.position = position
    }
}

/// Which photo a 3D move is made from, and the move.
public struct DepthScene: Codable, Equatable, Sendable {
    public var source: SourceAsset
    public var preset: DepthMotionPreset
    public var intensity: Double

    public init(source: SourceAsset, preset: DepthMotionPreset = .dolly, intensity: Double = 0.6) {
        self.source = source
        self.preset = preset
        self.intensity = intensity
    }
}

/// A collage, a carousel or a 3D move as it was left. The Android app writes
/// the same JSON.
public struct AtelierDraft: Equatable, Identifiable, Sendable {
    public enum Work: Equatable, Sendable {
        case collage(CollageProject)
        case carousel(CarouselCut)
        case depthMotion(DepthScene)
    }

    public let id: UUID
    /// In whole seconds, as it is stored.
    public var modifiedAt: Date
    public var work: Work

    public init(id: UUID = UUID(), modifiedAt: Date = Date(), work: Work) {
        self.id = id
        self.modifiedAt = Date(timeIntervalSince1970: modifiedAt.timeIntervalSince1970.rounded(.down))
        self.work = work
    }

    /// Every photo the work needs, each once.
    public var mediaIdentifiers: Set<String> {
        switch work {
        case .collage(let collage): return Set(collage.cells.compactMap { $0?.source.localIdentifier })
        case .carousel(let cut): return [cut.source.localIdentifier]
        case .depthMotion(let scene): return [scene.source.localIdentifier]
        }
    }

    /// Empty cells are intentional and never count as missing photos.
    public func recovery(missing: Set<String>) -> DraftRecovery<AtelierDraft> {
        guard let left = without(missing) else { return .unavailable }
        guard case .collage(let original) = work, case .collage(let remaining) = left.work,
              remaining.filledCount < original.filledCount else { return .complete(self) }
        return .partial(missingCount: original.filledCount - remaining.filledCount) {
            AtelierDraft(work: left.work)
        }
    }

    /// The same work with the `missing` photos taken out of a collage. Nil when nothing is left to work on.
    public func without(_ missing: Set<String>) -> AtelierDraft? {
        guard !mediaIdentifiers.isDisjoint(with: missing) else { return self }
        guard case .collage(var collage) = work else { return nil }
        for (index, cell) in collage.cells.enumerated() {
            if let cell, missing.contains(cell.source.localIdentifier) { collage.assign(nil, at: index) }
        }
        guard collage.filledCount > 0 else { return nil }
        var draft = self
        draft.work = .collage(collage)
        return draft
    }

    public func encoded() throws -> Data {
        try EditDocument.makeEncoder().encode(self)
    }

    /// Throws when `data` holds no work this version knows.
    public static func decode(from data: Data) throws -> AtelierDraft {
        try EditDocument.makeDecoder().decode(AtelierDraft.self, from: data)
    }
}

extension AtelierDraft: Codable {
    private enum CodingKeys: String, CodingKey {
        case id, modifiedAt, collage, carousel, depthMotion
    }

    public init(from decoder: Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        let found: [Work] = [
            try values.decodeIfPresent(CollageProject.self, forKey: .collage).map { .collage($0) },
            try values.decodeIfPresent(CarouselCut.self, forKey: .carousel).map { .carousel($0) },
            try values.decodeIfPresent(DepthScene.self, forKey: .depthMotion).map { .depthMotion($0) }
        ].compactMap { $0 }
        guard found.count == 1 else {
            throw DecodingError.dataCorrupted(.init(codingPath: decoder.codingPath, debugDescription: "Expected one kind of work"))
        }
        self.init(id: try values.decode(UUID.self, forKey: .id), modifiedAt: try values.decode(Date.self, forKey: .modifiedAt), work: found[0])
    }

    public func encode(to encoder: Encoder) throws {
        var values = encoder.container(keyedBy: CodingKeys.self)
        try values.encode(id, forKey: .id)
        try values.encode(modifiedAt, forKey: .modifiedAt)
        switch work {
        case .collage(let collage): try values.encode(collage, forKey: .collage)
        case .carousel(let cut): try values.encode(cut, forKey: .carousel)
        case .depthMotion(let scene): try values.encode(scene, forKey: .depthMotion)
        }
    }
}
