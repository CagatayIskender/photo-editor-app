import CoreImage
import SwiftUI
import AurumCore
import AurumDesign
import AurumRender
import AurumServices

/// Everything a screen needs from outside itself. The app builds the live
/// set; previews and tests build one from mocks with `AppDependencies.sample()`.
public struct AppDependencies {
    public var catalog: LookCatalog
    public var brand: Brand
    public var engine: RenderEngine
    public var photos: PhotoLibraryService
    public var drafts: DraftStore
    /// Video edits in progress.
    public var videoDrafts: VideoDraftStore
    /// Collages, carousels and 3D moves in progress.
    public var atelierDrafts: AtelierDraftStore
    public var presets: PresetStore
    /// What was saved to the library, for the Salon and the Vault.
    public var prints: PrintStore
    public var purchases: PurchaseService
    /// Reminds the user two days before a free trial ends.
    public var reminder: TrialReminding
    public var analytics: Analytics
    public var remoteConfig: RemoteConfig
    public var preferences: Preferences
    /// Templates, intro and outro styles and the music catalogue.
    public var content: ContentLibrary
    /// Seasonal drops.
    public var drops: DropsStore
    /// Photos and videos kept in the app: what its camera took, and copies of
    /// picked ones it can't read in the library.
    public var files: MediaFiles

    public init(catalog: LookCatalog, brand: Brand, engine: RenderEngine, photos: PhotoLibraryService, drafts: DraftStore, presets: PresetStore, purchases: PurchaseService, analytics: Analytics, remoteConfig: RemoteConfig, preferences: Preferences, content: ContentLibrary = ContentLibrary.load(from: .main), drops: DropsStore? = nil, prints: PrintStore = PrintStore(directory: PrintStore.defaultDirectory()), reminder: TrialReminding = TrialReminder(), videoDrafts: VideoDraftStore = VideoDraftStore(directory: VideoDraftStore.defaultDirectory()), files: MediaFiles = MediaFiles(), atelierDrafts: AtelierDraftStore = AtelierDraftStore(directory: AtelierDraftStore.defaultDirectory())) {
        self.catalog = catalog
        self.brand = brand
        self.engine = engine
        self.photos = photos
        self.drafts = drafts
        self.presets = presets
        self.videoDrafts = videoDrafts
        self.prints = prints
        self.purchases = purchases
        self.reminder = reminder
        self.analytics = analytics
        self.remoteConfig = remoteConfig
        self.preferences = preferences
        self.content = content
        self.drops = drops ?? DropsStore(bundle: .main)
        self.files = files
        self.atelierDrafts = atelierDrafts
    }

    /// Mock services with generated sample photos, for previews and tests.
    @MainActor
    public static func sample(catalog: LookCatalog, entitlement: Entitlement = .free, directory: URL = FileManager.default.temporaryDirectory.appendingPathComponent("aurum-sample-\(UUID().uuidString)")) -> AppDependencies {
        AppDependencies(
            catalog: catalog,
            brand: .default,
            engine: RenderEngine(catalog: catalog),
            photos: SamplePhotoLibrary(),
            drafts: FileDraftStore(directory: directory.appendingPathComponent("Drafts"), catalog: catalog),
            presets: PresetStore(fileURL: directory.appendingPathComponent("presets.json")),
            purchases: MockPurchaseService(entitlement: entitlement),
            analytics: RecordingAnalytics(),
            remoteConfig: BundledRemoteConfig(),
            preferences: Preferences(defaults: UserDefaults(suiteName: "aurum.sample.\(UUID().uuidString)") ?? .standard),
            content: ContentLibrary.load(from: .main),
            drops: DropsStore(bundle: .main),
            prints: PrintStore(directory: directory.appendingPathComponent("Prints")),
            reminder: SilentTrialReminder(),
            videoDrafts: VideoDraftStore(directory: directory.appendingPathComponent("VideoDrafts")),
            files: MediaFiles(documents: directory),
            atelierDrafts: AtelierDraftStore(directory: directory.appendingPathComponent("AtelierDrafts"))
        )
    }
}

/// What the Vault shows: finished prints, edits still waiting, and saved presets.
public enum VaultSection: Hashable, CaseIterable {
    case prints, drafts, presets
}

/// The top-level tabs. The centre "+" is an action, not a tab.
public enum AppTab: Hashable {
    case salon, vault
}

/// Full-screen flows other than the Studio: the video editor, templates,
/// the camera and the media picker that starts a video.
public enum CreateFlow: Identifiable {
    case video(VideoEditorViewModel)
    case templates
    case camera
    case mediaPicker
    case depthMotion(DepthMotionViewModel)
    case collage(CollageViewModel)
    case carousel(CarouselViewModel)

    public var id: String {
        switch self {
        case .video(let model): return "video-\(model.id.uuidString)"
        case .templates: return "templates"
        case .camera: return "camera"
        case .mediaPicker: return "mediaPicker"
        case .depthMotion(let model): return "depthMotion-\(model.id.uuidString)"
        case .collage(let model): return "collage-\(model.id.uuidString)"
        case .carousel(let model): return "carousel-\(model.id.uuidString)"
        }
    }

    /// What keeps the collage, carousel or 3D move on screen.
    @MainActor
    var atelier: AtelierKeeper? {
        switch self {
        case .depthMotion(let model): return model.keeper
        case .collage(let model): return model.keeper
        case .carousel(let model): return model.keeper
        default: return nil
        }
    }
}

/// What covers the tabs. One full-screen cover shows whichever is set, so
/// moving from the camera to the Studio (or from Templates to the video
/// editor) replaces one cover with the next instead of stacking them.
public enum AppCover: Identifiable {
    case studio(StudioViewModel)
    case flow(CreateFlow)

    public var id: String {
        switch self {
        case .studio(let model): return "studio-\(model.id.uuidString)"
        case .flow(let flow): return flow.id
        }
    }
}

/// App-wide state: membership, onboarding, navigation into the Studio and
/// the Vault's drafts. Screens read it from the environment.
@MainActor
public final class AppModel: ObservableObject {
    public let deps: AppDependencies

    @Published public private(set) var entitlement: Entitlement = .free
    @Published public private(set) var hasCompletedOnboarding: Bool
    @Published public private(set) var config: RemoteConfigValues = .defaults
    @Published public var selectedTab: AppTab = .salon
    @Published public var isPickerPresented = false
    @Published public var studio: StudioViewModel?
    /// The video editor, templates, camera or media picker, when open.
    @Published public var flow: CreateFlow?
    @Published public private(set) var drafts: [DraftSummary] = []
    @Published public private(set) var videoDrafts: [VideoDraftSummary] = []
    @Published public private(set) var atelierDrafts: [AtelierDraftSummary] = []
    @Published public private(set) var presets: [Preset] = []
    /// Pictures saved to the library, newest first.
    @Published public private(set) var prints: [PrintSummary] = []
    /// The Vault's section. Nil until the user picks one: the Vault then opens
    /// on prints, or on drafts when there are none.
    @Published public var vaultSection: VaultSection?
    /// A finished print shown up close, over the tabs.
    @Published public var openPrint: PrintSummary?
    /// The month whose print is shown, over the tabs.
    @Published public private(set) var openMonth: MonthStamp?
    /// The last month whose print was opened, so the Salon stops offering it.
    @Published public private(set) var seenMonth: MonthStamp?
    /// Drafts whose picture was made again at a larger size in this session.
    @Published private(set) var sharpened: Set<UUID> = []
    /// A look chosen in the Salon before a photo was picked.
    @Published public var queuedLookID: String?
    /// A preset opened from a shared link, applied to the next photo picked.
    @Published public var queuedPreset: Preset?
    @Published public var notice: String?

    struct RecoveryPrompt {
        let id: UUID
        let missingCount: Int?
        let openCopy: (@MainActor (AppModel) async throws -> Void)?
    }

    @Published var recovery: RecoveryPrompt?
    private var opening = false
    /// Deleted things that can still be taken back; empty until the stores are read.
    @Published public private(set) var undoable: [Removal] = []
    /// What to say beside "Undo".
    @Published public private(set) var undoText = ""
    /// Out of the lists, but still on the phone until `finishRemoving` is through with them.
    private var pending: [Removal] {
        didSet { deps.preferences.removals = pending }
    }

    public init(deps: AppDependencies) {
        self.deps = deps
        self.hasCompletedOnboarding = deps.preferences.hasCompletedOnboarding
        self.entitlement = deps.purchases.entitlement
        self.seenMonth = deps.preferences.seenMonthlySheet
        self.pending = deps.preferences.removals
    }

    public var catalog: LookCatalog { deps.catalog }

    /// Looks rendered over the bundled photos, for the Salon and onboarding.
    private(set) lazy var gallery = SampleGallery(catalog: deps.catalog)

    /// Called once at launch.
    public func start() async {
        let kept = deps.files.all()
        deps.purchases.onEntitlementChange = { [weak self] entitlement in
            Task { @MainActor in
                guard let self else { return }
                self.entitlement = entitlement
                // Every answer from the store moves or removes the reminder.
                await self.deps.reminder.sync(self.deps.purchases.trial)
            }
        }
        await deps.purchases.start()
        config = await deps.remoteConfig.values()
        await tidyFiles(kept)
        await refreshVault()
        await offerRemovedAgain()
    }

    /// Clears away the files no edit needs any more. A capture that got neither
    /// into Photos nor into an edit, because the app was closed right after it
    /// was taken, is put in the Vault instead.
    private func tidyFiles(_ files: [URL]) async {
        let names = files.map(\.lastPathComponent)
        guard !names.isEmpty,
              let inPhotos = try? await deps.drafts.mentioned(names),
              let inVideos = try? await deps.videoDrafts.mentioned(names),
              let inAtelier = try? await deps.atelierDrafts.mentioned(names) else { return }
        for capture in deps.files.tidy(files, needed: inPhotos.union(inVideos).union(inAtelier)) {
            let identifier = MediaFiles.identifier(for: capture)
            if let size = MediaFiles.photoSize(at: capture) {
                let document = EditDocument(source: SourceAsset(localIdentifier: identifier, pixelSize: size))
                let photo = try? await deps.photos.image(for: identifier, maxPixelSize: StudioViewModel.draftPixelSize)
                var picture: CGImage?
                if let photo { picture = await deps.engine.renderPreview(document, proxy: photo) }
                try? await deps.drafts.save(document, thumbnailJPEG: picture.flatMap { StudioViewModel.jpegThumbnail(of: $0) })
            } else if let project = await Self.project(ofRecording: capture) {
                try? await deps.videoDrafts.save(VideoDraft(project: project))
            }
        }
    }

    /// Coming back to the app, perhaps after cancelling a trial in Settings.
    public func becameActive() async {
        guard deps.purchases.trial != .unknown else { return }
        await deps.purchases.refresh()
    }

    // MARK: Onboarding

    /// Leaves the first screen: by choosing a photo, or to look around first.
    public func completeOnboarding() {
        guard !hasCompletedOnboarding else { return }
        deps.preferences.hasCompletedOnboarding = true
        hasCompletedOnboarding = true
        deps.analytics.track(.onboardingCompleted)
    }

    // MARK: Opening the Studio

    /// Starts editing a photo from the library. The Studio opens at once and
    /// shows the photo in six looks as soon as the proxy loads.
    public func openPhoto(_ item: LibraryPhoto) {
        let document = EditDocument(source: SourceAsset(localIdentifier: item.id, pixelSize: item.pixelSize))
        let model = makeStudio(document: document, isNew: true)
        if isPickerPresented {
            // Presenting the Studio while the picker sheet is still closing can make
            // SwiftUI drop the new cover, so it opens once the sheet has gone.
            pendingStudio = model
            isPickerPresented = false
        } else {
            studio = model
        }
        deps.analytics.track(.photoImported(source: "library"))
        let lookID = queuedLookID
        let preset = queuedPreset
        queuedLookID = nil
        queuedPreset = nil
        Task { await model.load(startingLook: lookID, preset: preset) }
    }

    /// Reopens a saved draft exactly as it was left.
    /// True while the picker, the Studio or another flow is over the shell.
    var isShellCovered: Bool { isPickerPresented || pendingStudio != nil || studio != nil || flow != nil }

    /// True while no sample photo is on screen, so none should be rendered. The template cards show them too.
    var hidesSamples: Bool {
        if case .templates? = flow { return false }
        return isShellCovered
    }

    /// The Studio waiting for the picker sheet to finish closing.
    private var pendingStudio: StudioViewModel?

    /// Called by the picker sheet once it is fully dismissed.
    public func pickerDidDismiss() {
        if let model = pendingStudio {
            pendingStudio = nil
            studio = model
            completeOnboarding()
        } else if !isPickerPresented {
            // Closed without a photo, however that was done: what was waiting for one is off.
            queuedLookID = nil
            queuedPreset = nil
        }
    }

    public func openDraft(id: UUID) async {
        do {
            let document = try await deps.drafts.load(id: id)
            let model = makeStudio(document: document, isNew: false)
            studio = model
            await model.load(startingLook: nil, preset: nil)
        } catch {
            notice = String(localized: "This draft could not be opened.")
        }
    }

    public func closeStudio() {
        studio = nil
        Task { await refreshVault() }
    }

    // MARK: Photos and videos made here

    /// Opens a photo that is not in the library yet: one just taken, wearing
    /// the look it was shot with, or one dropped onto the app. It is kept in the
    /// app first, opened, and only then added to Photos, so neither a missing
    /// permission nor a failed save can lose it. False when it couldn't be kept.
    @discardableResult
    public func openNewPhoto(_ data: Data, fileExtension: String, lookID: String?, source: String) async -> Bool {
        guard let file = try? await deps.files.keepCapture(data, fileExtension: fileExtension),
              let size = MediaFiles.photoSize(at: file) else { return false }
        closeFlow()
        let document = EditDocument(source: SourceAsset(localIdentifier: MediaFiles.identifier(for: file), pixelSize: size))
        let model = makeStudio(document: document, isNew: true)
        studio = model
        deps.analytics.track(.photoImported(source: source))
        Task { await model.load(startingLook: lookID, preset: nil) }
        Task {
            do {
                try await deps.photos.save(data, fileExtension: fileExtension)
                deps.files.release(file)
            } catch {
                await model.keepOnlyCopy()
                notice = (error as? PhotoLibraryError) == .notAuthorized
                    ? String(localized: "Your photo is safe in AURUM. To add it to Photos too, allow access in Settings.")
                    : String(localized: "Your photo is safe in AURUM, but it couldn't be added to Photos.")
                if studio == nil { await refreshVault() }
            }
        }
        return true
    }

    /// Opens a video just recorded into `file`, then adds it to Photos. False
    /// when nothing playable was recorded.
    public func openRecording(_ file: URL) async -> Bool {
        guard let project = await Self.project(ofRecording: file) else {
            deps.files.release(file)
            return false
        }
        // Opening it keeps it as a draft, so it can always be found again.
        openVideo(project, source: "camera")
        Task {
            do {
                try await deps.photos.saveVideo(at: file)
                deps.files.release(file)
            } catch {
                notice = (error as? PhotoLibraryError) == .notAuthorized
                    ? String(localized: "Your video is safe in AURUM. To add it to Photos too, allow access in Settings.")
                    : String(localized: "Your video is safe in AURUM, but it couldn't be added to Photos.")
            }
        }
        return true
    }

    private static func project(ofRecording file: URL) async -> VideoProject? {
        guard let video = await MediaFiles.video(at: file) else { return nil }
        var project = VideoProject(aspect: video.size.aspectRatio > 1 ? .landscape : .story)
        project.append(Clip(kind: .video, source: SourceAsset(localIdentifier: MediaFiles.identifier(for: file), pixelSize: video.size), sourceDuration: video.duration))
        return project
    }

    /// Opens an image dropped onto the app.
    public func importDroppedImage(_ data: Data, fileExtension: String) async {
        guard studio == nil else { return }
        if await !openNewPhoto(data, fileExtension: fileExtension, lookID: nil, source: "drop") {
            notice = String(localized: "This image couldn't be opened.")
        }
    }

    func makeStudio(document: EditDocument, isNew: Bool) -> StudioViewModel {
        StudioViewModel(document: document, isNew: isNew, deps: deps, entitlement: { [weak self] in self?.entitlement ?? .free })
    }

    /// The "+" button and the Salon's call to action.
    public func startCreating(withLook lookID: String? = nil) {
        queuedLookID = lookID
        queuedPreset = nil
        isPickerPresented = true
    }

    // MARK: Video, templates and camera

    /// The Studio or a create flow, for the root view's single full-screen cover.
    public var cover: AppCover? {
        if let studio { return .studio(studio) }
        return flow.map { .flow($0) }
    }

    /// Called when the system dismisses the cover on its own.
    public func coverDismissed() {
        if case .video(let model)? = flow { model.close() }
        studio = nil
        closeFlow()
    }

    /// Picks photos and clips, then opens them in the video editor.
    public func startVideo() {
        flow = .mediaPicker
        deps.analytics.track(.toolOpened(tool: "video.new"))
    }

    public func openTemplates() {
        flow = .templates
        deps.analytics.track(.toolOpened(tool: "templates"))
    }

    public func openCamera() {
        flow = .camera
        deps.analytics.track(.toolOpened(tool: "camera"))
    }

    /// Opens the video editor on a project built from picked media, a template or the camera.
    public func openVideo(_ project: VideoProject, source: String) {
        let model = VideoEditorViewModel(project: project, deps: deps, entitlement: { [weak self] in self?.entitlement ?? .free })
        flow = .video(model)
        // What was just picked is already worth keeping.
        model.keep(withPoster: true)
        deps.analytics.track(.photoImported(source: "video.\(source)"))
    }

    public func closeVideoEditor() {
        if case .video(let model)? = flow {
            model.close()
            Task {
                await model.draftIsWritten()
                await refreshVault()
                await model.posterIsWritten()
                await refreshVault()
            }
        }
        flow = nil
    }

    /// A slow library check must not replace another editor or revive a deleted draft.
    private func canOpen(_ id: UUID) -> Bool {
        !Task.isCancelled && !isShellCovered && openPrint == nil && openMonth == nil && !hidden.contains(id) && recovery == nil
    }

    func openVideoDraft(id: UUID) async {
        guard !opening, canOpen(id) else { return }
        opening = true
        defer { opening = false }
        let draft = try? await deps.videoDrafts.load(id: id)
        let media = LibraryMediaSource(photos: deps.photos, content: deps.content)
        var missing: Set<String> = []
        for identifier in draft?.mediaIdentifiers ?? [] where await !media.contains(identifier) { missing.insert(identifier) }
        guard canOpen(id) else { return }
        switch draft?.recovery(missing: missing) ?? .unavailable {
        case .complete(let original):
            presentVideo(original)
        case .unavailable:
            recovery = RecoveryPrompt(id: id, missingCount: nil, openCopy: nil)
        case .partial(let count, let makeCopy):
            recovery = RecoveryPrompt(id: id, missingCount: count) { app in
                let copy = makeCopy()
                try await app.deps.videoDrafts.save(copy)
                app.pictureRecoveredVideo(copy, media: media)
                if app.canOpen(id) { app.presentVideo(copy) }
            }
        }
    }

    /// A reopened editor assumes its poster was saved too. Don't replace a later edit's poster.
    private func pictureRecoveredVideo(_ copy: VideoDraft, media: LibraryMediaSource) {
        Task {
            let store = deps.videoDrafts
            guard let image = try? await VideoPoster.render(copy.project, media: media, engine: deps.engine, maxPixelSize: Int(StudioViewModel.draftPixelSize)),
                  let jpeg = StudioViewModel.jpegThumbnail(of: image),
                  (try? await store.load(id: copy.id)) == copy else { return }
            try? await store.setPoster(jpeg, for: copy.id)
            await refreshVault()
        }
    }

    private func presentVideo(_ draft: VideoDraft) {
        flow = .video(VideoEditorViewModel(draft: draft, deps: deps, entitlement: membership))
    }

    func retryRecovery(_ prompt: RecoveryPrompt) async {
        recovery = nil
        await openEdit(id: prompt.id)
    }

    func acceptRecovery(_ prompt: RecoveryPrompt) async {
        guard let openCopy = prompt.openCopy, !opening else { return }
        recovery = nil
        guard canOpen(prompt.id) else { return }
        opening = true
        defer { opening = false }
        do {
            try await openCopy(self)
            await refreshVault()
        } catch {
            notice = String(localized: "The copy couldn't be saved. Your original draft is unchanged.")
        }
    }

    /// Closes whatever is open. A collage, carousel or 3D move is kept as it is.
    public func closeFlow() {
        if let keeper = flow?.atelier {
            keeper.keep(withPicture: true)
            Task {
                await keeper.isWritten()
                await refreshVault()
                await keeper.isPictured()
                await refreshVault()
            }
        }
        flow = nil
    }

    // MARK: 3D Motion, collage and carousel

    public func openDepthMotion() {
        flow = .depthMotion(listing(DepthMotionViewModel(deps: deps, entitlement: membership)))
        deps.analytics.track(.toolOpened(tool: "depthMotion"))
    }

    public func openCollage() {
        flow = .collage(listing(CollageViewModel(deps: deps, entitlement: membership)))
        deps.analytics.track(.toolOpened(tool: "collage"))
    }

    public func openCarousel() {
        flow = .carousel(listing(CarouselViewModel(deps: deps, entitlement: membership)))
        deps.analytics.track(.toolOpened(tool: "carousel"))
    }

    private var membership: () -> Entitlement { { [weak self] in self?.entitlement ?? .free } }

    /// A save may end after its screen was closed; the Vault lists it then too.
    private func listing(_ model: DepthMotionViewModel) -> DepthMotionViewModel { model.onPrinted = refreshSoon; return model }
    private func listing(_ model: CollageViewModel) -> CollageViewModel { model.onPrinted = refreshSoon; return model }
    private func listing(_ model: CarouselViewModel) -> CarouselViewModel { model.onPrinted = refreshSoon; return model }
    private var refreshSoon: () -> Void { { [weak self] in Task { await self?.refreshVault() } } }

    func openAtelierDraft(id: UUID) async {
        guard !opening, canOpen(id) else { return }
        opening = true
        defer { opening = false }
        let draft = try? await deps.atelierDrafts.load(id: id)
        var missing: Set<String> = []
        for identifier in draft?.mediaIdentifiers ?? [] where await !deps.photos.contains(identifier) { missing.insert(identifier) }
        guard canOpen(id) else { return }
        switch draft?.recovery(missing: missing) ?? .unavailable {
        case .complete(let original):
            presentAtelier(original)
        case .unavailable:
            recovery = RecoveryPrompt(id: id, missingCount: nil, openCopy: nil)
        case .partial(let count, let makeCopy):
            recovery = RecoveryPrompt(id: id, missingCount: count) { app in
                let copy = makeCopy()
                try await app.deps.atelierDrafts.save(copy)
                Task {
                    guard let jpeg = await app.deps.picture(of: copy) else { return }
                    try? await app.deps.atelierDrafts.setPicture(jpeg, for: copy)
                    await app.refreshVault()
                }
                if app.canOpen(id) { app.presentAtelier(copy) }
            }
        }
    }

    private func presentAtelier(_ readable: AtelierDraft) {
        switch readable.work {
        case .collage(let project):
            flow = .collage(listing(CollageViewModel(project: project, opened: readable, deps: deps, entitlement: membership)))
        case .carousel(let cut):
            flow = .carousel(listing(CarouselViewModel(deps: deps, entitlement: membership, cut: cut, opened: readable)))
        case .depthMotion(let scene):
            flow = .depthMotion(listing(DepthMotionViewModel(deps: deps, entitlement: membership, scene: scene, opened: readable)))
        }
    }

    // MARK: Vault

    /// Lists what is stored, without what the user has just deleted.
    public func refreshVault() async {
        let allDrafts = await deps.drafts.list()
        let allVideos = await deps.videoDrafts.list()
        let allAtelier = await deps.atelierDrafts.list()
        let allPresets = await deps.presets.all()
        let allPrints = await deps.prints.list()
        let gone = hidden
        drafts = allDrafts.filter { !gone.contains($0.id) }
        videoDrafts = allVideos.filter { !gone.contains($0.id) }
        atelierDrafts = allAtelier.filter { !gone.contains($0.id) }
        presets = allPresets.filter { !gone.contains($0.id) }
        prints = allPrints.filter { !gone.contains($0.id) }
    }

    /// Drafts that were changed since they were last printed, newest first.
    public var unfinished: [UnfinishedWork] {
        let videos = videoDrafts.map { draft in
            UnfinishedWork(draft, title: templateName(draft.templateID) ?? draft.lookID.flatMap { catalog.look(id: $0)?.name })
        }
        return UnfinishedWork.list(drafts: drafts, others: videos + atelierDrafts.map { UnfinishedWork($0) }, prints: prints)
    }

    private func templateName(_ id: String?) -> String? {
        guard let id, let template = deps.content.templates.first(where: { $0.id == id }) else { return nil }
        return Localized.dynamic(template.name)
    }

    /// Takes up something unfinished exactly where it was left.
    public func open(_ work: UnfinishedWork) {
        Task { await openEdit(id: work.id) }
    }

    /// Opens the Vault on one of its sections.
    public func showVault(_ section: VaultSection) {
        vaultSection = section
        selectedTab = .vault
    }

    /// Goes back to the edit a print was made from.
    public func editPrint(_ print: PrintSummary) {
        openPrint = nil
        guard let id = print.record.documentID else { return }
        Task { await openEdit(id: id) }
    }

    /// Opens whatever was saved under `id`; ids never repeat between the kinds of work.
    private func openEdit(id: UUID) async {
        if await deps.atelierDrafts.contains(id: id) {
            await openAtelierDraft(id: id)
        } else if await deps.videoDrafts.contains(id: id) {
            await openVideoDraft(id: id)
        } else {
            await openDraft(id: id)
        }
    }

    // MARK: Deleting, with a way back

    /// The prints, edits and presets no screen shows, because the user deleted them.
    private var hidden: Set<UUID> { Set(pending.flatMap { [$0.id, $0.edit].compactMap { $0 } }) }

    /// Return the edit that needs confirmation. Recheck the link when the user confirms.
    public func removePrint(_ print: PrintSummary, confirmedEdit: UUID? = nil) -> UUID? {
        guard let record = prints.first(where: { $0.id == print.id })?.record else { return nil }
        let modified = record.documentID.flatMap { edit in
            drafts.first { $0.id == edit }?.modifiedAt
                ?? videoDrafts.first { $0.id == edit }?.modifiedAt
                ?? atelierDrafts.first { $0.id == edit }?.modifiedAt
        }
        let edit = record.editToRemove(visible: prints.map(\.record), modifiedAt: modified)
        if let edit, edit != confirmedEdit { return edit }
        openPrint = nil
        remove(Removal(kind: .print, id: print.id, edit: edit))
        return nil
    }

    public func removeDraft(id: UUID) { remove(Removal(kind: .draft, id: id)) }

    public func removePreset(id: UUID) { remove(Removal(kind: .preset, id: id)) }

    /// Several deleted one after the other come back, or go, together.
    private func remove(_ removal: Removal) {
        guard !hidden.contains(removal.id) else { return }
        // Read before the print leaves the list.
        undoText = undoable.isEmpty ? removedText(removal) : String(localized: "\(undoable.count + 1) items deleted")
        undoable.append(removal)
        pending.append(removal)
        let gone = hidden
        drafts.removeAll { gone.contains($0.id) }
        videoDrafts.removeAll { gone.contains($0.id) }
        atelierDrafts.removeAll { gone.contains($0.id) }
        presets.removeAll { gone.contains($0.id) }
        prints.removeAll { gone.contains($0.id) }
    }

    /// Brings back everything deleted since the last `finishRemoving`.
    public func undoRemoving() async {
        let back = Set(undoable)
        undoable = []
        pending.removeAll { back.contains($0) }
        await refreshVault()
    }

    /// The time to take it back is over: deletes for good.
    public func finishRemoving() async {
        let going = undoable
        undoable = []
        for removal in going {
            switch removal.kind {
            case .draft: await deleteEdit(id: removal.id)
            case .preset: try? await deps.presets.remove(id: removal.id)
            case .print:
                if let edit = removal.edit { await deleteEdit(id: edit) }
                try? await deps.prints.delete(id: removal.id)
            }
            pending.removeAll { $0 == removal }
        }
        // What could not be deleted comes back into the lists, which is the truth.
        await refreshVault()
    }

    /// Deleted just before the app was closed: the choice to take it back is still the user's.
    private func offerRemovedAgain() async {
        guard !pending.isEmpty else { return }
        let presetIDs = Set(await deps.presets.all().map(\.id))
        let allPrints = await deps.prints.list()
        let draftIDs = Set(await deps.drafts.list().map(\.id))
        var there: [Removal] = []
        for removal in pending {
            switch removal.kind {
            case .draft:
                var isThere = draftIDs.contains(removal.id)
                if !isThere { isThere = await deps.videoDrafts.contains(id: removal.id) }
                if !isThere { isThere = await deps.atelierDrafts.contains(id: removal.id) }
                if isThere { there.append(removal) }
            case .preset: if presetIDs.contains(removal.id) { there.append(removal) }
            case .print: if allPrints.contains(where: { $0.id == removal.id }) { there.append(removal) }
            }
        }
        pending = there
        if let only = there.first {
            undoText = there.count == 1 ? removedText(only, among: allPrints) : String(localized: "\(there.count) items deleted")
        }
        undoable = there
    }

    private func removedText(_ removal: Removal, among prints: [PrintSummary]? = nil) -> String {
        switch removal.kind {
        case .draft: return String(localized: "Draft deleted")
        case .preset: return String(localized: "Preset deleted")
        case .print:
            let isVideo = (prints ?? self.prints).contains { $0.id == removal.id && $0.record.kind == PrintRecord.video }
            return isVideo
                ? String(localized: "Removed from the Vault. The video stays in your library.")
                : String(localized: "Removed from the Vault. The photo stays in your library.")
        }
    }

    public func showMonth(_ month: MonthStamp) {
        openMonth = month
        if seenMonth.map({ month > $0 }) ?? true {
            seenMonth = month
            deps.preferences.seenMonthlySheet = month
        }
    }

    public func closeMonth() { openMonth = nil }

    /// Makes a draft's picture again, once, when it is about to be shown large
    /// and the one it has is behind the edit, because the app was closed in the
    /// middle of it, or was made for a small tile by an earlier version. It
    /// stays as it is when the photo can no longer be read.
    func sharpenDraft(id: UUID) async {
        if let draft = atelierDrafts.first(where: { $0.id == id }) { return await pictureAgain(draft) }
        guard !sharpened.contains(id),
              let draft = drafts.first(where: { $0.id == id }), draft.isPictureBehind || isSmallPicture(draft.thumbnailURL),
              let document = try? await deps.drafts.load(id: id),
              let source = try? await deps.photos.image(for: document.source.localIdentifier, maxPixelSize: StudioViewModel.draftPixelSize),
              let photo = try? await deps.touching(document).apply(document.photoTouches, to: source),
              let picture = await deps.engine.renderPreview(document, proxy: photo),
              // The user may have reopened or deleted the draft meanwhile.
              studio == nil, drafts.contains(where: { $0.id == id && $0.modifiedAt == draft.modifiedAt }),
              let jpeg = StudioViewModel.jpegThumbnail(of: picture) else { return }
        try? await deps.drafts.save(document, thumbnailJPEG: jpeg, modifiedAt: draft.modifiedAt)
        sharpened.insert(id)
        await refreshVault()
    }

    private func pictureAgain(_ summary: AtelierDraftSummary) async {
        guard summary.isPictureBehind, !sharpened.contains(summary.id),
              let draft = try? await deps.atelierDrafts.load(id: summary.id),
              let jpeg = await deps.picture(of: draft) else { return }
        try? await deps.atelierDrafts.setPicture(jpeg, for: draft)
        sharpened.insert(summary.id)
        await refreshVault()
    }

    private func isSmallPicture(_ url: URL?) -> Bool {
        guard let url, let old = StoredPictures.read(url, maxPixelSize: Int(StudioViewModel.draftPixelSize)) else { return false }
        return max(old.width, old.height) <= StudioViewModel.oldDraftPixelSize
    }

    /// Deletes a draft of any kind; ids never repeat between them.
    private func deleteEdit(id: UUID) async {
        if await deps.atelierDrafts.contains(id: id) {
            if let draft = try? await deps.atelierDrafts.load(id: id) { releaseFiles(draft.mediaIdentifiers) }
            try? await deps.atelierDrafts.delete(id: id)
        } else if await deps.videoDrafts.contains(id: id) {
            if let draft = try? await deps.videoDrafts.load(id: id) { releaseFiles(draft.mediaIdentifiers) }
            try? await deps.videoDrafts.delete(id: id)
        } else {
            if let document = try? await deps.drafts.load(id: id) { releaseFiles([document.source.localIdentifier]) }
            try? await deps.drafts.delete(id: id)
        }
    }

    /// The user threw the edit away, and a capture that is only in AURUM goes
    /// with it. It is deleted at a later launch, unless another edit needs it.
    private func releaseFiles(_ identifiers: Set<String>) {
        for file in identifiers.compactMap(MediaFiles.url(from:)) { deps.files.release(file) }
    }

    /// Applies a saved preset to the next photo the user picks.
    public func usePreset(_ preset: Preset) {
        queuedLookID = nil
        queuedPreset = preset
        isPickerPresented = true
    }

    // MARK: Links

    /// Handles `aurum://preset/...` links. Returns false for links it does not understand.
    @discardableResult
    public func handle(url: URL) -> Bool {
        let codec = PresetLinkCodec(scheme: deps.brand.urlScheme)
        guard let preset = try? codec.preset(from: url) else {
            if url.scheme == deps.brand.urlScheme { notice = String(localized: "That link isn't a preset AURUM can open.") }
            return false
        }
        queuedLookID = nil
        queuedPreset = preset
        notice = String(localized: "“\(preset.name)” is ready. Pick a photo to use it.")
        isPickerPresented = true
        return true
    }

    // MARK: Membership

    /// Membership state changed by the paywall.
    public func membershipDidChange() {
        entitlement = deps.purchases.entitlement
    }
}
