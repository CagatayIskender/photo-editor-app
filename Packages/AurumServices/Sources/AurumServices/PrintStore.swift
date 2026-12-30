import CoreGraphics
import Foundation
import ImageIO
import AurumCore

/// A finished picture as shown in the Salon and the Vault.
public struct PrintSummary: Identifiable, Equatable, Sendable {
    public let record: PrintRecord
    public let thumbnailURL: URL?
    public var id: UUID { record.id }

    public init(record: PrintRecord, thumbnailURL: URL?) {
        self.record = record
        self.thumbnailURL = thumbnailURL
    }
}

/// Remembers what was saved to the library: `index.json`, newest first, and a
/// `<id>.jpg` thumbnail of the exact picture. Deleting a print here never
/// touches the photo in the user's library.
public actor PrintStore {
    public static let thumbnailPixelSize = 720

    private let directory: URL
    private var cache: [PrintRecord]?

    public init(directory: URL) {
        self.directory = directory
    }

    /// The default location inside Application Support.
    public static func defaultDirectory() -> URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return base.appendingPathComponent("Prints", isDirectory: true)
    }

    private var indexURL: URL { directory.appendingPathComponent("index.json") }
    private func fileURL(_ id: UUID) -> URL { directory.appendingPathComponent("\(id.uuidString).jpg") }

    public func list() -> [PrintSummary] {
        records().map { PrintSummary(record: $0, thumbnailURL: thumbnailURL(for: $0.id)) }
    }

    public func thumbnailURL(for id: UUID) -> URL? {
        let url = fileURL(id)
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }

    /// Adds a print from the encoded picture that was saved, and returns its
    /// thumbnail. `assetID` names it in the library, so it can be shared from the
    /// Vault later. `createdAt` is when the save began: work changed after that is
    /// not in the print. The photo is already in the library by now, so a full disk
    /// here must not make the save look failed: the print is then not listed.
    @discardableResult
    public func record(kind: String = PrintRecord.photo, documentID: UUID? = nil, lookID: String? = nil, assetID: String? = nil, rollID: UUID? = nil, window: NormalizedRect? = nil, createdAt: Date = Date(), picture: Data) -> (record: PrintRecord, thumbnail: CGImage)? {
        guard let source = CGImageSourceCreateWithData(picture as CFData, nil),
              let thumbnail = Self.thumbnail(of: source) else { return nil }
        let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any]
        let record = PrintRecord(
            createdAt: createdAt, kind: kind, documentID: documentID, lookID: lookID, assetID: assetID,
            width: properties?[kCGImagePropertyPixelWidth] as? Int ?? thumbnail.width,
            height: properties?[kCGImagePropertyPixelHeight] as? Int ?? thumbnail.height,
            rollID: rollID, window: window
        )
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            try write(thumbnail, to: fileURL(record.id))
            try write([record] + records())
        } catch {
            // Not listed; see above.
        }
        return (record, thumbnail)
    }

    public func delete(id: UUID) throws {
        try write(records().filter { $0.id != id })
        try? FileManager.default.removeItem(at: fileURL(id))
    }

    private func records() -> [PrintRecord] {
        if let cache { return cache }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        let loaded = (try? Data(contentsOf: indexURL)).flatMap { try? decoder.decode([PrintRecord].self, from: $0) } ?? []
        cache = loaded
        return loaded
    }

    private func write(_ list: [PrintRecord]) throws {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        try encoder.encode(list).write(to: indexURL, options: .atomic)
        cache = list
    }

    /// Decodes only a small copy, so a 48 MP picture costs little memory.
    private static func thumbnail(of source: CGImageSource) -> CGImage? {
        CGImageSourceCreateThumbnailAtIndex(source, 0, [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: thumbnailPixelSize
        ] as [CFString: Any] as CFDictionary)
    }

    private func write(_ image: CGImage, to url: URL) throws {
        let data = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(data, "public.jpeg" as CFString, 1, nil) else { throw CocoaError(.fileWriteUnknown) }
        CGImageDestinationAddImage(destination, image, [kCGImageDestinationLossyCompressionQuality: 0.88] as [CFString: Any] as CFDictionary)
        guard CGImageDestinationFinalize(destination) else { throw CocoaError(.fileWriteUnknown) }
        try (data as Data).write(to: url, options: .atomic)
    }
}
