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

    public init(catalog: LookCatalog, brand: Brand, engine: RenderEngine, photos: PhotoLibraryService, drafts: DraftStore, presets: PresetStore, purchases: PurchaseService, analytics: Analytics, remoteConfig: RemoteConfig, preferences: Preferences, content: ContentLibrary = ContentLibrary.load(from: .main), drops: DropsStore? = nil, prints: PrintStore = PrintStore(directory: PrintStore.defaultDirectory()), reminder: TrialReminding = TrialReminder(), videoDrafts: VideoDraftStore = VideoDraftStore(directory: VideoDraftStore.defaultDirectory())) {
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
            videoDrafts: VideoDraftStore(directory: directory.appendingPathComponent("VideoDrafts"))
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
    case autoStudio
    case depthMotion
    case collage
    case carousel

    public var id: String {
        switch self {
        case .video(let model): return "video-\(model.id.uuidString)"
        case .templates: return "templates"
        case .camera: return "camera"
        case .mediaPicker: return "mediaPicker"
        case .autoStudio: return "autoStudio"
        case .depthMotion: return "depthMotion"
        case .collage: return "collage"
        case .carousel: return "carousel"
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

    public init(deps: AppDependencies) {
        self.deps = deps
        self.hasCompletedOnboarding = deps.preferences.hasCompletedOnboarding
        self.entitlement = deps.purchases.entitlement
        self.seenMonth = deps.preferences.seenMonthlySheet
    }

    public var catalog: LookCatalog { deps.catalog }

    /// Looks rendered over the bundled photos, for the Salon and onboarding.
    private(set) lazy var gallery = SampleGallery(catalog: deps.catalog)

    /// Called once at launch.
    public func start() async {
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
        await refreshVault()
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

    /// Opens a photo just taken with the camera, wearing the look it was shot with.
    public func openCapturedPhoto(_ item: LibraryPhoto, lookID: String?) {
        flow = nil
        let document = EditDocument(source: SourceAsset(localIdentifier: item.id, pixelSize: item.pixelSize))
        let model = makeStudio(document: document, isNew: true)
        studio = model
        deps.analytics.track(.photoImported(source: "camera"))
        Task { await model.load(startingLook: lookID, preset: nil) }
    }

    /// Opens an image dropped onto the app. Like a camera capture, it is
    /// added to Photos first, so the Studio edits a photo in the library.
    public func importDroppedImage(_ data: Data, fileExtension: String) async {
        guard studio == nil else { return }
        do {
            try await deps.photos.save(data, fileExtension: fileExtension)
        } catch {
            notice = String(localized: "AURUM needs permission to add photos. You can allow it in Settings.")
            return
        }
        if deps.photos.access() == .notDetermined {
            _ = await deps.photos.requestAccess()
        }
        guard let item = await deps.photos.recentPhotos(limit: 1).first else {
            notice = String(localized: "Saved to Photos")
            return
        }
        flow = nil
        let document = EditDocument(source: SourceAsset(localIdentifier: item.id, pixelSize: item.pixelSize))
        let model = makeStudio(document: document, isNew: true)
        studio = model
        deps.analytics.track(.photoImported(source: "drop"))
        Task { await model.load(startingLook: nil, preset: nil) }
    }

    func makeStudio(document: EditDocument, isNew: Bool) -> StudioViewModel {
        StudioViewModel(document: document, isNew: isNew, deps: deps, entitlement: { [weak self] in self?.entitlement ?? .free })
    }

    /// The "+" button and the Salon's call to action.
    public func startCreating(withLook lookID: String? = nil) {
        if let lookID { queuedLookID = lookID }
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
        flow = nil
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

    /// Reopens a video as it was left. Clips whose photo or video is gone from
    /// the library are left out, and the user is told.
    func openVideoDraft(id: UUID) async {
        guard let draft = try? await deps.videoDrafts.load(id: id) else {
            notice = String(localized: "This draft could not be opened.")
            return
        }
        let media = LibraryMediaSource(photos: deps.photos, content: deps.content)
        var missing: Set<String> = []
        for identifier in draft.mediaIdentifiers where await !media.contains(identifier) { missing.insert(identifier) }
        let readable = draft.without(missing)
        guard !readable.project.clips.isEmpty else {
            notice = String(localized: "This draft could not be opened.")
            return
        }
        if !missing.isEmpty { notice = String(localized: "Some photos or clips are no longer on this phone. The rest of the video is here.") }
        flow = .video(VideoEditorViewModel(draft: readable, deps: deps, entitlement: { [weak self] in self?.entitlement ?? .free }))
    }

    public func closeFlow() {
        flow = nil
    }

    // MARK: Auto Studio, 3D Motion, collage and carousel

    public func openAutoStudio() {
        flow = .autoStudio
        deps.analytics.track(.toolOpened(tool: "autoStudio"))
    }

    public func openDepthMotion() {
        flow = .depthMotion
        deps.analytics.track(.toolOpened(tool: "depthMotion"))
    }

    public func openCollage() {
        flow = .collage
        deps.analytics.track(.toolOpened(tool: "collage"))
    }

    public func openCarousel() {
        flow = .carousel
        deps.analytics.track(.toolOpened(tool: "carousel"))
    }

    /// Opens a photo AURUM just made (an Auto Studio result) in the Studio, replacing the current flow.
    public func openGeneratedPhoto(_ item: LibraryPhoto, source: String) {
        flow = nil
        let document = EditDocument(source: SourceAsset(localIdentifier: item.id, pixelSize: item.pixelSize))
        studio = makeStudio(document: document, isNew: false)
        deps.analytics.track(.photoImported(source: source))
        if let model = studio { Task { await model.load(startingLook: nil, preset: nil) } }
    }

    // MARK: Vault

    public func refreshVault() async {
        drafts = await deps.drafts.list()
        videoDrafts = await deps.videoDrafts.list()
        presets = await deps.presets.all()
        prints = await deps.prints.list()
    }

    /// Drafts that were changed since they were last printed, newest first.
    public var unfinished: [UnfinishedWork] {
        let videos = videoDrafts.map { draft in
            UnfinishedWork(draft, title: templateName(draft.templateID) ?? draft.lookID.flatMap { catalog.look(id: $0)?.name })
        }
        return UnfinishedWork.list(drafts: drafts, videos: videos, prints: prints)
    }

    private func templateName(_ id: String?) -> String? {
        guard let id, let template = deps.content.templates.first(where: { $0.id == id }) else { return nil }
        return Localized.dynamic(template.name)
    }

    /// Takes up something unfinished exactly where it was left.
    public func open(_ work: UnfinishedWork) {
        Task { if work.isVideo { await openVideoDraft(id: work.id) } else { await openDraft(id: work.id) } }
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
        let isVideo = print.record.kind == PrintRecord.video
        Task { if isVideo { await openVideoDraft(id: id) } else { await openDraft(id: id) } }
    }

    /// Takes a print out of the Vault; the photo in the library stays. Its
    /// edit goes too when nothing else needs it, or it would come back as
    /// unfinished work.
    public func removePrint(_ print: PrintSummary) async {
        openPrint = nil
        if let edit = print.record.documentID,
           !prints.contains(where: { $0.id != print.id && $0.record.documentID == edit }),
           !unfinished.contains(where: { $0.id == edit }) {
            await deleteEdit(id: edit)
        }
        await deletePrint(id: print.id)
        notice = print.record.kind == PrintRecord.video
            ? String(localized: "Removed from the Vault. The video stays in your library.")
            : String(localized: "Removed from the Vault. The photo stays in your library.")
    }

    public func showMonth(_ month: MonthStamp) {
        openMonth = month
        if seenMonth.map({ month > $0 }) ?? true {
            seenMonth = month
            deps.preferences.seenMonthlySheet = month
        }
    }

    public func closeMonth() { openMonth = nil }

    /// Drafts saved by earlier versions have a picture made for a small tile.
    /// This renders it again, once, when it is about to be shown large. It
    /// stays as it is when the photo can no longer be read.
    func sharpenDraft(id: UUID) async {
        guard !sharpened.contains(id),
              let draft = drafts.first(where: { $0.id == id }), let url = draft.thumbnailURL,
              let old = StoredPictures.read(url, maxPixelSize: Int(StudioViewModel.draftPixelSize)),
              max(old.width, old.height) <= StudioViewModel.oldDraftPixelSize,
              let document = try? await deps.drafts.load(id: id),
              let source = try? await deps.photos.image(for: document.source.localIdentifier, maxPixelSize: StudioViewModel.draftPixelSize),
              let picture = await deps.engine.renderPreview(document, proxy: source),
              // The user may have reopened or deleted the draft meanwhile.
              studio == nil, drafts.contains(where: { $0.id == id && $0.modifiedAt == draft.modifiedAt }),
              let jpeg = StudioViewModel.jpegThumbnail(of: picture) else { return }
        try? await deps.drafts.save(document, thumbnailJPEG: jpeg, modifiedAt: draft.modifiedAt)
        sharpened.insert(id)
    }

    public func deleteDraft(id: UUID) async {
        await deleteEdit(id: id)
        await refreshVault()
    }

    /// Deletes a photo or video draft; ids never repeat between the two.
    private func deleteEdit(id: UUID) async {
        if await deps.videoDrafts.contains(id: id) {
            try? await deps.videoDrafts.delete(id: id)
        } else {
            try? await deps.drafts.delete(id: id)
        }
    }

    public func deletePreset(id: UUID) async {
        try? await deps.presets.remove(id: id)
        await refreshVault()
    }

    /// Removes a print from the list. The photo in the library stays.
    public func deletePrint(id: UUID) async {
        try? await deps.prints.delete(id: id)
        await refreshVault()
    }

    /// Applies a saved preset to the next photo the user picks.
    public func usePreset(_ preset: Preset) {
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
