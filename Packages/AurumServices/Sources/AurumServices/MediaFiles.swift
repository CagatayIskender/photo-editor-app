import AVFoundation
import CoreImage
import Foundation
import ImageIO
import UIKit
import AurumCore

/// Photos and videos AURUM keeps in its own Documents folder, named by a
/// `file://` identifier wherever a Photos identifier could stand:
///
/// - `Captures` holds what the camera took. A capture is written here before
///   anything else happens to it, so it can't be lost to a missing permission
///   or a crash. It stays until it is released (added to Photos, or thrown
///   away by the user) and no edit needs it.
/// - `Picked` holds copies of photos the user picked while AURUM can't read
///   them in the library. A copy stays as long as an edit needs it.
public struct MediaFiles: Sendable {
    private let documents: URL

    public init(documents: URL? = nil) {
        self.documents = documents
            ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
    }

    private var captures: URL { documents.appendingPathComponent("Captures", isDirectory: true) }
    private var picked: URL { documents.appendingPathComponent("Picked", isDirectory: true) }
    private static let releasedExtension = "released"

    // MARK: Identifiers

    /// An identifier for a file, for media that is not in the library.
    public static func identifier(for file: URL) -> String { file.absoluteString }

    /// The file a `file://` identifier points to, or nil for a Photos identifier.
    public static func url(from identifier: String) -> URL? {
        guard identifier.hasPrefix("file://"), let url = URL(string: identifier), url.isFileURL else { return nil }
        // The app's folder moves when the app is updated; the file inside Documents stays the same.
        if !FileManager.default.fileExists(atPath: url.path),
           let inside = url.path.range(of: "/Documents/"),
           let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first {
            return documents.appendingPathComponent(String(url.path[inside.upperBound...]))
        }
        return url
    }

    // MARK: Writing

    /// Where the camera writes its next file.
    public func newCapture(fileExtension: String) throws -> URL { try newFile(in: captures, fileExtension) }

    /// Where a copy of a picked photo or video goes.
    public func newPicked(fileExtension: String) throws -> URL { try newFile(in: picked, fileExtension) }

    /// Writes a photo just taken, and returns once it is on disk.
    public func keepCapture(_ data: Data, fileExtension: String) async throws -> URL {
        let url = try newCapture(fileExtension: fileExtension)
        try await Task.detached(priority: .userInitiated) { try data.write(to: url, options: .atomic) }.value
        return url
    }

    private func newFile(in folder: URL, _ fileExtension: String) throws -> URL {
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder.appendingPathComponent("AURUM-\(UUID().uuidString)").appendingPathExtension(fileExtension)
    }

    // MARK: Tidying

    /// Says a capture no longer has to be kept for its own sake: it is in the
    /// library, or the user threw it away. Does nothing for other files.
    public func release(_ file: URL) {
        guard isCapture(file) else { return }
        FileManager.default.createFile(atPath: marker(of: file).path, contents: nil)
    }

    private func isCapture(_ file: URL) -> Bool { file.deletingLastPathComponent().lastPathComponent == "Captures" }
    private func marker(of file: URL) -> URL { file.appendingPathExtension(Self.releasedExtension) }
    private func isReleased(_ file: URL) -> Bool { FileManager.default.fileExists(atPath: marker(of: file).path) }

    /// Everything kept at this moment. Taken at launch, before anything new can
    /// be picked or shot, so tidying never touches what is in use.
    public func all() -> [URL] {
        [captures, picked].flatMap { folder in
            (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []
        }
        .filter { $0.pathExtension != Self.releasedExtension }
    }

    /// Deletes those of `files` that no edit needs, and returns the captures
    /// that exist nowhere else, which are never deleted. `needed` holds file names.
    public func tidy(_ files: [URL], needed: Set<String>) -> [URL] {
        var onlyCopies: [URL] = []
        for file in files where !needed.contains(file.lastPathComponent) {
            if isCapture(file), !isReleased(file) {
                onlyCopies.append(file)
            } else {
                try? FileManager.default.removeItem(at: file)
                try? FileManager.default.removeItem(at: marker(of: file))
            }
        }
        return onlyCopies
    }

    // MARK: Reading

    /// The photo in a file, upright, its longest side at most `maxPixelSize`.
    public static func image(at url: URL, maxPixelSize: CGFloat?) throws -> CIImage {
        guard let image = CIImage(contentsOf: url, options: [.applyOrientationProperty: true]) else { throw PhotoLibraryError.loadFailed }
        return fitted(image, maxPixelSize: maxPixelSize)
    }

    static func fitted(_ image: CIImage, maxPixelSize: CGFloat?) -> CIImage {
        let upright = image.transformed(by: CGAffineTransform(translationX: -image.extent.minX, y: -image.extent.minY))
        let longest = max(upright.extent.width, upright.extent.height)
        guard let maxPixelSize, longest > maxPixelSize else { return upright }
        let scale = maxPixelSize / longest
        return upright.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
    }

    /// The size of the photo in a file as it is seen, after its orientation is applied.
    public static func photoSize(at url: URL) -> PixelSize? {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = properties[kCGImagePropertyPixelWidth] as? Int,
              let height = properties[kCGImagePropertyPixelHeight] as? Int else { return nil }
        // Orientations 5 to 8 lie on their side.
        let isTurned = (properties[kCGImagePropertyOrientation] as? Int ?? 1) >= 5
        return isTurned ? PixelSize(width: height, height: width) : PixelSize(width: width, height: height)
    }

    /// When the photo in a file was taken, from its own record.
    public static func dateTaken(at url: URL) -> Date? {
        guard let text = writtenDate(at: url) else { return nil }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy:MM:dd HH:mm:ss"
        return formatter.date(from: text)
    }

    /// The date as the camera wrote it, such as "2024:07:19 18:03:11".
    static func writtenDate(at url: URL) -> String? {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let exif = properties[kCGImagePropertyExifDictionary] as? [CFString: Any],
              let text = exif[kCGImagePropertyExifDateTimeOriginal] as? String else { return nil }
        return text
    }

    /// A video file's size as it is seen and its length, or nil when it can't be played.
    public static func video(at url: URL) async -> (size: PixelSize, duration: Double)? {
        let asset = AVURLAsset(url: url)
        guard let duration = try? await asset.load(.duration).seconds, duration.isFinite, duration > 0,
              let track = try? await asset.loadTracks(withMediaType: .video).first,
              let (natural, transform) = try? await track.load(.naturalSize, .preferredTransform) else { return nil }
        let seen = CGRect(origin: .zero, size: natural).applying(transform)
        return (PixelSize(width: Int(abs(seen.width).rounded()), height: Int(abs(seen.height).rounded())), duration)
    }

    /// A small picture of a photo or video file.
    static func thumbnail(at url: URL, maxPixelSize: CGFloat) async -> UIImage? {
        if let source = CGImageSourceCreateWithURL(url as CFURL, nil), CGImageSourceGetCount(source) > 0 {
            let options: [CFString: Any] = [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: Int(maxPixelSize)
            ]
            if let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) { return UIImage(cgImage: image) }
        }
        let generator = AVAssetImageGenerator(asset: AVURLAsset(url: url))
        generator.appliesPreferredTrackTransform = true
        generator.maximumSize = CGSize(width: maxPixelSize, height: maxPixelSize)
        return (try? await generator.image(at: .zero).image).map { UIImage(cgImage: $0) }
    }
}
