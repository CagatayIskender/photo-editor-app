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

    /// The touches in `image`; behind the document's while they are being made.
    @Published public private(set) var touchesShown: [PhotoTouch] = []
    /// True while a touch is being made.
    @Published public private(set) var isTouching = false
    /// Told which touches could not be made, and which of them still stand.
    public var onTouchFailed: ((_ asked: [PhotoTouch], _ standing: [PhotoTouch]) -> Void)?

    private let engine: RenderEngine
    private var proxy: CIImage?
    private var touching: PhotoTouching?
    /// The proxy with touches made to it, kept until they change.
    private var touched: (touches: [PhotoTouch], photo: CIImage)?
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

    /// Sets the screen-size proxy of the photo being edited, and what makes its touches.
    public func setProxy(_ proxy: CIImage, touching: PhotoTouching? = nil) {
        self.proxy = proxy
        self.touching = touching
        touched = nil
    }

    /// The photo the looks go on: the proxy with the last touches made to it.
    public var photo: CIImage? { touched?.photo ?? proxy }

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
            let photo = await self.photo(for: next, on: proxy)
            if next.isFraming {
                var whole = next.compareOriginal ? RenderEngine.cropOnly(next.document) : next.document
                whole.crop = .identity
                whole.overlays = []
                whole.modifiedAt = whole.createdAt
                if whole != self.staged, let result = await engine.renderPreview(whole, proxy: photo), self.pending?.isFraming ?? true {
                    self.staged = whole
                    self.stage = result
                }
            }
            if !(next.isFraming && next.isLive),
               let result = await engine.renderPreview(next.document, proxy: photo, compareOriginal: next.compareOriginal) {
                self.image = result
                let touches = next.document.photoTouches
                if !next.compareOriginal, self.touchesShown != touches { self.touchesShown = touches }
            }
            self.isRendering = false
            self.drain()
        }
    }

    /// The proxy with the touches `next` asks for. While a finger is still
    /// turning one, it is drawn along with the picture instead of kept.
    private func photo(for next: Request, on proxy: CIImage) async -> CIImage {
        let touches = next.document.photoTouches
        guard !next.compareOriginal, let touching else { return proxy }
        guard !touches.isEmpty else {
            touched = nil
            return proxy
        }
        if let touched, touched.touches == touches { return touched.photo }
        if !next.isLive { isTouching = true }
        defer { if isTouching { isTouching = false } }
        do {
            let photo = try await touching.apply(touches, to: proxy, forPreview: true)
            if next.isLive { return photo }
            guard let drawn = await engine.image(of: photo) else { throw OnDeviceImaging.ImagingError.renderFailed }
            let kept = CIImage(cgImage: drawn)
            touched = (touches, kept)
            return kept
        } catch {
            onTouchFailed?(touches, touched?.touches ?? [])
            return touched?.photo ?? proxy
        }
    }
}
