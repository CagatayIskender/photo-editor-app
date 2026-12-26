import CoreImage
import SwiftUI
import AurumCore

/// Keeps the Studio preview in step with the document without queueing work.
///
/// At most one render runs at a time. Requests that arrive meanwhile replace
/// each other, so when the running render finishes only the newest document
/// is rendered next. A fast slider drag therefore never builds a backlog.
@MainActor
public final class PreviewScheduler: ObservableObject {
    @Published public private(set) var image: CGImage?
    /// The photo before its crop, while the crop tool frames it.
    @Published public private(set) var stage: CGImage?

    private let engine: RenderEngine
    private var proxy: CIImage?
    private var isRendering = false
    private var pending: Request?
    /// What `stage` shows, so a moving crop frame renders nothing.
    private var staged: EditDocument?

    private struct Request {
        var document: EditDocument
        var compareOriginal: Bool
        var isFraming: Bool
        var isLive: Bool
    }

    public init(engine: RenderEngine) {
        self.engine = engine
    }

    /// Sets the screen-size proxy of the photo being edited.
    public func setProxy(_ proxy: CIImage) {
        self.proxy = proxy
    }

    /// `isFraming` asks for `stage` as well. While `isLive`, a finger is still
    /// moving the crop, and the cropped `image` waits until it has lifted.
    public func request(_ document: EditDocument, compareOriginal: Bool = false, isFraming: Bool = false, isLive: Bool = false) {
        if !isFraming {
            staged = nil
            if stage != nil { stage = nil }
        }
        pending = Request(document: document, compareOriginal: compareOriginal, isFraming: isFraming, isLive: isLive)
        guard !isRendering else { return }
        drain()
    }

    private func drain() {
        guard let next = pending, let proxy else { return }
        pending = nil
        isRendering = true
        Task { [engine] in
            // This task inherits the main actor, so state updates below are safe.
            if next.isFraming {
                var whole = next.compareOriginal ? RenderEngine.cropOnly(next.document) : next.document
                whole.crop = .identity
                whole.overlays = []
                whole.modifiedAt = whole.createdAt
                if whole != self.staged, let result = await engine.renderPreview(whole, proxy: proxy), self.pending?.isFraming ?? true {
                    self.staged = whole
                    self.stage = result
                }
            }
            if !(next.isFraming && next.isLive),
               let result = await engine.renderPreview(next.document, proxy: proxy, compareOriginal: next.compareOriginal) {
                self.image = result
            }
            self.isRendering = false
            self.drain()
        }
    }
}
