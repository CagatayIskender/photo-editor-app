import AVFoundation
import CoreImage
import Photos
import UIKit
import AurumCore

/// A photo the user can pick, independent of PhotoKit so previews and tests
/// can supply their own.
public struct LibraryPhoto: Identifiable, Hashable, Sendable {
    public let id: String
    public let pixelSize: PixelSize
    public let creationDate: Date?

    public init(id: String, pixelSize: PixelSize, creationDate: Date?) {
        self.id = id
        self.pixelSize = pixelSize
        self.creationDate = creationDate
    }
}

/// A video the user can pick.
public struct LibraryVideo: Identifiable, Hashable, Sendable {
    public let id: String
    public let pixelSize: PixelSize
    public let duration: Double
    public let creationDate: Date?

    public init(id: String, pixelSize: PixelSize, duration: Double, creationDate: Date?) {
        self.id = id
        self.pixelSize = pixelSize
        self.duration = duration
        self.creationDate = creationDate
    }
}

public enum LibraryAccess: Sendable {
    case notDetermined, full, limited, denied
}

public protocol PhotoLibraryService: Sendable {
    func access() -> LibraryAccess
    func requestAccess() async -> LibraryAccess
    /// Most recent photos first.
    func recentPhotos(limit: Int) async -> [LibraryPhoto]
    func thumbnail(for id: String, side: CGFloat) async -> UIImage?
    /// Loads the photo as a CIImage, downscaled so its longest side is at most
    /// `maxPixelSize` (nil loads full resolution).
    func image(for id: String, maxPixelSize: CGFloat?) async throws -> CIImage
    /// The day the photo was taken, or nil when nothing says so. A date is never made up.
    func dayTaken(for id: String) async -> CalendarDay?
    /// Saves encoded image data as a new photo and returns its identifier. With
    /// add-only access the identifier can't be read until the user allows more.
    @discardableResult
    func save(_ data: Data, fileExtension: String) async throws -> String?
    /// The video for a library identifier, downloading from iCloud if needed.
    func videoAsset(for id: String) async throws -> AVAsset
    /// Saves a movie file as a new video in the library and returns its identifier.
    @discardableResult
    func saveVideo(at url: URL) async throws -> String?
    /// Writes the photo or video as it stands in the library to a temporary file, to be shared.
    func file(for id: String) async throws -> URL
    /// False when the photo or video is no longer in the library.
    func contains(_ id: String) async -> Bool
}

extension PhotoLibraryService {
    public func contains(_ id: String) async -> Bool { true }
    public func dayTaken(for id: String) async -> CalendarDay? { nil }
    public func videoAsset(for id: String) async throws -> AVAsset { throw PhotoLibraryError.notFound }
    public func saveVideo(at url: URL) async throws -> String? { throw PhotoLibraryError.notFound }
    public func file(for id: String) async throws -> URL { throw PhotoLibraryError.notFound }
}

public enum PhotoLibraryError: Error {
    case notFound
    case loadFailed
    case notAuthorized
}

/// PhotoKit implementation. Reads the files AURUM keeps itself too; see `MediaFiles`.
public final class LivePhotoLibrary: PhotoLibraryService, @unchecked Sendable {
    private let imageManager = PHCachingImageManager()

    public init() {}

    public func access() -> LibraryAccess {
        Self.map(PHPhotoLibrary.authorizationStatus(for: .readWrite))
    }

    public func requestAccess() async -> LibraryAccess {
        Self.map(await PHPhotoLibrary.requestAuthorization(for: .readWrite))
    }

    static func map(_ status: PHAuthorizationStatus) -> LibraryAccess {
        switch status {
        case .authorized: return .full
        case .limited: return .limited
        case .notDetermined: return .notDetermined
        default: return .denied
        }
    }

    public func recentPhotos(limit: Int) async -> [LibraryPhoto] {
        let options = PHFetchOptions()
        options.sortDescriptors = [NSSortDescriptor(key: "creationDate", ascending: false)]
        options.fetchLimit = limit
        let result = PHAsset.fetchAssets(with: .image, options: options)
        var items: [LibraryPhoto] = []
        items.reserveCapacity(result.count)
        result.enumerateObjects { asset, _, _ in
            items.append(LibraryPhoto(id: asset.localIdentifier, pixelSize: PixelSize(width: asset.pixelWidth, height: asset.pixelHeight), creationDate: asset.creationDate))
        }
        return items
    }

    func asset(_ id: String) -> PHAsset? {
        PHAsset.fetchAssets(withLocalIdentifiers: [id], options: nil).firstObject
    }

    public func contains(_ id: String) async -> Bool {
        if let file = MediaFiles.url(from: id) { return FileManager.default.fileExists(atPath: file.path) }
        return asset(id) != nil
    }

    public func dayTaken(for id: String) async -> CalendarDay? {
        if let file = MediaFiles.url(from: id) { return CalendarDay(exif: MediaFiles.writtenDate(at: file)) }
        guard let date = asset(id)?.creationDate else { return nil }
        let parts = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day], from: date)
        guard let year = parts.year, let month = parts.month, let day = parts.day else { return nil }
        return CalendarDay(year: year, month: month, day: day)
    }

    public func thumbnail(for id: String, side: CGFloat) async -> UIImage? {
        if let file = MediaFiles.url(from: id) {
            // Large enough for its short side to fill the square, as PhotoKit does.
            let aspect = MediaFiles.photoSize(at: file)?.aspectRatio ?? 16.0 / 9
            let scale = await MainActor.run { UIScreen.main.scale }
            return await MediaFiles.thumbnail(at: file, maxPixelSize: side * scale * CGFloat(min(max(aspect, 1 / aspect), 3)))
        }
        guard let asset = asset(id) else { return nil }
        let options = PHImageRequestOptions()
        options.deliveryMode = .opportunistic
        options.isNetworkAccessAllowed = true
        options.resizeMode = .fast
        let scale = await MainActor.run { UIScreen.main.scale }
        let target = CGSize(width: side * scale, height: side * scale)
        return await withCheckedContinuation { continuation in
            var resumed = false
            imageManager.requestImage(for: asset, targetSize: target, contentMode: .aspectFill, options: options) { image, info in
                // Opportunistic delivery may call back twice; resume on the final image.
                let degraded = (info?[PHImageResultIsDegradedKey] as? Bool) ?? false
                guard !resumed, !degraded || image == nil else { return }
                resumed = true
                continuation.resume(returning: image)
            }
        }
    }

    public func image(for id: String, maxPixelSize: CGFloat?) async throws -> CIImage {
        if let file = MediaFiles.url(from: id) { return try MediaFiles.image(at: file, maxPixelSize: maxPixelSize) }
        guard let asset = asset(id) else { throw PhotoLibraryError.notFound }
        let options = PHImageRequestOptions()
        options.isNetworkAccessAllowed = true
        options.version = .current
        options.deliveryMode = .highQualityFormat
        let data: Data = try await withCheckedThrowingContinuation { continuation in
            PHImageManager.default().requestImageDataAndOrientation(for: asset, options: options) { data, _, _, _ in
                if let data { continuation.resume(returning: data) } else { continuation.resume(throwing: PhotoLibraryError.loadFailed) }
            }
        }
        guard let image = CIImage(data: data, options: [.applyOrientationProperty: true]) else {
            throw PhotoLibraryError.loadFailed
        }
        return MediaFiles.fitted(image, maxPixelSize: maxPixelSize)
    }

    public func videoAsset(for id: String) async throws -> AVAsset {
        if let file = MediaFiles.url(from: id) { return AVURLAsset(url: file) }
        guard let asset = asset(id) else { throw PhotoLibraryError.notFound }
        let options = PHVideoRequestOptions()
        options.isNetworkAccessAllowed = true
        options.deliveryMode = .highQualityFormat
        options.version = .current
        return try await withCheckedThrowingContinuation { continuation in
            PHImageManager.default().requestAVAsset(forVideo: asset, options: options) { avAsset, _, _ in
                if let avAsset { continuation.resume(returning: avAsset) } else { continuation.resume(throwing: PhotoLibraryError.loadFailed) }
            }
        }
    }

    public func saveVideo(at url: URL) async throws -> String? {
        try await add { $0.addResource(with: .video, fileURL: url, options: nil) }
    }

    public func save(_ data: Data, fileExtension: String) async throws -> String? {
        try await add { request in
            let options = PHAssetResourceCreationOptions()
            options.uniformTypeIdentifier = fileExtension == "png" ? "public.png" : (fileExtension == "heic" ? "public.heic" : "public.jpeg")
            request.addResource(with: .photo, data: data, options: options)
        }
    }

    private func add(_ fill: @escaping (PHAssetCreationRequest) -> Void) async throws -> String? {
        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard status == .authorized || status == .limited else { throw PhotoLibraryError.notAuthorized }
        let created = CreatedItem()
        try await PHPhotoLibrary.shared().performChanges {
            let request = PHAssetCreationRequest.forAsset()
            fill(request)
            created.id = request.placeholderForCreatedAsset?.localIdentifier
        }
        return created.id
    }
}

/// Carries the new item's identifier out of the change block, which ends before it is read.
private final class CreatedItem: @unchecked Sendable {
    var id: String?
}

/// In-memory photos built from gradients, for previews, UI tests and the
/// onboarding sample.
public final class SamplePhotoLibrary: PhotoLibraryService, @unchecked Sendable {
    public static let palette: [(UIColor, UIColor)] = [
        (UIColor(red: 0.91, green: 0.73, blue: 0.48, alpha: 1), UIColor(red: 0.54, green: 0.31, blue: 0.17, alpha: 1)),
        (UIColor(red: 0.56, green: 0.76, blue: 0.84, alpha: 1), UIColor(red: 0.18, green: 0.29, blue: 0.35, alpha: 1)),
        (UIColor(red: 0.95, green: 0.86, blue: 0.88, alpha: 1), UIColor(red: 0.66, green: 0.54, blue: 0.60, alpha: 1)),
        (UIColor(red: 0.35, green: 0.35, blue: 0.38, alpha: 1), UIColor(red: 0.05, green: 0.05, blue: 0.06, alpha: 1)),
        (UIColor(red: 0.95, green: 0.84, blue: 0.60, alpha: 1), UIColor(red: 0.42, green: 0.29, blue: 0.10, alpha: 1)),
        (UIColor(red: 0.31, green: 0.48, blue: 0.84, alpha: 1), UIColor(red: 0.16, green: 0.05, blue: 0.23, alpha: 1))
    ]

    public private(set) var saved: [Data] = []
    /// Stands for a user who does not let AURUM add photos.
    public var refusesSaves = false

    /// The day every sample photo was taken.
    public var day: CalendarDay? = CalendarDay(year: 2024, month: 7, day: 19)
    public func dayTaken(for id: String) async -> CalendarDay? { day }

    public init() {}

    public func access() -> LibraryAccess { .full }
    public func requestAccess() async -> LibraryAccess { .full }

    public func recentPhotos(limit: Int) async -> [LibraryPhoto] {
        (0..<min(limit, 24)).map { LibraryPhoto(id: "sample-\($0)", pixelSize: PixelSize(width: 1600, height: 2000), creationDate: nil) }
    }

    static func index(of id: String) -> Int {
        Int(id.split(separator: "-").last ?? "0") ?? 0
    }

    func render(id: String, size: CGSize) -> UIImage {
        let colours = Self.palette[Self.index(of: id) % Self.palette.count]
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: size, format: format).image { ctx in
            let gradient = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: [colours.0.cgColor, colours.1.cgColor] as CFArray, locations: [0, 1])!
            ctx.cgContext.drawLinearGradient(gradient, start: .zero, end: CGPoint(x: size.width * 0.4, y: size.height), options: [])
            // A soft "subject" so looks have skin-like tones to act on.
            UIColor(red: 0.93, green: 0.82, blue: 0.72, alpha: 0.9).setFill()
            ctx.cgContext.fillEllipse(in: CGRect(x: size.width * 0.36, y: size.height * 0.24, width: size.width * 0.28, height: size.height * 0.24))
        }
    }

    public func contains(_ id: String) async -> Bool {
        MediaFiles.url(from: id).map { FileManager.default.fileExists(atPath: $0.path) } ?? true
    }

    public func videoAsset(for id: String) async throws -> AVAsset {
        guard let file = MediaFiles.url(from: id) else { throw PhotoLibraryError.notFound }
        return AVURLAsset(url: file)
    }

    public func thumbnail(for id: String, side: CGFloat) async -> UIImage? {
        if let file = MediaFiles.url(from: id) { return await MediaFiles.thumbnail(at: file, maxPixelSize: side * 2) }
        return render(id: id, size: CGSize(width: side * 2, height: side * 2))
    }

    public func image(for id: String, maxPixelSize: CGFloat?) async throws -> CIImage {
        if let file = MediaFiles.url(from: id) { return try MediaFiles.image(at: file, maxPixelSize: maxPixelSize) }
        let longest = min(maxPixelSize ?? 2000, 2000)
        let size = CGSize(width: longest * 0.8, height: longest)
        guard let cg = render(id: id, size: size).cgImage else { throw PhotoLibraryError.loadFailed }
        return CIImage(cgImage: cg)
    }

    public func save(_ data: Data, fileExtension: String) async throws -> String? {
        if refusesSaves { throw PhotoLibraryError.notAuthorized }
        saved.append(data)
        return "saved-\(saved.count - 1)"
    }

    public func file(for id: String) async throws -> URL {
        guard id.hasPrefix("saved-"), saved.indices.contains(Self.index(of: id)) else { throw PhotoLibraryError.notFound }
        let url = try SharedFile.new(fileExtension: "jpg")
        try saved[Self.index(of: id)].write(to: url)
        return url
    }
}
