import CoreImage
import Foundation
import AurumCore
import AurumRender
import AurumServices

/// Hands a collage, carousel or 3D move to its drafts as it is made, so that
/// closing asks nothing and loses nothing. `work` is what is on screen, or nil
/// while there is no photo in it yet. A reopened draft keeps its file and its
/// date until something changes, so finished work stays finished.
@MainActor
final class AtelierKeeper {
    let id: UUID
    var work: () -> AtelierDraft.Work? = { nil }

    private let deps: AppDependencies
    /// What is stored, or about to be.
    private var kept: AtelierDraft?
    private var pictured: AtelierDraft?
    private var resting: Task<Void, Never>?
    private var writing: Task<Void, Never>?
    private var picturing: Task<Void, Never>?

    /// How long a dial or a photo has to rest before its work is written.
    static let restDelay: UInt64 = 600_000_000

    init(deps: AppDependencies, opened: AtelierDraft?) {
        self.deps = deps
        id = opened?.id ?? UUID()
        kept = opened
        pictured = opened
    }

    /// Writes the work now, and pictures it when asked. Goes on after the screen has closed.
    func keep(withPicture: Bool = false) {
        resting?.cancel()
        let store = deps.atelierDrafts, id = self.id
        guard let now = work() else {
            guard kept != nil else { return }
            kept = nil
            pictured = nil
            write { try? await store.delete(id: id) }
            return
        }
        if now != kept?.work {
            let draft = AtelierDraft(id: id, work: now)
            kept = draft
            write { try? await store.save(draft) }
        }
        guard withPicture, let draft = kept, draft != pictured else { return }
        pictured = draft
        let deps = self.deps, written = writing
        picturing = Task {
            await written?.value
            if let jpeg = await deps.picture(of: draft) { try? await store.setPicture(jpeg, for: draft) }
        }
    }

    /// For a change still in progress, such as a turning dial: keeps it once it pauses.
    func keepAtRest() {
        resting?.cancel()
        resting = Task { [weak self] in
            try? await Task.sleep(nanoseconds: Self.restDelay)
            guard !Task.isCancelled else { return }
            self?.keep()
        }
    }

    func isWritten() async { await writing?.value }
    func isPictured() async { await picturing?.value }

    /// One after the other, so an older state never lands last.
    private func write(_ change: @escaping @Sendable () async -> Void) {
        let earlier = writing
        writing = Task {
            await earlier?.value
            await change()
        }
    }
}

extension AppDependencies {
    /// A draft's picture, made from the draft alone.
    @MainActor
    func picture(of draft: AtelierDraft) async -> Data? {
        let side = StudioViewModel.draftPixelSize
        let output: CIImage?
        switch draft.work {
        case .collage(let collage):
            var images: [CIImage?] = []
            for cell in collage.cells {
                guard let cell else { images.append(nil); continue }
                images.append(try? await photos.image(for: cell.source.localIdentifier, maxPixelSize: side))
            }
            output = CollageRenderer.render(collage, images: images, canvasSize: CollageRenderer.canvasSize(for: collage.layout, longestSide: side))
        case .carousel(let cut):
            // The part of the photo that is cut, in one piece.
            let photo = try? await photos.image(for: cut.source.localIdentifier, maxPixelSize: CarouselViewModel.previewPixelSize)
            output = photo.flatMap {
                CarouselRenderer.panels($0, count: 1, panelAspect: (cut.aspect.ratio ?? 1) * Double(cut.count), position: cut.position).first
            }
        case .depthMotion(let scene):
            output = try? await photos.image(for: scene.source.localIdentifier, maxPixelSize: side)
        }
        guard let output, let picture = await engine.cgImage(output) else { return nil }
        return StudioViewModel.jpegThumbnail(of: picture)
    }
}

extension PickedMedia {
    /// The photo of a reopened draft.
    init(_ source: SourceAsset) {
        self.init(id: source.localIdentifier, kind: .photo, pixelSize: source.pixelSize)
    }
}
