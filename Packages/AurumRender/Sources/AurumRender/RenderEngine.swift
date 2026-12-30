import CoreImage
import Metal
import UIKit
import UniformTypeIdentifiers
import AurumCore

/// Owns the single Metal-backed `CIContext` and renders documents for the
/// preview, thumbnails and export.
///
/// The preview renders from a screen-size proxy and drops stale requests, so
/// dragging a slider only ever renders the latest value.
public actor RenderEngine {
    let context: CIContext
    public private(set) var graph: FilterGraph
    /// Detected faces per asset, so retouching detects each photo once.
    public nonisolated let faceCache = FaceCache()

    private let thumbnailCache = NSCache<NSString, CGImage>()

    public init(catalog: LookCatalog) {
        if let device = MTLCreateSystemDefaultDevice() {
            context = CIContext(mtlDevice: device, options: [
                .workingColorSpace: CGColorSpace(name: CGColorSpace.extendedLinearDisplayP3) as Any,
                .cacheIntermediates: false
            ])
        } else {
            context = CIContext(options: [.useSoftwareRenderer: false])
        }
        graph = FilterGraph(catalog: catalog)
        thumbnailCache.countLimit = 400
        Task.detached(priority: .utility) { FilmRenderer.warmUp() }
    }

    public func updateCatalog(_ catalog: LookCatalog) {
        graph = FilterGraph(catalog: catalog)
        thumbnailCache.removeAllObjects()
    }

    // MARK: Proxies

    /// Downscales a source image so its longest side is `maxPixelSize`.
    public nonisolated static func proxy(of image: CIImage, maxPixelSize: CGFloat) -> CIImage {
        let longest = max(image.extent.width, image.extent.height)
        guard longest > maxPixelSize, longest > 0 else { return image }
        let scale = maxPixelSize / longest
        let f = CIFilter(name: "CILanczosScaleTransform")!
        f.setValue(image, forKey: kCIInputImageKey)
        f.setValue(scale, forKey: kCIInputScaleKey)
        f.setValue(1.0, forKey: kCIInputAspectRatioKey)
        return f.outputImage ?? image
    }

    // MARK: Preview

    /// Renders the document over a proxy. Callers coalesce requests (see
    /// `PreviewScheduler`) so only the latest document is ever rendered.
    /// Faces are detected on the proxy; their coordinates are normalised, so
    /// they match the full-size source at export.
    public func renderPreview(_ document: EditDocument, proxy: CIImage, compareOriginal: Bool = false) async -> CGImage? {
        let doc = compareOriginal ? Self.cropOnly(document) : document
        let active = await faceAwareGraph(for: doc, image: proxy)
        let output = active.apply(doc, to: proxy)
        return context.createCGImage(output, from: output.extent)
    }

    /// Draws an image in this engine's context.
    func image(of output: CIImage) -> CGImage? {
        context.createCGImage(output, from: output.extent)
    }

    /// The current graph, with the photo's faces filled in when the document
    /// has a retouch to apply. Detection runs once per asset (`faceCache`).
    func faceAwareGraph(for document: EditDocument, image: CIImage) async -> FilterGraph {
        guard Self.needsFaces(document) else { return graph }
        let faces = await faceCache.faces(for: document.source.localIdentifier, image: image)
        // Read the graph after the await, in case the catalogue changed meanwhile.
        var withFaces = graph
        withFaces.faces = faces
        return withFaces
    }

    /// True when the document has an enabled, non-neutral retouch operation.
    static func needsFaces(_ document: EditDocument) -> Bool {
        document.operations.contains { op in
            guard op.isEnabled, case .retouch(let settings) = op.kind else { return false }
            return !settings.isNeutral
        }
    }

    /// The original photo with the crop applied, for hold-to-compare.
    static func cropOnly(_ document: EditDocument) -> EditDocument {
        var doc = document
        doc.operations = []
        return doc
    }

    // MARK: Thumbnails

    /// Renders one look over a small proxy of the user's photo, cached by asset and look.
    public func thumbnail(lookID: String, assetID: String, proxy: CIImage) -> CGImage? {
        let key = "\(assetID)|\(lookID)" as NSString
        if let cached = thumbnailCache.object(forKey: key) { return cached }
        let application = LookApplication(lookID: lookID, intensity: graph.catalog.look(id: lookID).map(LookPicks.startingIntensity) ?? 1)
        let image = graph.applyLook(application, to: proxy, seed: 7)
        guard let cg = context.createCGImage(image, from: proxy.extent) else { return nil }
        thumbnailCache.setObject(cg, forKey: key)
        return cg
    }

    public func clearThumbnails() {
        thumbnailCache.removeAllObjects()
    }

    // MARK: Export

    public enum ExportFormat: String, CaseIterable, Sendable {
        case jpeg, heic, png

        public var utType: UTType {
            switch self {
            case .jpeg: return .jpeg
            case .heic: return .heic
            case .png: return .png
            }
        }

        public var fileExtension: String {
            switch self {
            case .jpeg: return "jpg"
            case .heic: return "heic"
            case .png: return "png"
            }
        }
    }

    public struct ExportOptions: Sendable {
        public var format: ExportFormat
        /// nil exports at full resolution.
        public var maxPixelSize: Int?
        public var watermark: String?
        /// 0...1, for JPEG and HEIC.
        public var quality: Double
        /// `maxPixelSize` is for the whole print, so paper and film take their share of it.
        public var finishing: Finishing

        public init(format: ExportFormat = .jpeg, maxPixelSize: Int? = nil, watermark: String? = nil, quality: Double = 0.92, finishing: Finishing = Finishing()) {
            self.format = format
            self.maxPixelSize = maxPixelSize
            self.watermark = watermark
            self.quality = quality
            self.finishing = finishing
        }
    }

    public enum ExportError: Error {
        case encodingFailed
    }

    /// Renders the full edit, overlays and watermark, and encodes it in
    /// `colorSpace`, or the source's own when it still has one.
    public func export(_ document: EditDocument, source: CIImage, options: ExportOptions, colorSpace: CGColorSpace? = nil) async throws -> Data {
        try await exportPrint(document, source: source, options: options, colorSpace: colorSpace).data
    }

    /// The same, and where the photo is inside its paper or film; nil when it fills the print.
    public func exportPrint(_ document: EditDocument, source: CIImage, options: ExportOptions, colorSpace: CGColorSpace? = nil) async throws -> (data: Data, window: NormalizedRect?) {
        let active = await faceAwareGraph(for: document, image: source)
        var image = active.apply(document, to: source)
        if let longest = options.maxPixelSize {
            let room = FinishLayout.pictureSize(options.finishing.finish, width: Int(image.extent.width), height: Int(image.extent.height), longest: longest)
            image = Self.proxy(of: image, maxPixelSize: CGFloat(options.finishing.finish == .plain ? longest : max(room.width, room.height)))
            image = image.transformed(by: CGAffineTransform(translationX: -image.extent.minX, y: -image.extent.minY))
        }
        let size = image.extent.size
        if let overlayImage = OverlayRasterizer.render(document.overlays, canvasSize: size, watermark: options.watermark) {
            image = overlayImage.composited(over: image)
        }
        var window: NormalizedRect?
        if !options.finishing.isPlain {
            // Paper meets the photo on whole pixels, so no half-covered row shows between them.
            let width = Int(size.width), height = Int(size.height)
            let photo = image.transformed(by: CGAffineTransform(translationX: -image.extent.minX, y: -image.extent.minY))
                .cropped(to: CGRect(x: 0, y: 0, width: width, height: height))
            let layout = FinishLayout(options.finishing.finish, width: width, height: height, stamp: options.finishing.stamp, frame: options.finishing.frame, isCornerTaken: options.watermark != nil)
            image = FinishPainter.compose(photo, layout: layout)
            if options.finishing.finish != .plain { window = layout.window }
        }

        let colorSpace = colorSpace ?? source.colorSpace ?? CGColorSpace(name: CGColorSpace.sRGB)!
        let quality = [kCGImageDestinationLossyCompressionQuality as CIImageRepresentationOption: options.quality]
        let data: Data?
        switch options.format {
        case .jpeg: data = context.jpegRepresentation(of: image, colorSpace: colorSpace, options: quality)
        case .heic: data = context.heifRepresentation(of: image, format: .RGBA8, colorSpace: colorSpace, options: quality)
        case .png: data = context.pngRepresentation(of: image, format: .RGBA8, colorSpace: colorSpace, options: [:])
        }
        guard let data else { throw ExportError.encodingFailed }
        return (data, window)
    }
}
