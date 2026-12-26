import Foundation
import Photos
import AurumCore

extension LivePhotoLibrary {
    /// The photo's original file data (with any embedded depth), current
    /// version, downloading from iCloud if needed. Used by 3D Motion to read
    /// Portrait-mode disparity.
    public func originalData(for id: String) async throws -> Data {
        if let file = MediaFiles.url(from: id) { return try Data(contentsOf: file) }
        guard let asset = PHAsset.fetchAssets(withLocalIdentifiers: [id], options: nil).firstObject else {
            throw PhotoLibraryError.notFound
        }
        let options = PHImageRequestOptions()
        options.isNetworkAccessAllowed = true
        options.version = .current
        options.deliveryMode = .highQualityFormat
        return try await withCheckedThrowingContinuation { continuation in
            PHImageManager.default().requestImageDataAndOrientation(for: asset, options: options) { data, _, _, _ in
                if let data { continuation.resume(returning: data) } else { continuation.resume(throwing: PhotoLibraryError.loadFailed) }
            }
        }
    }
}

extension LivePhotoLibrary {
    /// Hands over the very file in the library, with later changes made to it in Photos.
    public func file(for id: String) async throws -> URL {
        if let file = MediaFiles.url(from: id) { return file }
        guard let asset = asset(id) else { throw PhotoLibraryError.notFound }
        let isVideo = asset.mediaType == .video
        let resources = PHAssetResource.assetResources(for: asset)
        let wanted: [PHAssetResourceType] = isVideo ? [.fullSizeVideo, .video] : [.fullSizePhoto, .photo]
        guard let resource = wanted.lazy.compactMap({ type in resources.first { $0.type == type } }).first else { throw PhotoLibraryError.notFound }
        let options = PHAssetResourceRequestOptions()
        options.isNetworkAccessAllowed = true
        let named = (resource.originalFilename as NSString).pathExtension.lowercased()
        let url = try SharedFile.new(fileExtension: named.isEmpty ? (isVideo ? "mp4" : "jpg") : named)
        try await PHAssetResourceManager.default().writeData(for: resource, toFile: url, options: options)
        return url
    }
}

/// Where a file waits for the share sheet. Only the last one is kept.
enum SharedFile {
    static func new(fileExtension: String) throws -> URL {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("PrintShare", isDirectory: true)
        try? FileManager.default.removeItem(at: folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder.appendingPathComponent("AURUM-\(UUID().uuidString.prefix(8))").appendingPathExtension(fileExtension)
    }
}
