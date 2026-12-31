import CoreImage
import AurumCore

/// One photo and the touches made to it (see `PhotoTouch`). Finds the faces
/// and people once, and keeps the last few removals, so taking the newest
/// touch off again or adding one more does not start from the beginning.
///
/// What fills a hole is always worked out on the same working copy and laid
/// over the photo at whatever size is wanted, so a saved photo shows what the
/// screen showed. Light and backgrounds are drawn at the size asked for.
public actor PhotoTouching {
    public enum BackgroundError: Error { case unavailable, noPerson }

    public typealias Loader = @Sendable (_ photoID: String, _ maxPixelSize: CGFloat) async throws -> CIImage

    /// Longest side of the working copy.
    public static let workingPixelSize: CGFloat = 2048
    /// Removals kept beyond those in the photo, for undo and redo.
    private static let spareRemovals = 4

    private let photoID: String
    private let load: Loader
    private let context = CIContext(options: [.cacheIntermediates: false])
    private var working: Task<CIImage, Error>?
    private var scene: Task<SceneAnalysis, Error>?
    private var person: Task<CIImage?, Error>?
    private var behind: (id: String, image: CIImage)?
    /// Oldest first; `touches` ends with the removal itself.
    private var patches: [(touches: [PhotoTouch], patch: ObjectRemover.Patch)] = []

    public init(photoID: String, load: @escaping Loader) {
        self.photoID = photoID
        self.load = load
    }

    // MARK: What is in the photo

    /// What was found in the photo, for the suggestions.
    public func analysis() async throws -> SceneAnalysis {
        if let scene { return try await scene.value }
        let context = context
        let working = photo()
        let task = Task.detached(priority: .userInitiated) {
            SceneAnalyzer.analyze(try await working.value, context: context).analysis
        }
        scene = task
        return try await task.value
    }

    /// Whether a person was found, so there is a background to change. A
    /// landscape's matte is all but empty, which doesn't count.
    public func hasPerson() async throws -> Bool { try await analysis().personCoverage >= 0.02 }

    private func photo() -> Task<CIImage, Error> {
        if let working { return working }
        let (load, id, context) = (load, photoID, context)
        let task = Task.detached(priority: .userInitiated) {
            Self.drawn(try await load(id, Self.workingPixelSize), context: context)
        }
        working = task
        return task
    }

    private func matte() async throws -> CIImage? {
        if let person { return try await person.value }
        let hasPerson = try await hasPerson()
        // Someone else may have asked while this waited.
        if let person { return try await person.value }
        let context = context
        let working = photo()
        let task = Task.detached(priority: .userInitiated) { () -> CIImage? in
            let image = try await working.value
            guard hasPerson, let mask = try? OnDeviceImaging.personMask(for: image) else { return nil }
            return Self.drawn(mask, context: context)
        }
        person = task
        return try await task.value
    }

    // MARK: Touches

    /// Lays `touches` over `photo`, this photo at any size. Removals are
    /// worked out here; the rest is drawn when the picture is.
    public func apply(_ touches: [PhotoTouch], to photo: CIImage, forPreview: Bool = false) async throws -> CIImage {
        var image = photo
        for (i, touch) in touches.enumerated() {
            do {
                image = try await apply(touch, after: Array(touches[..<i]), to: image)
            } catch is BackgroundError where forPreview {
                // Keep the other touches on screen and the missing choice in the draft.
                continue
            }
        }
        trim(keeping: touches)
        return image
    }

    private func apply(_ touch: PhotoTouch, after before: [PhotoTouch], to image: CIImage) async throws -> CIImage {
        switch touch.kind {
        case .redEye:
            return OnDeviceImaging.fixRedEye(image, faces: try await analysis().faces)
        case .remove:
            guard let mask = touch.mask, !mask.isEmpty else { return image }
            return try await patch(for: mask, touch: touch, after: before).laid(over: image)
        case .light:
            let faces = try await analysis().faces
            let direction = touch.direction.flatMap(OnDeviceImaging.LightDirection.init(rawValue:)) ?? .front
            return OnDeviceImaging.keyLight(image, faces: faces, direction: direction, intensity: touch.amount, person: try await matte().map { Self.fitted($0, to: image) })
        case .blur:
            guard let person = try await matte() else { return image }
            return try OnDeviceImaging.portraitBlur(image, amount: touch.amount, mask: Self.fitted(person, to: image))
        case .background:
            guard let background = try await background(of: touch) else { return image }
            guard let person = try await matte() else {
                if touch.requiresBackgroundPhoto { throw BackgroundError.noPerson }
                return image
            }
            return try OnDeviceImaging.replaceBackground(image, background: background, mask: Self.fitted(person, to: image))
        }
    }

    private func patch(for mask: BrushMask, touch: PhotoTouch, after before: [PhotoTouch]) async throws -> ObjectRemover.Patch {
        let key = before + [touch]
        if let known = patches.first(where: { $0.touches == key }) { return known.patch }
        // Filled from the photo as it was when this was brushed over.
        var base = try await photo().value
        for (i, earlier) in before.enumerated() {
            base = try await apply(earlier, after: Array(before[..<i]), to: base)
        }
        let (ground, context) = (base, context)
        let patch = try await Task.detached(priority: .userInitiated) {
            try ObjectRemover.patch(for: mask, on: ground, context: context)
        }.value
        if !patches.contains(where: { $0.touches == key }) { patches.append((key, patch)) }
        return patch
    }

    /// Forgets the oldest removals the photo no longer has.
    private func trim(keeping touches: [PhotoTouch]) {
        func isUsed(_ key: [PhotoTouch]) -> Bool { touches.starts(with: key) }
        var spare = patches.filter { !isUsed($0.touches) }.count - Self.spareRemovals
        patches.removeAll { entry in
            guard spare > 0, !isUsed(entry.touches) else { return false }
            spare -= 1
            return true
        }
    }

    private func background(of touch: PhotoTouch) async throws -> OnDeviceImaging.Background? {
        guard touch.requiresBackgroundPhoto else {
            return touch.background.flatMap(Backdrop.init(rawValue:))?.background
        }
        guard let id = touch.photo, !id.isEmpty else { throw BackgroundError.unavailable }
        if let behind, behind.id == id { return .image(behind.image) }
        let image: CIImage
        do {
            image = Self.drawn(try await load(id, Self.workingPixelSize), context: context)
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            throw BackgroundError.unavailable
        }
        behind = (id, image)
        return .image(image)
    }

    // MARK: Miniatures

    /// The photo in miniature with one suggestion made, to fill a square of `side` pixels.
    public func miniature(_ kind: AutoSuggestion.Kind, of document: EditDocument, engine: RenderEngine, side: CGFloat) async throws -> CGImage? {
        let analysis = try await analysis()
        var fixed = EditDocument(source: document.source)
        AutoFix.turn(kind, on: true, in: &fixed, analysis: analysis)
        let whole = try await photo().value
        let e = whole.extent
        let small = RenderEngine.proxy(of: whole, maxPixelSize: side * max(e.width, e.height) / max(1, min(e.width, e.height)))
        return await engine.renderPreview(fixed, proxy: try await apply(fixed.photoTouches, to: small))
    }

    // MARK: Building blocks

    /// Draws `image` once, so what follows doesn't work it out again. Its corner moves to zero.
    static func drawn(_ image: CIImage, context: CIContext) -> CIImage {
        let e = image.extent
        let space = image.colorSpace ?? CGColorSpace(name: CGColorSpace.displayP3)
        guard let drawn = context.createCGImage(image, from: e, format: .RGBA8, colorSpace: space) else { return image }
        return CIImage(cgImage: drawn)
    }

    /// `matte` stretched over `image`.
    private static func fitted(_ matte: CIImage, to image: CIImage) -> CIImage {
        let (m, e) = (matte.extent, image.extent)
        return matte.clampedToExtent()
            .transformed(by: CGAffineTransform(translationX: -m.minX, y: -m.minY)
                .concatenating(CGAffineTransform(scaleX: e.width / m.width, y: e.height / m.height))
                .concatenating(CGAffineTransform(translationX: e.minX, y: e.minY)))
            .cropped(to: e)
    }
}

/// What can go behind a person besides a photo of one's own. The names are saved in documents.
public enum Backdrop: String, CaseIterable, Sendable {
    case ivory, onyx, champagne, blush

    /// Top to bottom.
    public var swatch: [String] {
        switch self {
        case .ivory: return ["#F4EFE6", "#E6DDCF"]
        case .onyx: return ["#1A1A1C", "#0B0B0C"]
        case .champagne: return ["#E9D9BC", "#B89A6A"]
        case .blush: return ["#F2DEDB", "#C9A6A4"]
        }
    }

    var background: OnDeviceImaging.Background {
        .gradient(top: CollageRenderer.color(hex: swatch[0]), bottom: CollageRenderer.color(hex: swatch[1]))
    }
}
