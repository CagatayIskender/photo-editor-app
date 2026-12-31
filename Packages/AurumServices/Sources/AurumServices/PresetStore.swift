import Foundation
import AurumCore

/// The user's saved presets, stored as one JSON file.
public actor PresetStore {
    private let fileURL: URL

    public init(fileURL: URL) {
        self.fileURL = fileURL
    }

    public static func defaultURL() -> URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return base.appendingPathComponent("presets.json")
    }

    public func all() -> [Preset] {
        (try? read()) ?? []
    }

    private func read() throws -> [Preset] {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        do {
            return try decoder.decode([Preset].self, from: Data(contentsOf: fileURL))
        } catch let error as CocoaError where error.code == .fileReadNoSuchFile {
            return []
        }
    }

    /// Only start over when the unreadable file has been kept for recovery.
    private func beforeChange() throws -> [Preset] {
        do {
            return try read()
        } catch {
            guard try fileURL.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile == true else { throw error }
            let backup = fileURL.appendingPathExtension("\(UUID().uuidString).bak")
            try FileManager.default.moveItem(at: fileURL, to: backup)
            return []
        }
    }

    public func add(_ preset: Preset) throws {
        var list = try beforeChange().filter { $0.id != preset.id }
        list.insert(preset, at: 0)
        try write(list)
    }

    public func remove(id: UUID) throws {
        try write(beforeChange().filter { $0.id != id })
    }

    private func write(_ list: [Preset]) throws {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        try FileManager.default.createDirectory(at: fileURL.deletingLastPathComponent(), withIntermediateDirectories: true)
        try encoder.encode(list).write(to: fileURL, options: .atomic)
    }
}
