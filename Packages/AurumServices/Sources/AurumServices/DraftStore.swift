import Foundation
import AurumCore

/// A saved draft as listed in the Vault.
public struct DraftSummary: Identifiable, Equatable, Sendable {
    public let id: UUID
    public let title: String
    public let modifiedAt: Date
    public let thumbnailURL: URL?
    /// The picture is missing or older than the edit, because the app was closed in the middle of it.
    public let isPictureBehind: Bool

    public init(id: UUID, title: String, modifiedAt: Date, thumbnailURL: URL?, isPictureBehind: Bool = false) {
        self.id = id
        self.title = title
        self.modifiedAt = modifiedAt
        self.thumbnailURL = thumbnailURL
        self.isPictureBehind = isPictureBehind
    }
}

public protocol DraftStore: Sendable {
    /// `modifiedAt` is when the edit last changed; nil means now. Without a
    /// thumbnail the draft keeps the one it has.
    func save(_ document: EditDocument, thumbnailJPEG: Data?, modifiedAt: Date?) async throws
    /// Refresh the optional picture without rewriting a safely stored edit.
    func saveThumbnail(_ jpeg: Data, for id: UUID) async throws
    func load(id: UUID) async throws -> EditDocument
    func list() async -> [DraftSummary]
    func delete(id: UUID) async throws
    /// Which of `fileNames` any draft uses. Throws when a draft can't be read,
    /// so nothing is deleted on a guess.
    func mentioned(_ fileNames: [String]) async throws -> Set<String>
}

/// Looks for file names in the drafts of a folder as text, so a draft written
/// by another version of the app counts too.
enum DraftText {
    static func mentioned(_ fileNames: [String], in directory: URL) throws -> Set<String> {
        guard !fileNames.isEmpty, FileManager.default.fileExists(atPath: directory.path) else { return [] }
        var found: Set<String> = []
        for url in try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil) where url.pathExtension == "json" {
            let text = try String(contentsOf: url, encoding: .utf8)
            for name in fileNames where !found.contains(name) && text.contains(name) { found.insert(name) }
        }
        return found
    }
}

extension DraftStore {
    public func save(_ document: EditDocument, thumbnailJPEG: Data?) async throws {
        try await save(document, thumbnailJPEG: thumbnailJPEG, modifiedAt: nil)
    }
}

/// Stores each draft as `<id>.json` plus `<id>.jpg` in a directory
/// (Application Support/Drafts in the app). The original photo
/// is not part of a draft; see `MediaFiles` for when AURUM keeps a copy.
public actor FileDraftStore: DraftStore {
    private let directory: URL
    private let catalog: LookCatalog?

    public init(directory: URL, catalog: LookCatalog? = nil) {
        self.directory = directory
        self.catalog = catalog
    }

    /// The default location inside Application Support.
    public static func defaultDirectory() -> URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return base.appendingPathComponent("Drafts", isDirectory: true)
    }

    private func ensureDirectory() throws {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    private func jsonURL(_ id: UUID) -> URL { directory.appendingPathComponent("\(id.uuidString).json") }
    private func thumbURL(_ id: UUID) -> URL { directory.appendingPathComponent("\(id.uuidString).jpg") }

    public func save(_ document: EditDocument, thumbnailJPEG: Data?, modifiedAt: Date?) async throws {
        try ensureDirectory()
        var doc = document
        doc.modifiedAt = modifiedAt ?? Date()
        try doc.encoded().write(to: jsonURL(doc.id), options: .atomic)
        // A missing picture can be rebuilt from the JSON.
        if let thumbnailJPEG { try? saveThumbnail(thumbnailJPEG, for: doc.id) }
    }

    public func saveThumbnail(_ jpeg: Data, for id: UUID) throws {
        try jpeg.write(to: thumbURL(id), options: .atomic)
    }

    public func load(id: UUID) async throws -> EditDocument {
        try EditDocument.decode(from: Data(contentsOf: jsonURL(id)))
    }

    public func list() async -> [DraftSummary] {
        guard let files = try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil) else { return [] }
        let summaries: [DraftSummary] = files
            .filter { $0.pathExtension == "json" }
            .compactMap { url -> DraftSummary? in
                guard let data = try? Data(contentsOf: url), let doc = try? EditDocument.decode(from: data) else { return nil }
                let thumb = thumbURL(doc.id)
                let pictured = Self.writtenAt(thumb)
                return DraftSummary(
                    id: doc.id,
                    title: title(for: doc),
                    modifiedAt: doc.modifiedAt,
                    thumbnailURL: pictured == nil ? nil : thumb,
                    isPictureBehind: (pictured ?? .distantPast) < (Self.writtenAt(url) ?? .distantPast)
                )
            }
        return summaries.sorted { $0.modifiedAt > $1.modifiedAt }
    }

    private static func writtenAt(_ url: URL) -> Date? {
        (try? FileManager.default.attributesOfItem(atPath: url.path))?[.modificationDate] as? Date
    }

    public func mentioned(_ fileNames: [String]) async throws -> Set<String> {
        try DraftText.mentioned(fileNames, in: directory)
    }

    /// Names a draft after its looks, for example "Linen + Graphite".
    func title(for doc: EditDocument) -> String {
        let names = doc.lookApplications.compactMap { catalog?.look(id: $0.lookID)?.name }
        return names.isEmpty ? "Untitled edit" : names.joined(separator: " + ")
    }

    public func delete(id: UUID) async throws {
        try? FileManager.default.removeItem(at: thumbURL(id))
        try FileManager.default.removeItem(at: jsonURL(id))
    }
}
