import CoreImage
import SwiftUI
import UIKit
import AurumCore
import AurumRender
import AurumServices

/// The rest of the roll: the look of a saved edit on more photos, saved one
/// after another. Only one photo is worked on at a time. A photo that fails
/// is marked and passed over, and stopping lets the frame in hand finish, so
/// no print is ever half saved or saved twice.
@MainActor
public final class RollModel: ObservableObject {
    public enum Status: Equatable, Sendable {
        case chosen, skipped, waiting, printing, printed, failed
    }

    public struct Frame: Identifiable {
        public let photo: LibraryPhoto
        /// The photo in the look, small; nil until it is ready.
        public internal(set) var picture: CGImage?
        public internal(set) var status: Status
        public var id: String { photo.id }
    }

    /// A finished print for the stage.
    public struct Print: Identifiable {
        public let id = UUID()
        public let picture: CGImage
        /// Where the photo is in `picture`, when it has paper or film around it.
        public var window: NormalizedRect?
    }

    @Published public private(set) var frames: [Frame] = []
    @Published public private(set) var latest: Print?
    @Published public private(set) var isPrinting = false
    @Published public private(set) var isStopping = false
    /// Frames in the run under way, and how many of them are behind us.
    @Published public private(set) var total = 0
    @Published public private(set) var done = 0
    /// The saved pictures as files, for the share sheet.
    @Published public private(set) var files: [URL] = []

    /// The edit as it was saved.
    let document: EditDocument
    let format: RenderEngine.ExportFormat
    /// What the first photo was printed on; the others get the same, each with its own date.
    let finish: PrintFinish
    let hasDate: Bool
    let deps: AppDependencies
    let entitlement: () -> Entitlement
    private let rollID = UUID()
    private var hasSuggestions = false
    private var requested: Set<String> = []
    /// AURUM has not been allowed or refused to look into the library, so it
    /// can offer to find the photos of the same day.
    @Published public private(set) var canAskForSuggestions = false

    static let suggestionLimit = 40
    static let framePointSize: CGFloat = 120

    init(document: EditDocument, format: RenderEngine.ExportFormat, finish: PrintFinish = .plain, hasDate: Bool = false, deps: AppDependencies, entitlement: @escaping () -> Entitlement) {
        self.document = document
        self.format = format
        self.finish = finish
        self.hasDate = hasDate
        self.deps = deps
        self.entitlement = entitlement
    }

    var look: LookRecipe? { document.lookApplications.last.flatMap { deps.catalog.look(id: $0.lookID) } }

    func count(_ status: Status) -> Int { frames.filter { $0.status == status }.count }

    /// How many more photos may be chosen; nil for no limit.
    var room: Int? {
        Roll.limit(for: entitlement()).map { max(0, $0 - frames.filter { $0.status != .skipped }.count) }
    }

    /// The most photos that can be picked by hand; nil for no limit. Picked
    /// ones take the place of chosen ones that are not printed yet.
    var pickLimit: Int? {
        Roll.limit(for: entitlement()).map { max(0, $0 - frames.filter { $0.status != .skipped && $0.status != .chosen }.count) }
    }

    /// Adds photos picked by hand, chosen and at the start of the strip.
    func add(_ photos: [LibraryPhoto]) {
        guard !isPrinting else { return }
        var picked: [Frame] = []
        for photo in photos where photo.id != document.source.localIdentifier && !picked.contains(where: { $0.id == photo.id }) {
            var frame = frames.first { $0.id == photo.id } ?? Frame(photo: photo, picture: nil, status: .skipped)
            if frame.status == .skipped { frame.status = .chosen }
            picked.append(frame)
        }
        let ids = Set(picked.map(\.id))
        frames = picked + frames.filter { !ids.contains($0.id) }
        // Over the limit, the last ones chosen make room.
        guard let limit = pickLimit else { return }
        for i in frames.indices.filter({ frames[$0].status == .chosen }).dropFirst(limit) { frames[i].status = .skipped }
    }

    /// Asks for the library, then offers the photos of the same day.
    func suggest() async {
        _ = await deps.photos.requestAccess()
        await load()
    }

    /// Lays out the photos taken on the same day, nearest first and already
    /// chosen up to the limit. When that day has no others, the most recent
    /// photos are offered with none chosen. Photos picked by hand stay in front.
    func load() async {
        guard !hasSuggestions else { return }
        let access = deps.photos.access()
        canAskForSuggestions = access == .notDetermined
        guard access == .full || access == .limited else { return }
        hasSuggestions = true
        let photos = await deps.photos.recentPhotos(limit: 600)
        let prints = await deps.prints.list().map(\.record.createdAt)
        let source = document.source.localIdentifier
        // A photo kept in the app stands for one in the library, known by its size and when it was taken.
        let copy = MediaFiles.url(from: source).map { file in
            LibraryPhoto(id: source, pixelSize: document.source.pixelSize, creationDate: MediaFiles.dateTaken(at: file))
        }
        let candidates = photos.filter { photo in
            guard photo.id != source else { return false }
            if let copy, copy.pixelSize == photo.pixelSize, let taken = copy.creationDate, let date = photo.creationDate,
               abs(taken.timeIntervalSince(date)) < 2 { return false }
            // AURUM's own prints are in the library too; a print's record is written moments after the photo.
            guard let date = photo.creationDate else { return true }
            return !prints.contains { abs($0.timeIntervalSince(date)) < 5 }
        }
        let offer = Roll.suggestions(for: copy ?? photos.first { $0.id == source }, from: candidates, date: \.creationDate, limit: Self.suggestionLimit)
        let known = Set(frames.map(\.id))
        let chosen = offer.sameDay && frames.isEmpty ? min(Roll.limit(for: entitlement()) ?? 8, 8) : 0
        frames += offer.photos.filter { !known.contains($0.id) }.enumerated()
            .map { Frame(photo: $1, picture: nil, status: $0 < chosen ? .chosen : .skipped) }
    }

    /// Called as a frame scrolls into view.
    func requestPicture(for id: String) async {
        guard requested.insert(id).inserted, let image = await deps.photos.thumbnail(for: id, side: Self.framePointSize)?.cgImage else { return }
        let frame = Roll.frame(of: document, source: SourceAsset(localIdentifier: id, pixelSize: PixelSize(width: image.width, height: image.height)))
        let picture = await deps.engine.renderPreview(frame, proxy: CIImage(cgImage: image))
        if let i = frames.firstIndex(where: { $0.id == id }) { frames[i].picture = picture }
    }

    func toggle(_ id: String) {
        guard !isPrinting, let i = frames.firstIndex(where: { $0.id == id }) else { return }
        switch frames[i].status {
        case .chosen: frames[i].status = .skipped
        case .skipped where room != 0: frames[i].status = .chosen
        default: break
        }
    }

    func print() async { await run(.chosen) }

    func retryFailed() async { await run(.failed) }

    /// Stops after the frame in hand.
    func stop() {
        if isPrinting { isStopping = true }
    }

    private func run(_ from: Status) async {
        guard !isPrinting else { return }
        let batch = frames.indices.filter { frames[$0].status == from }
        guard !batch.isEmpty else { return }
        isPrinting = true
        UIApplication.shared.isIdleTimerDisabled = true
        total = batch.count
        done = 0
        for i in batch { frames[i].status = .waiting }
        for i in batch {
            if isStopping { break }
            frames[i].status = .printing
            frames[i].status = await print(frames[i].photo, number: i + 2) ? .printed : .failed
            done += 1
        }
        for i in batch where frames[i].status == .waiting { frames[i].status = from }
        isPrinting = false
        isStopping = false
        UIApplication.shared.isIdleTimerDisabled = false
    }

    private func print(_ photo: LibraryPhoto, number: Int) async -> Bool {
        let edit = Roll.frame(of: document, source: SourceAsset(localIdentifier: photo.id, pixelSize: photo.pixelSize))
        let decision = ExportGate.decision(for: edit, entitlement: entitlement(), catalog: deps.catalog)
        guard var options = ExportViewModel.options(for: decision, format: format, watermarkText: deps.brand.watermarkText) else { return false }
        do {
            let source = try await deps.photos.image(for: photo.id, maxPixelSize: options.maxPixelSize.map { CGFloat($0) * 1.5 })
            let day = hasDate ? await deps.photos.dayTaken(for: photo.id) : nil
            options.finishing = ExportViewModel.finishing(edit, finish: finish, day: day, number: number, catalog: deps.catalog)
            let (data, window) = try await deps.engine.exportPrint(edit, source: source, options: options)
            let asset = try await deps.photos.save(data, fileExtension: format.fileExtension)
            if let print = await deps.prints.record(lookID: edit.lookApplications.last?.lookID, assetID: asset, rollID: rollID, window: window, picture: data) {
                latest = Print(picture: print.thumbnail, window: window)
            }
            if let file = ExportViewModel.shareFile(data, id: edit.id, format: format, appName: deps.brand.appName) { files.append(file) }
            return true
        } catch {
            return false
        }
    }
}
