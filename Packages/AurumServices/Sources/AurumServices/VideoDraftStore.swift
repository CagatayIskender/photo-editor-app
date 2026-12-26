import Foundation
import AurumCore

/// A saved video edit as listed in the Salon and the Vault.
public struct VideoDraftSummary: Identifiable, Equatable, Sendable {
    public let id: UUID
    public let templateID: String?
    /// The look over the whole video, if any.
    public let lookID: String?
    public let modifiedAt: Date
    public let duration: Seconds
    public let thumbnailURL: URL?

    public init(id: UUID, templateID: String?, lookID: String?, modifiedAt: Date, duration: Seconds, thumbnailURL: URL?) {
        self.id = id
        self.templateID = templateID
        self.lookID = lookID
        self.modifiedAt = modifiedAt
        self.duration = duration
        self.thumbnailURL = thumbnailURL
    }
}

/// Keeps video edits while they are being made: `<id>.json` and a `<id>.jpg`
/// poster (Application Support/VideoDrafts in the app). Photos and clips are
/// not part of a draft; see `MediaFiles` for when AURUM keeps a copy.
public actor VideoDraftStore {
    private let directory: URL

    public init(directory: URL) {
        self.directory = directory
    }

    /// The default location inside Application Support.
    public static func defaultDirectory() -> URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return base.appendingPathComponent("VideoDrafts", isDirectory: true)
    }

    private func jsonURL(_ id: UUID) -> URL { directory.appendingPathComponent("\(id.uuidString).json") }
    private func posterURL(_ id: UUID) -> URL { directory.appendingPathComponent("\(id.uuidString).jpg") }

    public func contains(id: UUID) -> Bool {
        FileManager.default.fileExists(atPath: jsonURL(id).path)
    }

    public func save(_ draft: VideoDraft) throws {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try draft.encoded().write(to: jsonURL(draft.id), options: .atomic)
    }

    /// Pictures a draft. Does nothing when it was deleted meanwhile.
    public func setPoster(_ jpeg: Data, for id: UUID) throws {
        guard contains(id: id) else { return }
        try jpeg.write(to: posterURL(id), options: .atomic)
    }

    public func load(id: UUID) throws -> VideoDraft {
        try VideoDraft.decode(from: Data(contentsOf: jsonURL(id)))
    }

    public func list() -> [VideoDraftSummary] {
        guard let files = try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil) else { return [] }
        return files
            .filter { $0.pathExtension == "json" }
            .compactMap { url -> VideoDraftSummary? in
                guard let data = try? Data(contentsOf: url), let draft = try? VideoDraft.decode(from: data) else { return nil }
                let poster = posterURL(draft.id)
                return VideoDraftSummary(
                    id: draft.id, templateID: draft.project.templateID, lookID: draft.project.lookID,
                    modifiedAt: draft.project.modifiedAt, duration: draft.project.duration,
                    thumbnailURL: FileManager.default.fileExists(atPath: poster.path) ? poster : nil
                )
            }
            .sorted { $0.modifiedAt > $1.modifiedAt }
    }

    /// Which of `fileNames` any draft uses; throws when one can't be read.
    public func mentioned(_ fileNames: [String]) throws -> Set<String> {
        try DraftText.mentioned(fileNames, in: directory)
    }

    public func delete(id: UUID) throws {
        try? FileManager.default.removeItem(at: posterURL(id))
        try FileManager.default.removeItem(at: jsonURL(id))
    }
}

extension VideoProject {
    /// The look graded over the whole video, if any.
    public var lookID: String? {
        for operation in operations {
            if case .look(let look) = operation.kind { return look.lookID }
        }
        return nil
    }
}
