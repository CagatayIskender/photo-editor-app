import AVFoundation
import AurumCore
import AurumServices

extension AppModel {
    /// The saved picture or video behind a print, ready to be shared. Says why when it can't be read.
    func file(of record: PrintRecord) async -> URL? {
        await read(record, failure: String(localized: "This couldn't be shared. Please try again.")) { [photos = deps.photos] in
            try await photos.file(for: $0)
        }
    }

    /// The saved video behind a print, ready to be played.
    func video(of record: PrintRecord) async -> AVAsset? {
        await read(record, failure: String(localized: "This video couldn't be played.")) { [photos = deps.photos] in
            try await photos.videoAsset(for: $0)
        }
    }

    /// Asks for the library the first time: saving a print never needed to read it.
    private func read<Item>(_ record: PrintRecord, failure: String, _ load: (String) async throws -> Item) async -> Item? {
        guard let id = record.assetID else { return nil }
        var access = deps.photos.access()
        if access == .notDetermined { access = await deps.photos.requestAccess() }
        guard access != .denied else {
            notice = String(localized: "To open your saved pictures here, allow AURUM to see your photos in Settings.")
            return nil
        }
        do {
            return try await load(id)
        } catch PhotoLibraryError.notFound {
            notice = access == .limited
                ? String(localized: "AURUM may not see this one. In Settings, let it see all photos, or open it in Photos.")
                : String(localized: "This one is no longer in your gallery.")
        } catch {
            notice = failure
        }
        return nil
    }
}
