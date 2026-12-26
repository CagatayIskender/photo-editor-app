import Foundation
import Photos
import PhotosUI
import UniformTypeIdentifiers
import AurumCore

/// Something picked: a photo or a video, in the library or copied into the app.
public enum LibraryItem: Sendable {
    case photo(LibraryPhoto)
    case video(LibraryVideo)
}

extension LivePhotoLibrary {
    /// Takes in what the user picked in Apple's picker, which shows the whole
    /// library and needs no permission. A photo AURUM may read in the library is
    /// named by its Photos identifier, as it always was. Any other is copied into
    /// the app, so that an edit of it can be reopened later.
    public func take(_ result: PHPickerResult, files: MediaFiles) async throws -> LibraryItem {
        if let id = result.assetIdentifier, let item = readable(id) { return item }
        let provider = result.itemProvider
        // Images first: a Live Photo carries a movie too.
        if provider.hasItemConformingToTypeIdentifier(UTType.image.identifier) {
            let file = try await Self.copy(provider, as: .image, files: files)
            guard let size = MediaFiles.photoSize(at: file) else {
                try? FileManager.default.removeItem(at: file)
                throw PhotoLibraryError.loadFailed
            }
            return .photo(LibraryPhoto(id: MediaFiles.identifier(for: file), pixelSize: size, creationDate: MediaFiles.dateTaken(at: file)))
        }
        let file = try await Self.copy(provider, as: .movie, files: files)
        guard let video = await MediaFiles.video(at: file) else {
            try? FileManager.default.removeItem(at: file)
            throw PhotoLibraryError.loadFailed
        }
        return .video(LibraryVideo(id: MediaFiles.identifier(for: file), pixelSize: video.size, duration: video.duration, creationDate: nil))
    }

    /// The item when AURUM may read it. Never asks for permission: looking
    /// into the library before the user has decided would.
    private func readable(_ id: String) -> LibraryItem? {
        switch access() {
        case .full, .limited: break
        case .notDetermined, .denied: return nil
        }
        // Nil with limited access, when it is not among the photos allowed.
        guard let asset = asset(id) else { return nil }
        let size = PixelSize(width: asset.pixelWidth, height: asset.pixelHeight)
        switch asset.mediaType {
        case .image: return .photo(LibraryPhoto(id: id, pixelSize: size, creationDate: asset.creationDate))
        case .video: return .video(LibraryVideo(id: id, pixelSize: size, duration: asset.duration, creationDate: asset.creationDate))
        default: return nil
        }
    }

    private static func copy(_ provider: NSItemProvider, as kind: UTType, files: MediaFiles) async throws -> URL {
        let types = provider.registeredTypeIdentifiers.compactMap { UTType($0) }.filter { $0.conforms(to: kind) }
        // A photo shot as RAW and JPEG offers both; the developed one is what the library shows.
        let type = types.first { !$0.conforms(to: .rawImage) } ?? types.first ?? kind
        let progress = CopyProgress()
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                progress.start(provider.loadFileRepresentation(forTypeIdentifier: type.identifier) { url, error in
                    // The file is gone once this returns, so it is copied here.
                    continuation.resume(with: Result {
                        guard let url else { throw error ?? PhotoLibraryError.loadFailed }
                        let fileExtension = url.pathExtension.isEmpty ? type.preferredFilenameExtension ?? "dat" : url.pathExtension.lowercased()
                        let copy = try files.newPicked(fileExtension: fileExtension)
                        try FileManager.default.copyItem(at: url, to: copy)
                        return copy
                    })
                })
            }
        } onCancel: {
            progress.cancel()
        }
    }
}

/// Lets a cancelled task stop a download from iCloud, whichever of the two comes first.
private final class CopyProgress: @unchecked Sendable {
    private let lock = NSLock()
    private var progress: Progress?
    private var isCancelled = false

    func start(_ progress: Progress) {
        lock.lock()
        self.progress = progress
        let isCancelled = isCancelled
        lock.unlock()
        if isCancelled { progress.cancel() }
    }

    func cancel() {
        lock.lock()
        isCancelled = true
        let progress = progress
        lock.unlock()
        progress?.cancel()
    }
}
