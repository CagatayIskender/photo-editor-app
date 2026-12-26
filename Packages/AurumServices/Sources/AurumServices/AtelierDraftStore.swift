import Foundation
import AurumCore

/// A saved collage, carousel or 3D move as listed in the Salon and the Vault.
public struct AtelierDraftSummary: Identifiable, Equatable, Sendable {
    public enum Kind: Equatable, Sendable { case collage, carousel, depthMotion }

    public let id: UUID
    public let kind: Kind
    public let modifiedAt: Date
    public let thumbnailURL: URL?
    /// The picture is missing or older than the work, because the app was closed in the middle of it.
    public let isPictureBehind: Bool

    public init(id: UUID, kind: Kind, modifiedAt: Date, thumbnailURL: URL?, isPictureBehind: Bool = false) {
        self.id = id
        self.kind = kind
        self.modifiedAt = modifiedAt
        self.thumbnailURL = thumbnailURL
        self.isPictureBehind = isPictureBehind
    }
}

/// Keeps collages, carousels and 3D moves while they are being made:
/// `<id>.json` and a `<id>.jpg` picture (Application Support/AtelierDrafts in
/// the app). Photos are not part of a draft; see `MediaFiles` for when AURUM
/// keeps a copy.
public actor AtelierDraftStore {
    private let directory: URL

    public init(directory: URL) {
        self.directory = directory
    }

    /// The default location inside Application Support.
    public static func defaultDirectory() -> URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return base.appendingPathComponent("AtelierDrafts", isDirectory: true)
    }

    private func jsonURL(_ id: UUID) -> URL { directory.appendingPathComponent("\(id.uuidString).json") }
    private func pictureURL(_ id: UUID) -> URL { directory.appendingPathComponent("\(id.uuidString).jpg") }

    public func contains(id: UUID) -> Bool {
        FileManager.default.fileExists(atPath: jsonURL(id).path)
    }

    /// Which of `fileNames` any draft uses; throws when one can't be read.
    public func mentioned(_ fileNames: [String]) throws -> Set<String> {
        try DraftText.mentioned(fileNames, in: directory)
    }

    public func save(_ draft: AtelierDraft) throws {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try draft.encoded().write(to: jsonURL(draft.id), options: .atomic)
    }

    /// Pictures a draft. Does nothing when it was deleted or changed meanwhile.
    public func setPicture(_ jpeg: Data, for draft: AtelierDraft) throws {
        guard (try? load(id: draft.id)) == draft else { return }
        try jpeg.write(to: pictureURL(draft.id), options: .atomic)
    }

    public func load(id: UUID) throws -> AtelierDraft {
        try AtelierDraft.decode(from: Data(contentsOf: jsonURL(id)))
    }

    public func list() -> [AtelierDraftSummary] {
        guard let files = try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil) else { return [] }
        return files
            .filter { $0.pathExtension == "json" }
            .compactMap { url -> AtelierDraftSummary? in
                guard let data = try? Data(contentsOf: url), let draft = try? AtelierDraft.decode(from: data) else { return nil }
                let kind: AtelierDraftSummary.Kind
                switch draft.work {
                case .collage: kind = .collage
                case .carousel: kind = .carousel
                case .depthMotion: kind = .depthMotion
                }
                let picture = pictureURL(draft.id)
                let pictured = Self.writtenAt(picture)
                return AtelierDraftSummary(
                    id: draft.id, kind: kind, modifiedAt: draft.modifiedAt,
                    thumbnailURL: pictured == nil ? nil : picture,
                    isPictureBehind: (pictured ?? .distantPast) < (Self.writtenAt(url) ?? .distantPast)
                )
            }
            .sorted { $0.modifiedAt > $1.modifiedAt }
    }

    public func delete(id: UUID) throws {
        try? FileManager.default.removeItem(at: pictureURL(id))
        try FileManager.default.removeItem(at: jsonURL(id))
    }

    private static func writtenAt(_ url: URL) -> Date? {
        (try? FileManager.default.attributesOfItem(atPath: url.path))?[.modificationDate] as? Date
    }
}
