import CoreImage
import SwiftUI
import AurumCore
import AurumDesign
import AurumRender
import AurumServices

/// The tools on the Studio's rail, in rail order.
public enum StudioTool: String, CaseIterable, Identifiable {
    case fixes, looks, adjust, retouch, crop, text, stickers

    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .fixes: return String(localized: "Fixes")
        case .looks: return String(localized: "Looks")
        case .adjust: return String(localized: "Adjust")
        case .retouch: return String(localized: "Retouch")
        case .crop: return String(localized: "Crop")
        case .text: return String(localized: "Text")
        case .stickers: return String(localized: "Stickers")
        }
    }

    /// Member tools carry a crown on the rail. They can be used freely;
    /// membership is asked for only at export.
    public var isPremium: Bool { self == .retouch }
}

/// All editing state for one photo. Every change goes through `EditHistory`,
/// so undo and redo cover looks, adjustments, crop and overlays alike.
///
/// Continuous gestures (sliders, dragging an overlay) call `beginInteraction`,
/// any number of `preview` calls, then `endInteraction`, which records a
/// single undo step.
@MainActor
public final class StudioViewModel: ObservableObject, Identifiable {
    public let id = UUID()

    @Published public private(set) var history: EditHistory
    @Published public var activeTool: StudioTool? = .looks {
        // The crop tool works on the photo before the crop.
        didSet {
            if (activeTool == .crop) != (oldValue == .crop) {
                // The frame is drawn over the whole photo, so there is nothing to lay beside it.
                if activeTool == .crop { isDivided = false }
                render()
            }
            if activeTool != .text { dropPendingText() }
        }
    }
    /// True while the straighten control is moving; the crop stage lays a finer grid over the photo.
    @Published public var isStraightening = false
    /// The preview again with more pixels, rendered while the photo is zoomed in.
    @Published public private(set) var detail: CGImage?
    @Published public var selectedCollectionID: String
    /// False while the Looks are shown as covers, true while one collection is open.
    @Published public private(set) var isCollectionOpen = false
    /// Look id to the photo in that look, for the covers of the collections.
    @Published public private(set) var covers: [String: CGImage] = [:]
    @Published public var lookQuery = ""
    @Published public var selectedOverlayID: UUID? {
        didSet { if pendingText != nil, selectedOverlayID != pendingText?.id { pendingText = nil } }
    }
    /// The selected text while it has no words. It is shown on the photo as a
    /// hint and can be placed and styled, but joins the document only with its
    /// first letter, so an empty text is never undone, kept or exported.
    @Published public private(set) var pendingText: Overlay?
    /// Where in the stack `pendingText` belongs, and whether its words were in the document before.
    private var pendingIndex = 0
    private var isPendingErased = false
    @Published public private(set) var thumbnails: [String: CGImage] = [:]
    @Published public private(set) var isLoading = true
    @Published public private(set) var loadFailed = false
    @Published public private(set) var favouriteLookIDs: Set<String>
    @Published public var isExportPresented = false {
        didSet {
            guard !isExportPresented else { return }
            renderNextThumbnail()
            if areCoversWaiting { developCovers() }
        }
    }
    @Published public var isComparing = false {
        didSet { if isComparing != oldValue { render() } }
    }

    /// The original lies beside the edit, with a line between them.
    @Published public private(set) var isDivided = false
    /// The photo without looks or adjustments, in the crop it was last asked for.
    @Published public private(set) var original: CGImage?
    private var originalCrop: CropSpec?

    /// What was found in the photo; nil until it has been looked at.
    @Published public private(set) var analysis: SceneAnalysis?
    /// Someone is in the photo, so there is a background to change.
    @Published public private(set) var hasPerson = false
    /// Whether there is a face to retouch; nil until the photo has been looked at.
    @Published public private(set) var hasFace: Bool?
    /// The photo in miniature with each suggestion made.
    @Published public private(set) var fixPictures: [AutoSuggestion.Kind: CGImage] = [:]
    /// True when the last touch could not be made and was taken off again.
    @Published public private(set) var didTouchFail = false
    /// Where the person is in Adjust. It outlives the sheet, so coming back finds things as they were left.
    @Published var fine = FineColour()
    /// Retouch has its eraser in hand, so a finger on the photo brushes instead of moving it.
    @Published public var isEraserOut = false
    /// The eraser's size, 0...1.
    @Published public var eraserSize = 0.35

    /// True while the photo is shown as six frames instead of on the canvas.
    @Published public private(set) var isChoosingLook = false
    /// The six frames; nil until the photo is open.
    @Published public private(set) var lookSheet: LookSheetModel?

    public let scheduler: PreviewScheduler
    public let isNew: Bool
    let deps: AppDependencies
    let currentEntitlement: () -> Entitlement
    private var thumbnailProxy: CIImage?
    private var proxy: CIImage?
    private var lookSheetGround: LookSheetGround?
    /// The crop and touches `covers` were made with.
    private var coverGround: LookSheetGround?
    private var coverTask: Task<Void, Never>?
    /// The covers were interrupted by an export.
    private var areCoversWaiting = false
    let touching: PhotoTouching
    private var isAnalysing = false
    private var isOpeningExport = false
    /// Looks waiting for a thumbnail, oldest first, and the one being rendered.
    private var thumbnailQueue: [String] = []
    private var renderingThumbnail: String?
    /// True from the first movement of a finger until it is done.
    private(set) var isInteracting = false
    private var isZoomed = false
    private var detailProxy: CIImage?
    private var detailTask: Task<Void, Never>?
    /// The edit as it was when last saved to the library, and when that was.
    private var printed: (document: EditDocument, date: Date)?
    /// The edit as it was opened, dressed in its starting look; the draft it was opened from, if any.
    private var baseline: EditDocument
    private let opened: EditDocument?
    /// Only a completed JSON write advances kept. Undo can queue a removal behind it.
    private var requested: EditDocument?
    private var kept: EditDocument?
    private var pictured: EditDocument?
    private var revision = 0
    @Published private(set) var saveFailed = false
    /// A live edit still waiting to be handed over must get its own save attempt.
    var needsExitConfirmation: Bool { saveFailed && pendingSave == nil }
    /// When the edit last changed. Undo brings back an older document, but is itself a change.
    private var changedAt: Date
    /// The photo is nowhere but in this app, so it stays in the Vault even unedited.
    private var isOnlyCopy = false
    private var pendingSave: Task<Void, Never>?
    private var writing: Task<Void, Never>?

    /// Longest side of the on-screen proxy and of look thumbnails, in pixels.
    static let previewPixelSize: CGFloat = 1600
    /// Longest side of the photo while it is looked at closely.
    static let detailPixelSize: CGFloat = 3200
    static let thumbnailPixelSize: CGFloat = 220
    /// Height of the photo on a cover, in pixels. Covers that show several looks show each at half this.
    static let coverPixelSize: CGFloat = 540
    /// Side of a suggestion's picture, in pixels.
    static let fixPixelSize: CGFloat = 276

    public init(document: EditDocument, isNew: Bool, deps: AppDependencies, entitlement: @escaping () -> Entitlement) {
        self.history = EditHistory(initial: document)
        self.isNew = isNew
        self.baseline = document
        self.opened = isNew ? nil : document
        self.requested = isNew ? nil : document
        self.kept = isNew ? nil : document
        self.changedAt = document.modifiedAt
        self.deps = deps
        self.currentEntitlement = entitlement
        self.scheduler = PreviewScheduler(engine: deps.engine)
        self.touching = deps.touching(document)
        self.favouriteLookIDs = Set(deps.preferences.favouriteLookIDs.map(deps.catalog.currentID(of:)))
        let vibes = deps.preferences.vibes
        self.selectedCollectionID = vibes.first(where: { id in deps.catalog.collections.contains { $0.id == id } })
            ?? deps.catalog.collections.first?.id ?? ""
        scheduler.onTouchFailed = { [weak self] asked, standing in
            // Unless they have been changed or undone meanwhile.
            guard let self, self.document.photoTouches == asked else { return }
            self.didTouchFail = true
            self.edit { $0.touches = standing.isEmpty ? nil : standing }
        }
    }

    public var document: EditDocument { history.current }
    public var catalog: LookCatalog { deps.catalog }
    public var entitlement: Entitlement { currentEntitlement() }

    // MARK: Loading

    /// Loads the photo, then applies a shared preset or the look chosen in the
    /// Salon. With neither, a new photo opens on the six frames, unless it was
    /// opened for one `tool`.
    public func load(startingLook: String?, preset: Preset?, tool: StudioTool? = nil) async {
        do {
            let proxy = try await deps.photos.image(for: document.source.localIdentifier, maxPixelSize: Self.previewPixelSize)
            await loaded(proxy: proxy, startingLook: startingLook, preset: preset, tool: tool)
        } catch {
            isLoading = false
            loadFailed = true
        }
    }

    /// Separated from `load` so tests can supply an image directly.
    func loaded(proxy: CIImage, startingLook: String?, preset: Preset?, tool: StudioTool? = nil) async {
        self.proxy = proxy
        scheduler.setProxy(proxy, touching: touching)
        if let tool { activeTool = tool }
        let thumb = RenderEngine.proxy(of: proxy, maxPixelSize: Self.thumbnailPixelSize)
        thumbnailProxy = thumb
        if isNew {
            var doc = document
            if let preset {
                doc = preset.apply(to: doc)
            } else if let startingLook, catalog.look(id: startingLook) != nil {
                doc.applyLook(startingLook)
            } else if tool == nil {
                isChoosingLook = true
                dealLookSheet(proxy)
            }
            // The starting look is where the user begins, not an edit to undo.
            history = EditHistory(initial: doc)
            baseline = doc
        }
        if let look = activeLookRecipe { selectedCollectionID = look.collection }
        isLoading = false
        render()
        if isOnlyCopy { keep() }
    }

    // MARK: The six frames

    /// True when the photo opened on the six frames and nothing has been on the canvas yet, so leaving them leaves the Studio.
    var isLookSheetFirst: Bool { isChoosingLook && !hasShownCanvas }
    private var hasShownCanvas = false

    /// What the frames were made from; when it changes they are dealt again.
    private struct LookSheetGround: Equatable {
        var crop: CropSpec
        var touches: [PhotoTouch]
    }

    private func dealLookSheet(_ photo: CIImage) {
        lookSheetGround = LookSheetGround(crop: document.crop, touches: document.photoTouches)
        let cropped = document.crop.isIdentity ? photo : FilterGraph.applyCrop(document.crop, to: photo)
        let sheet = LookSheetModel(
            photo: cropped, engine: deps.engine, catalog: catalog, taste: deps.preferences.vibes,
            // The same photo always gets the same sheet, which String.hashValue would not give.
            seed: document.source.localIdentifier.utf8.reduce(7) { ($0 &* 31 &+ Int($1)) % 1_000_003 }
        )
        lookSheet = sheet
        sheet.deal()
    }

    /// Back to the six frames from the Looks sheet.
    public func showLookSheet() {
        guard let photo = scheduler.photo else { return }
        if lookSheet == nil || lookSheetGround != LookSheetGround(crop: document.crop, touches: document.photoTouches) { dealLookSheet(photo) }
        isChoosingLook = true
    }

    /// The person's choice on the six frames. Undo takes it off again.
    public func keepLook(_ look: LookRecipe) {
        edit { $0.applyLook(look.id, intensity: LookPicks.startingIntensity(of: look)) }
        selectedCollectionID = look.collection
        deps.preferences.learnTaste(look.collection)
        deps.analytics.track(.lookApplied(lookID: look.id, premium: look.tier == .member))
        closeLookSheet()
    }

    /// Leaves the six frames for the canvas and the whole catalogue.
    public func closeLookSheet() {
        isChoosingLook = false
        hasShownCanvas = true
        activeTool = .looks
        isCollectionOpen = false
    }

    // MARK: The covers

    public func openCollection(_ id: String) {
        selectedCollectionID = id
        isCollectionOpen = true
    }

    /// Back to the covers.
    public func closeCollection() {
        isCollectionOpen = false
        // Saved has no cover of its own, so the look's collection stands at the front.
        if selectedCollectionID == Self.favouritesID {
            selectedCollectionID = activeLookRecipe?.collection ?? catalog.collections.first?.id ?? ""
        }
    }

    /// Puts the photo, as it is now cropped, on the covers. The ones at the
    /// front come first. Does nothing while the photo is as it was.
    func developCovers() {
        guard let photo = scheduler.photo else { return }
        let ground = LookSheetGround(crop: document.crop, touches: document.photoTouches)
        guard coverGround != ground else { return }
        coverGround = ground
        areCoversWaiting = false
        coverTask?.cancel()
        let cropped = document.crop.isIdentity ? photo : FilterGraph.applyCrop(document.crop, to: photo)
        let front = catalog.collections.firstIndex { $0.id == selectedCollectionID } ?? 0
        var waiting: [(look: LookRecipe, isPart: Bool)] = []
        for (_, collection) in catalog.collections.enumerated().sorted(by: { abs($0.offset - front) < abs($1.offset - front) }) {
            let looks = LookCovers.looks(for: collection.id, catalog: catalog)
            waiting += looks.map { ($0, looks.count > 1) }
        }
        waiting += LookCovers.sixLooks(catalog: catalog).map { ($0, true) }
        let engine = deps.engine
        coverTask = Task { [weak self] in
            let subject = await engine.subject(of: cropped, aspect: LookCovers.aspect)
            let whole = RenderEngine.proxy(of: subject, maxPixelSize: Self.coverPixelSize)
            let part = RenderEngine.proxy(of: subject, maxPixelSize: Self.coverPixelSize / 2)
            var done: Set<String> = []
            for (look, isPart) in waiting where done.insert(look.id).inserted {
                guard !Task.isCancelled else { return }
                // An export has the engine to itself; the covers start again after it.
                if self?.isExportPresented != false {
                    self?.coverGround = nil
                    self?.areCoversWaiting = true
                    return
                }
                let picture = await engine.sheetPicture(lookID: look.id, proxy: isPart ? part : whole)
                guard !Task.isCancelled else { return }
                self?.covers[look.id] = picture
            }
        }
    }

    // MARK: Editing

    /// Applies a discrete change as one undo step.
    public func edit(_ change: (inout EditDocument) -> Void) {
        var doc = document
        change(&doc)
        if isInteracting {
            history.update(doc)
        } else {
            history.commit(doc)
        }
        keepChange()
        render()
    }

    public func beginInteraction() {
        guard !isInteracting else { return }
        isInteracting = true
        history.beginTransaction()
    }

    public func endInteraction() {
        guard isInteracting else { return }
        isInteracting = false
        history.commit(document)
        keep()
        render()
    }

    public var canUndo: Bool { history.canUndo || pendingText != nil }
    public var canRedo: Bool { history.canRedo }

    public func undo() {
        if pendingText != nil {
            // Takes back the empty text, and with it any words just erased.
            let wasErased = isPendingErased
            dropPendingText()
            guard wasErased else { return }
        }
        history.undo()
        keepChange()
        render()
    }

    public func redo() {
        dropPendingText()
        history.redo()
        keepChange()
        render()
    }

    func render() {
        scheduler.request(document, compareOriginal: isComparing, isFraming: activeTool == .crop, isLive: isInteracting)
        refreshDetail()
        refreshOriginal()
    }

    public func toggleDivider() {
        isDivided.toggle()
        refreshOriginal()
    }

    /// Renders the original for the divider, once per crop.
    private func refreshOriginal() {
        let doc = document
        guard isDivided, !isInteracting, originalCrop != doc.crop, let proxy else { return }
        originalCrop = doc.crop
        original = nil
        Task {
            let plain = await deps.engine.renderPreview(doc, proxy: proxy, compareOriginal: true)
            guard originalCrop == doc.crop else { return }
            original = plain
            if plain == nil { originalCrop = nil }
        }
    }

    // MARK: Looking closely

    /// Told by the canvas when the photo is close enough for the preview's pixels to show.
    func setZoomed(_ zoomed: Bool) {
        guard zoomed != isZoomed else { return }
        isZoomed = zoomed
        if !zoomed { detailProxy = nil }
        refreshDetail()
    }

    /// Once the edit has rested a moment, renders the photo again with the pixels it really has.
    private func refreshDetail() {
        detailTask?.cancel()
        if detail != nil { detail = nil }
        let size = document.source.pixelSize
        guard isZoomed, !isInteracting, !isComparing, CGFloat(max(size.width, size.height)) > Self.previewPixelSize else { return }
        let doc = document
        detailTask = Task {
            try? await Task.sleep(nanoseconds: 250_000_000)
            guard !Task.isCancelled else { return }
            if detailProxy == nil {
                let large = try? await deps.photos.image(for: doc.source.localIdentifier, maxPixelSize: Self.detailPixelSize)
                guard !Task.isCancelled else { return }
                detailProxy = large
            }
            guard var large = detailProxy else { return }
            if !doc.photoTouches.isEmpty {
                guard let touched = try? await touching.apply(doc.photoTouches, to: large), !Task.isCancelled else { return }
                large = touched
            }
            let sharp = await deps.engine.renderPreview(doc, proxy: large)
            guard !Task.isCancelled else { return }
            detail = sharp
        }
    }

    // MARK: Fixes

    /// Looks at the photo once, for the suggestions.
    public func analyse() async {
        guard analysis == nil, !isAnalysing else { return }
        isAnalysing = true
        defer { isAnalysing = false }
        let found = (try? await touching.analysis()) ?? SceneAnalysis()
        hasPerson = (try? await touching.hasPerson()) ?? false
        hasFace = await !faces(foundIn: found).isEmpty
        analysis = found
    }

    /// The faces a retouch will work on: one answer for the controls, the
    /// preview and the export, whoever looked first.
    private func faces(foundIn analysis: SceneAnalysis) async -> [FaceGeometry] {
        let id = document.source.localIdentifier
        let cache = deps.engine.faceCache
        if let known = await cache.known(for: id) { return known }
        if !analysis.faces.isEmpty {
            await cache.store(analysis.faces, for: id)
            return analysis.faces
        }
        guard let proxy else { return [] }
        return await cache.faces(for: id, image: proxy)
    }

    /// What to offer: what this photo needs most first, then what faces and people make possible.
    public var offeredFixes: [AutoSuggestion.Kind] {
        guard let analysis else { return [] }
        var kinds = AutoSuggestions.rank(analysis).map(\.kind)
        if !analysis.faces.isEmpty, !kinds.contains(.brightenFaces) { kinds.append(.brightenFaces) }
        if hasPerson, !kinds.contains(.blurBackground) { kinds.append(.blurBackground) }
        return kinds
    }

    /// Makes the suggestions' pictures, one at a time so that nothing else has to wait long for the engine.
    func drawFixPictures() async {
        for kind in offeredFixes where fixPictures[kind] == nil {
            guard !Task.isCancelled, !isExportPresented else { return }
            if let picture = try? await touching.miniature(kind, of: document, engine: deps.engine, side: Self.fixPixelSize) { fixPictures[kind] = picture }
        }
    }

    /// Something in the photo is worth putting right and hasn't been yet.
    var hasNotableFix: Bool {
        guard let analysis else { return false }
        return AutoSuggestions.rank(analysis).contains {
            $0.score >= 0.55 && $0.kind != .blurBackground && !AutoFix.isOn($0.kind, in: document, analysis: analysis)
        }
    }

    public func isOn(_ kind: AutoSuggestion.Kind) -> Bool {
        analysis.map { AutoFix.isOn(kind, in: document, analysis: $0) } ?? false
    }

    /// Makes a suggestion, or takes it off again.
    public func turn(_ kind: AutoSuggestion.Kind, on: Bool) {
        guard let analysis else { return }
        didTouchFail = false
        edit { AutoFix.turn(kind, on: on, in: &$0, analysis: analysis) }
        if on { deps.analytics.track(.toolOpened(tool: "fixes.\(kind.rawValue)")) }
    }

    public func setTouch(_ touch: PhotoTouch) {
        didTouchFail = false
        edit { $0.addTouch(touch) }
    }

    public func removeTouch(_ kind: PhotoTouch.Kind) {
        edit { $0.removeTouch(kind) }
    }

    // MARK: Eraser

    var isErasing: Bool { activeTool == .retouch && isEraserOut && !isChoosingLook }

    /// Fills what was brushed over from its surroundings. `points` are
    /// normalised to the cropped photo, `radius` to its width.
    public func erase(_ points: [NormalizedPoint], radius: Double) {
        let crop = document.crop
        let size = document.source.pixelSize
        let stroke = BrushMask.Stroke(
            points: points.map { CropFrame.sourcePoint($0, crop: crop, source: size) },
            radius: CropFrame.sourceLength(radius, crop: crop, source: size)
        )
        setTouch(PhotoTouch(.remove, mask: BrushMask(strokes: [stroke])))
    }

    // MARK: Looks

    public var activeLook: LookApplication? {
        document.activeLookIndex.flatMap { i -> LookApplication? in
            if case .look(let l) = document.operations[i].kind { return catalog.current(l) }
            return nil
        }
    }

    public var activeLookRecipe: LookRecipe? {
        activeLook.flatMap { catalog.look(id: $0.lookID) }
    }

    /// Looks shown in the strip: search results, favourites, or the selected collection.
    public var visibleLooks: [LookRecipe] {
        let query = lookQuery.trimmingCharacters(in: .whitespaces)
        return query.isEmpty ? collectionLooks : catalog.search(query)
    }

    /// The looks of the open collection, or those the person saved.
    var collectionLooks: [LookRecipe] {
        if selectedCollectionID == Self.favouritesID {
            return catalog.looks.filter { favouriteLookIDs.contains($0.id) }
        }
        return catalog.looks(in: selectedCollectionID)
    }

    public static let favouritesID = "favourites"

    /// Tapping a thumbnail. Tapping the active look again removes it.
    /// Premium looks can be tried freely; membership is asked for only at export.
    public func selectLook(_ lookID: String) {
        if activeLook?.lookID == lookID {
            edit { doc in
                if let i = doc.activeLookIndex { doc.removeOperation(id: doc.operations[i].id) }
            }
            return
        }
        guard let look = catalog.look(id: lookID) else { return }
        let intensity = LookPicks.intensity(after: activeLook, for: look, catalog: catalog)
        edit { $0.applyLook(lookID, intensity: intensity) }
        deps.analytics.track(.lookApplied(lookID: lookID, premium: look.tier == .member))
    }

    /// Looks is open, so a stroke or an arrow key moves to another look. With
    /// any other tool a sideways stroke is a slip, and must not change the photo.
    var isChangingLooks: Bool { activeTool == .looks }

    /// Swiping across the photo moves to the next or previous look.
    public func cycleLook(by offset: Int) {
        let next: LookRecipe?
        if let current = activeLook?.lookID {
            next = catalog.neighbour(of: current, offset: offset)
        } else {
            let looks = catalog.looks(in: selectedCollectionID)
            next = offset >= 0 ? looks.first : looks.last
        }
        guard let next else { return }
        selectLook(next.id)
        selectedCollectionID = next.collection
    }

    public func setLookIntensity(_ value: Double) {
        edit { $0.setActiveLookIntensity(value) }
    }

    public func setRefine(_ refine: RefineOverrides) {
        edit { $0.setActiveLookRefine(refine) }
    }

    public func toggleFavourite(_ lookID: String) {
        if favouriteLookIDs.remove(lookID) == nil { favouriteLookIDs.insert(lookID) }
        deps.preferences.favouriteLookIDs = favouriteLookIDs
    }

    /// Requests a thumbnail of the user's photo with a look applied. Cached by the engine.
    ///
    /// The engine renders one thing at a time, so thumbnails are handed to it
    /// singly: a preview or an export waits for one thumbnail at most, not
    /// for the whole strip.
    public func requestThumbnail(for lookID: String) {
        guard thumbnails[lookID] == nil, renderingThumbnail != lookID, !thumbnailQueue.contains(lookID), thumbnailProxy != nil else { return }
        thumbnailQueue.append(lookID)
        renderNextThumbnail()
    }

    /// Pauses while the export sheet is up, so the export has the engine to itself.
    private func renderNextThumbnail() {
        guard renderingThumbnail == nil, !isExportPresented, let proxy = thumbnailProxy, !thumbnailQueue.isEmpty else { return }
        let lookID = thumbnailQueue.removeFirst()
        renderingThumbnail = lookID
        let engine = deps.engine
        let assetID = document.source.localIdentifier
        Task {
            let image = await engine.thumbnail(lookID: lookID, assetID: assetID, proxy: proxy)
            renderingThumbnail = nil
            if let image { thumbnails[lookID] = image }
            renderNextThumbnail()
        }
    }

    // MARK: Adjust

    public func adjustment(_ control: AdjustmentControl) -> Double {
        document.adjustments[control]
    }

    public func setAdjustment(_ control: AdjustmentControl, _ value: Double) {
        edit { $0.adjustments[control] = value }
    }

    public func resetAdjustments() {
        edit { $0.adjustments = AdjustmentSet() }
    }

    /// Adjust has one of its fine controls open.
    var openColourTool: ColourTool? { activeTool == .adjust ? fine.tool : nil }

    /// Closes the open fine control.
    func closeColourTool() {
        endInteraction()
        fine.tool = nil
    }

    /// Takes off what `tool` did, and nothing else.
    func reset(_ tool: ColourTool) {
        endInteraction()
        edit { tool.reset(&$0.adjustments) }
    }

    /// A ready curve, or the straight line again when it is on already.
    func setCurve(_ shape: CurveShape) {
        endInteraction()
        fine.channel = .all
        edit { $0.adjustments.curves.master = $0.adjustments.curves.master == shape.points ? [] : shape.points }
    }

    /// Moves a point of the open curve with a finger on its graph.
    func dragCurve(_ zone: CurveHandles.Zone, x: Double, y: Double) {
        let channel = fine.channel
        edit { $0.adjustments.curves[channel] = CurveHandles(saved: $0.adjustments.curves[channel]).moving(zone, x: x, y: y).saved }
    }

    func setCurve(_ zone: CurveHandles.Zone, to amount: Double) {
        let channel = fine.channel
        edit { $0.adjustments.curves[channel] = CurveHandles(saved: $0.adjustments.curves[channel]).setting(zone, to: amount).saved }
    }

    /// The dial or a finger on the curve starts or stops. A curve that came back to the straight line is no curve at all.
    func curveEditing(_ isEditing: Bool) {
        guard !isEditing else { return beginInteraction() }
        let channel = fine.channel
        let curve = document.adjustments.curves[channel]
        let settled = CurveHandles(saved: curve).settled
        if isInteracting, settled != curve { edit { $0.adjustments.curves[channel] = settled } }
        endInteraction()
    }

    /// Puts a ready pair of tints on, or takes it off again.
    func setTones(_ pair: TonePair) {
        endInteraction()
        edit {
            var next = pair.isIn($0.adjustments.splitToning) ? SplitToning() : pair.toning
            next.balance = $0.adjustments.splitToning.balance
            $0.adjustments.splitToning = next
        }
    }

    /// Chooses the colour under a finger on the photo for the colour mix.
    func pickColour(at point: NormalizedPoint) {
        Task {
            guard let c = await colour(at: point) else { return }
            fine.picked(point, ColorCube.band(c.r, c.g, c.b))
            Haptics.detent()
        }
    }

    /// The colour at `point` of the cropped photo as the colour mix finds it:
    /// with the look and the plain adjustments, before the fine ones.
    private func colour(at point: NormalizedPoint) async -> (r: Double, g: Double, b: Double)? {
        guard let photo = scheduler.photo else { return nil }
        var plain = document
        plain.overlays = []
        for tool in ColourTool.allCases where tool.isChanged(in: plain.adjustments) { tool.reset(&plain.adjustments) }
        if let mixGround, mixGround.photo === photo, mixGround.operations == plain.operations, mixGround.crop == plain.crop {
            return Self.averageColour(of: mixGround.picture, at: point)
        }
        let small = RenderEngine.proxy(of: photo, maxPixelSize: Self.mixPixelSize)
        guard let picture = await deps.engine.renderPreview(plain, proxy: small) else { return nil }
        mixGround = (photo, plain.operations, plain.crop, picture)
        return Self.averageColour(of: picture, at: point)
    }

    private var mixGround: (photo: CIImage, operations: [EditOperation], crop: CropSpec, picture: CGImage)?
    private static let mixPixelSize: CGFloat = 480

    /// An average of the few pixels under a fingertip, so that grain has no say.
    private static func averageColour(of image: CGImage, at point: NormalizedPoint) -> (r: Double, g: Double, b: Double)? {
        let spot = CGRect(x: (point.x * Double(image.width - 1)).rounded(.down) - 3, y: (point.y * Double(image.height - 1)).rounded(.down) - 3, width: 7, height: 7)
            .intersection(CGRect(x: 0, y: 0, width: image.width, height: image.height))
        guard !spot.isEmpty, let patch = image.cropping(to: spot), let space = CGColorSpace(name: CGColorSpace.sRGB) else { return nil }
        let count = patch.width * patch.height
        var pixels = [UInt8](repeating: 0, count: count * 4)
        let isDrawn = pixels.withUnsafeMutableBytes { bytes -> Bool in
            guard let context = CGContext(
                data: bytes.baseAddress, width: patch.width, height: patch.height, bitsPerComponent: 8,
                bytesPerRow: patch.width * 4, space: space, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
            ) else { return false }
            context.draw(patch, in: CGRect(x: 0, y: 0, width: patch.width, height: patch.height))
            return true
        }
        guard isDrawn, count > 0 else { return nil }
        func mean(_ channel: Int) -> Double {
            var sum = 0
            for i in stride(from: channel, to: pixels.count, by: 4) { sum += Int(pixels[i]) }
            return Double(sum) / Double(count * 255)
        }
        return (mean(0), mean(1), mean(2))
    }

    // MARK: Retouch

    /// Face retouching, applied to every face ("All faces").
    public var retouch: RetouchSettings { document.retouch }

    public func retouchValue(_ control: RetouchControl) -> Double {
        document.retouch.global[control]
    }

    public func setRetouch(_ control: RetouchControl, _ value: Double) {
        edit { doc in
            var settings = doc.retouch
            settings.global[control] = value
            doc.retouch = settings
        }
    }

    /// Replaces the whole retouch, as one undo step.
    public func setRetouch(_ settings: RetouchSettings) {
        edit { $0.retouch = settings }
    }

    /// The one-tap subtle retouch.
    public func applyNaturalRetouch() {
        setRetouch(RetouchSettings(global: .natural))
        deps.analytics.track(.toolOpened(tool: "retouch.natural"))
    }

    public func resetRetouch() {
        setRetouch(RetouchSettings())
    }

    // MARK: Crop

    public func setAspect(_ aspect: AspectPreset) {
        edit { doc in
            doc.crop = doc.crop.withAspect(aspect, source: doc.source.pixelSize)
        }
    }

    /// Moves the crop to `frame`, normalised to the photo as it is shown.
    public func setCropFrame(_ frame: NormalizedRect) {
        edit { $0.crop = CropFrame.placing(frame, in: $0.crop) }
    }

    public func rotateQuarterTurn() {
        edit { doc in
            doc.crop = doc.crop.turned(source: doc.source.pixelSize)
        }
    }

    public func flipHorizontal() {
        edit { $0.crop = $0.crop.mirrored() }
    }

    public func setStraighten(_ degrees: Double) {
        edit { $0.crop.straightenDegrees = (-45.0...45.0).clamp(degrees) }
    }

    public func resetCrop() {
        edit { $0.crop = .identity }
    }

    // MARK: Overlays

    /// What lies on the photo while it is edited: the document's overlays and `pendingText`.
    public var overlays: [Overlay] {
        var all = document.overlays
        if let pendingText { all.insert(pendingText, at: min(pendingIndex, all.count)) }
        return all
    }

    public var selectedOverlay: Overlay? {
        selectedOverlayID.flatMap { id in overlays.first { $0.id == id } }
    }

    /// Adds a text to the photo. Without words it waits as `pendingText`.
    @discardableResult
    public func addText(_ text: String = "") -> UUID {
        let overlay = Overlay(content: .text(TextOverlay(text: text)))
        if overlay.isBlank {
            pendingIndex = document.overlays.count
            isPendingErased = false
            pendingText = overlay
        } else {
            edit { $0.addOverlay(overlay) }
        }
        selectedOverlayID = overlay.id
        return overlay.id
    }

    private func dropPendingText() {
        if pendingText != nil { selectedOverlayID = nil }
    }

    @discardableResult
    public func addSticker(_ sticker: StickerDefinition) -> UUID {
        let overlay = Overlay(content: .sticker(StickerOverlay(stickerID: sticker.id, tier: sticker.tier)), scale: 0.6)
        edit { $0.addOverlay(overlay) }
        selectedOverlayID = overlay.id
        return overlay.id
    }

    public func updateOverlay(_ overlay: Overlay) {
        let index = document.overlays.firstIndex { $0.id == overlay.id }
        if overlay.isBlank {
            pendingText = overlay
            guard let index else { return }
            pendingIndex = index
            isPendingErased = true
            edit { $0.removeOverlay(id: overlay.id) }
        } else if index == nil, pendingText?.id == overlay.id {
            pendingText = nil
            edit { $0.overlays.insert(overlay, at: min(pendingIndex, $0.overlays.count)) }
        } else {
            edit { $0.updateOverlay(overlay) }
        }
    }

    /// Changes the selected overlay's text settings.
    public func updateSelectedText(_ change: (inout TextOverlay) -> Void) {
        guard var overlay = selectedOverlay, case .text(var text) = overlay.content else { return }
        change(&text)
        overlay.content = .text(text)
        updateOverlay(overlay)
    }

    public func removeSelectedOverlay() {
        guard let id = selectedOverlayID else { return }
        if document.overlays.contains(where: { $0.id == id }) { edit { $0.removeOverlay(id: id) } }
        selectedOverlayID = nil
    }

    // MARK: Presets and drafts

    /// Saves the current looks and adjustments as a reusable preset.
    public func saveAsPreset(named name: String) async -> Preset? {
        let preset = Preset(name: name, from: document)
        do {
            try await deps.presets.add(preset)
            return preset
        } catch {
            return nil
        }
    }

    public func shareLink(for preset: Preset) -> URL? {
        try? PresetLinkCodec(scheme: deps.brand.urlScheme).link(for: preset)
    }

    /// Called when the export sheet has saved this edit to the library.
    func didPrint(at date: Date) async {
        printed = (document, date)
        keep()
        await writing?.value
    }

    /// Only copies and printed photos stay even after undo. A nil request
    /// removes an unneeded draft, in order with any writes already underway.
    public func keep(withPicture: Bool = false) {
        pendingSave?.cancel()
        pendingSave = nil
        guard !isLoading, !loadFailed else { return }
        let document = self.document
        let draft = draftToKeep(document)
        let needsPicture = withPicture && draft != nil && draft != opened && pictured != document
        let write = requested != draft || saveFailed
        guard write || needsPicture else { return }
        requested = draft
        saveFailed = false
        revision += 1
        let current = revision
        let store = deps.drafts
        let earlier = writing
        let image = needsPicture ? scheduler.image : nil
        writing = Task {
            await earlier?.value
            // A picture requested during a write joins its result, including failure.
            if write && kept != draft {
                do {
                    if let draft {
                        try await store.save(draft, thumbnailJPEG: nil, modifiedAt: draft.modifiedAt)
                    } else {
                        try await store.delete(id: document.id)
                    }
                    kept = draft
                    pictured = nil
                } catch {
                    // Leave kept at the last successful revision for retry.
                }
            }
            guard current == revision else { return }
            if kept == draft, let image, let jpeg = Self.jpegThumbnail(of: image) {
                do {
                    try await store.saveThumbnail(jpeg, for: document.id)
                    pictured = document
                } catch {
                    // The Vault can rebuild a missing picture from the saved edit.
                }
            }
            guard current == revision else { return }
            writing = nil
            saveFailed = kept != draft
        }
    }

    private func draftToKeep(_ document: EditDocument) -> EditDocument? {
        guard document.needsDraft(baseline: baseline, isNew: isNew, isOnlyCopy: isOnlyCopy, hasPrint: printed != nil) else { return nil }
        var draft = document
        if let printed, printed.document == document {
            // Unchanged since the last save to the library: that is when it was last modified, not now.
            draft.modifiedAt = printed.date
        } else if document != baseline {
            draft.modifiedAt = changedAt
        }
        return draft
    }

    /// Keeps a finished change at once, and one still in progress, such as
    /// words being typed, when it pauses.
    private func keepChange() {
        changedAt = Date(timeIntervalSince1970: Date().timeIntervalSince1970.rounded(.down))
        guard isInteracting else { return keep() }
        pendingSave?.cancel()
        pendingSave = Task { [weak self] in
            try? await Task.sleep(nanoseconds: Self.saveDelay)
            guard !Task.isCancelled else { return }
            self?.keep()
        }
    }

    /// Saves the edit to the Vault with its picture, and waits until it is written.
    @discardableResult
    public func saveDraft() async -> Bool {
        keep(withPicture: true)
        while let current = writing {
            await current.value
            if pendingSave != nil { keep(withPicture: true) }
        }
        return !saveFailed
    }

    /// Called when a photo just taken could not be added to the library.
    func keepOnlyCopy() async {
        isOnlyCopy = true
        await saveDraft()
    }

    private static let saveDelay: UInt64 = 600_000_000

    /// Longest side of a draft's picture, large enough for the top of the Salon.
    static let draftPixelSize: CGFloat = 1080
    /// What earlier versions saved.
    static let oldDraftPixelSize = 480

    static func jpegThumbnail(of image: CGImage, maxSide: CGFloat = StudioViewModel.draftPixelSize) -> Data? {
        let ui = UIImage(cgImage: image)
        let scale = min(1, maxSide / max(ui.size.width, ui.size.height))
        let size = CGSize(width: ui.size.width * scale, height: ui.size.height * scale)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let small = UIGraphicsImageRenderer(size: size, format: format).image { _ in ui.draw(in: CGRect(origin: .zero, size: size)) }
        return small.jpegData(compressionQuality: 0.8)
    }

    // MARK: Export

    /// Opens the export. A retouch counts, and asks for membership, only where
    /// there is a face for it, so a photo nobody has looked at is looked at first.
    public func openExport() {
        dropPendingText()
        guard !document.retouch.isNeutral, hasFace == nil else {
            isExportPresented = true
            return
        }
        guard !isOpeningExport else { return }
        isOpeningExport = true
        Task {
            defer { isOpeningExport = false }
            let found = (try? await touching.analysis()) ?? SceneAnalysis()
            hasFace = await !faces(foundIn: found).isEmpty
            isExportPresented = true
        }
    }

    public func makeExportModel() -> ExportViewModel {
        var document = self.document
        if hasFace == false, !document.retouch.isNeutral { document.retouch = RetouchSettings() }
        let model = ExportViewModel(document: document, deps: deps, entitlement: entitlement, touching: touching)
        model.onPrinted = { [weak self] date in await self?.didPrint(at: date) }
        return model
    }

    public func toolOpened(_ tool: StudioTool) {
        activeTool = (activeTool == tool) ? nil : tool
        if activeTool != nil { deps.analytics.track(.toolOpened(tool: tool.rawValue)) }
        if tool != .text && tool != .stickers { selectedOverlayID = nil }
    }
}

extension AppDependencies {
    /// What makes the touches of an edit on its photo.
    func touching(_ document: EditDocument) -> PhotoTouching {
        let photos = photos
        return PhotoTouching(photoID: document.source.localIdentifier) { id, size in try await photos.image(for: id, maxPixelSize: size) }
    }
}
