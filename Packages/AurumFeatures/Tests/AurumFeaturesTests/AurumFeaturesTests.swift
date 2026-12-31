import XCTest
import CoreImage
@testable import AurumFeatures
import AurumCore
import AurumRender
import AurumServices

@MainActor
final class StudioViewModelTests: XCTestCase {
    static func catalog() throws -> LookCatalog {
        let root = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .deletingLastPathComponent().deletingLastPathComponent()
        return try LookCatalog.decode(from: Data(contentsOf: root.appendingPathComponent("Looks/catalog.json")))
    }

    static func card() -> CIImage {
        CIImage(color: CIColor(red: 0.7, green: 0.5, blue: 0.4)).cropped(to: CGRect(x: 0, y: 0, width: 80, height: 60))
    }

    func makeModel(isNew: Bool = true, entitlement: Entitlement = .free) throws -> (StudioViewModel, AppDependencies) {
        let deps = AppDependencies.sample(catalog: try Self.catalog(), entitlement: entitlement)
        let doc = EditDocument(source: SourceAsset(localIdentifier: "sample-0", pixelSize: PixelSize(width: 80, height: 60)))
        return (StudioViewModel(document: doc, isNew: isNew, deps: deps, entitlement: { entitlement }), deps)
    }

    func testNewPhotoOpensOnSixFramesAndKeepingOneCanBeUndone() async throws {
        let (model, _) = try makeModel()
        await model.loaded(proxy: Self.card(), startingLook: nil, preset: nil)
        XCTAssertTrue(model.isChoosingLook)
        XCTAssertNil(model.activeLook)
        let sheet = try XCTUnwrap(model.lookSheet)
        await sheet.deal().value
        XCTAssertEqual(Set(sheet.looks.map(\.id)).count, 6)
        for look in sheet.looks { XCTAssertNotNil(sheet.frame(look.id)) }
        let kept = sheet.looks[2]
        model.keepLook(kept)
        XCTAssertFalse(model.isChoosingLook)
        XCTAssertEqual(model.activeLook?.lookID, kept.id)
        XCTAssertEqual(model.selectedCollectionID, kept.collection)
        model.undo()
        XCTAssertNil(model.activeLook)
    }

    func testReopenedEditsAndQueuedLooksSkipTheSixFrames() async throws {
        let (draft, _) = try makeModel(isNew: false)
        await draft.loaded(proxy: Self.card(), startingLook: nil, preset: nil)
        XCTAssertFalse(draft.isChoosingLook)
        let (queued, deps) = try makeModel()
        await queued.loaded(proxy: Self.card(), startingLook: deps.catalog.looks[0].id, preset: nil)
        XCTAssertFalse(queued.isChoosingLook)
    }

    func testQueuedLookIsApplied() async throws {
        let (model, deps) = try makeModel()
        let chosen = try XCTUnwrap(deps.catalog.looks.last)
        await model.loaded(proxy: Self.card(), startingLook: chosen.id, preset: nil)
        XCTAssertEqual(model.activeLook?.lookID, chosen.id)
    }

    func testTappingTheActiveLookRemovesIt() async throws {
        let (model, deps) = try makeModel()
        await model.loaded(proxy: Self.card(), startingLook: deps.catalog.looks[0].id, preset: nil)
        model.selectLook(deps.catalog.looks[0].id)
        XCTAssertNil(model.activeLook)
        model.undo()
        XCTAssertEqual(model.activeLook?.lookID, deps.catalog.looks[0].id)
    }

    func testThumbnailsWaitWhileTheExportSheetIsUp() async throws {
        let (model, deps) = try makeModel()
        await model.loaded(proxy: Self.card(), startingLook: nil, preset: nil)
        let ids = deps.catalog.looks.prefix(3).map(\.id)
        func settle(until count: Int) async throws {
            for _ in 0..<100 where model.thumbnails.count < count { try await Task.sleep(nanoseconds: 50_000_000) }
        }
        model.isExportPresented = true
        ids.forEach { model.requestThumbnail(for: $0) }
        try await Task.sleep(nanoseconds: 300_000_000)
        XCTAssertTrue(model.thumbnails.isEmpty)
        model.isExportPresented = false
        try await settle(until: ids.count)
        XCTAssertEqual(Set(model.thumbnails.keys), Set(ids))
    }

    func testSwipeCyclesThroughNeighbours() async throws {
        let (model, deps) = try makeModel()
        let first = deps.catalog.looks[0]
        await model.loaded(proxy: Self.card(), startingLook: first.id, preset: nil)
        model.cycleLook(by: 1)
        XCTAssertEqual(model.activeLook?.lookID, deps.catalog.neighbour(of: first.id, offset: 1)?.id)
        model.cycleLook(by: -1)
        XCTAssertEqual(model.activeLook?.lookID, first.id)
    }

    func testSliderDragIsOneUndoStep() async throws {
        let (model, _) = try makeModel()
        await model.loaded(proxy: Self.card(), startingLook: nil, preset: nil)
        model.beginInteraction()
        for v in stride(from: 0.0, through: 0.5, by: 0.05) { model.setAdjustment(.exposure, v) }
        model.endInteraction()
        XCTAssertEqual(model.adjustment(.exposure), 0.5, accuracy: 1e-9)
        model.undo()
        XCTAssertEqual(model.adjustment(.exposure), 0)
        XCTAssertFalse(model.canUndo)
    }

    func testTextOverlayEditing() async throws {
        let (model, _) = try makeModel()
        await model.loaded(proxy: Self.card(), startingLook: nil, preset: nil)
        model.addText("Bonjour")
        model.updateSelectedText { $0.style = .glow }
        guard case .text(let text) = try XCTUnwrap(model.selectedOverlay).content else { return XCTFail("expected text") }
        XCTAssertEqual(text.text, "Bonjour")
        XCTAssertEqual(text.style, .glow)
        model.removeSelectedOverlay()
        XCTAssertTrue(model.document.overlays.isEmpty)
    }

    func testAnEmptyTextStaysOutOfTheDocument() async throws {
        let (model, _) = try makeModel()
        await model.loaded(proxy: Self.card(), startingLook: nil, preset: nil)
        model.activeTool = .text
        let before = model.document
        model.addText()
        model.updateSelectedText { $0.style = .glow }
        XCTAssertEqual(model.document, before)
        XCTAssertEqual(model.overlays.count, 1)
        XCTAssertTrue(model.makeExportModel().document.overlays.isEmpty)
        model.undo()
        XCTAssertTrue(model.overlays.isEmpty)
        XCTAssertFalse(model.canUndo)
        // The first letter brings it in; taking the last one away brings it out, and undo back.
        model.addText()
        model.updateSelectedText { $0.text = "M" }
        XCTAssertEqual(model.document.overlays.count, 1)
        XCTAssertNil(model.pendingText)
        model.updateSelectedText { $0.text = "" }
        XCTAssertTrue(model.document.overlays.isEmpty)
        XCTAssertNotNil(model.selectedOverlay)
        model.undo()
        XCTAssertEqual(model.document.overlays.count, 1)
        // Another tool leaves nothing behind.
        model.selectedOverlayID = nil
        model.addText()
        model.activeTool = .adjust
        XCTAssertEqual(model.overlays.count, 1)
        XCTAssertNil(model.selectedOverlayID)
    }

    func testRetouchCountsOnlyWhereThereIsAFace() async throws {
        let (model, deps) = try makeModel()
        await model.loaded(proxy: Self.card(), startingLook: nil, preset: nil)
        model.applyNaturalRetouch()
        model.openExport()
        for _ in 0..<100 where !model.isExportPresented { try await Task.sleep(nanoseconds: 50_000_000) }
        XCTAssertEqual(model.hasFace, false)
        XCTAssertTrue(model.makeExportModel().premiumItems.isEmpty)
        let (portrait, others) = try makeModel()
        await others.engine.faceCache.store([FaceGeometry(bounds: NormalizedRect(x: 0.3, y: 0.3, width: 0.3, height: 0.3), regions: [:])], for: portrait.document.source.localIdentifier)
        await portrait.loaded(proxy: Self.card(), startingLook: nil, preset: nil)
        portrait.applyNaturalRetouch()
        portrait.openExport()
        for _ in 0..<100 where !portrait.isExportPresented { try await Task.sleep(nanoseconds: 50_000_000) }
        XCTAssertTrue(portrait.makeExportModel().premiumItems.contains(.retouch))
        _ = deps
    }

    func testCropAspectKeepsRotation() async throws {
        let (model, _) = try makeModel()
        await model.loaded(proxy: Self.card(), startingLook: nil, preset: nil)
        model.rotateQuarterTurn()
        model.setAspect(.square)
        XCTAssertEqual(model.document.crop.quarterTurns, 1)
        XCTAssertEqual(model.document.crop.aspect, .square)
    }

    func testDraggingTheCropFrameIsOneUndoStep() async throws {
        let (model, _) = try makeModel()
        await model.loaded(proxy: Self.card(), startingLook: nil, preset: nil)
        model.setAspect(.free)
        let before = model.document.crop
        model.beginInteraction()
        for i in 1...5 {
            let d = Double(i) * 0.04
            model.setCropFrame(CropFrame.resized(.full, handle: .topLeft, dx: d, dy: d, lock: nil, shownRatio: 1))
        }
        model.endInteraction()
        XCTAssertEqual(model.document.crop.rect.x, 0.2, accuracy: 1e-9)
        XCTAssertEqual(model.document.crop.rect.width, 0.8, accuracy: 1e-9)
        model.undo()
        XCTAssertEqual(model.document.crop, before)
    }

    func testUntouchedNewPhotoIsNotSavedAsDraft() async throws {
        let (model, deps) = try makeModel()
        await model.loaded(proxy: Self.card(), startingLook: nil, preset: nil)
        await model.saveDraft()
        let empty = await deps.drafts.list()
        XCTAssertTrue(empty.isEmpty)
        model.setAdjustment(.contrast, 0.2)
        await model.saveDraft()
        let saved = await deps.drafts.list()
        XCTAssertEqual(saved.count, 1)
    }

    /// Waits for what `keep` started, as nothing in the app does until the Studio closes.
    private func eventually(_ condition: () async -> Bool, line: UInt = #line) async throws {
        for _ in 0..<100 {
            if await condition() { return }
            try await Task.sleep(nanoseconds: 20_000_000)
        }
        XCTFail("never happened", line: line)
    }

    func testEveryChangeIsKeptWithoutClosing() async throws {
        let (model, deps) = try makeModel()
        await model.loaded(proxy: Self.card(), startingLook: nil, preset: nil)
        let id = model.document.id
        model.setAdjustment(.contrast, 0.2)
        try await eventually { (try? await deps.drafts.load(id: id))?.adjustments.contrast == 0.2 }
        // A dial still held is written once it rests.
        model.beginInteraction()
        model.setAdjustment(.contrast, 0.4)
        try await eventually { (try? await deps.drafts.load(id: id))?.adjustments.contrast == 0.4 }
        model.endInteraction()
        model.undo()
        try await eventually { (try? await deps.drafts.load(id: id))?.adjustments.contrast == 0.2 }
        // Undone altogether: no empty draft stays behind.
        model.undo()
        try await eventually { await deps.drafts.list().isEmpty }
    }

    func testADraftOnlyLookedAtKeepsItsDate() async throws {
        let (model, deps) = try makeModel(isNew: false)
        var draft = model.document
        draft.modifiedAt = Date(timeIntervalSince1970: 1_700_000_000)
        try await deps.drafts.save(draft, thumbnailJPEG: nil, modifiedAt: draft.modifiedAt)
        let opened = StudioViewModel(document: draft, isNew: false, deps: deps, entitlement: { .free })
        await opened.loaded(proxy: Self.card(), startingLook: nil, preset: nil)
        await opened.saveDraft()
        let looked = await deps.drafts.list()
        XCTAssertEqual(looked.first?.modifiedAt, draft.modifiedAt)
        opened.setAdjustment(.contrast, 0.2)
        await opened.saveDraft()
        let changed = await deps.drafts.list()
        XCTAssertNotEqual(changed.first?.modifiedAt, draft.modifiedAt)
        opened.undo()
        await opened.saveDraft()
        let undone = await deps.drafts.list()
        XCTAssertEqual(undone.first?.modifiedAt, draft.modifiedAt)
    }
}

@MainActor
final class ExportViewModelTests: XCTestCase {
    func document(with lookID: String) -> EditDocument {
        var doc = EditDocument(source: SourceAsset(localIdentifier: "sample-0", pixelSize: PixelSize(width: 80, height: 60)))
        doc.applyLook(lookID)
        return doc
    }

    func testFreeExportIsWatermarkedAndCapped() {
        let options = ExportViewModel.options(for: .allowed(watermark: true, maxPixelSize: 2048), format: .jpeg, watermarkText: "AURUM")
        XCTAssertEqual(options?.watermark, "AURUM")
        XCTAssertEqual(options?.maxPixelSize, 2048)
        XCTAssertNil(ExportViewModel.options(for: .requiresMembership([]), format: .jpeg, watermarkText: "AURUM"))
    }

    func testMemberLookAsksForMembershipOrExportWithout() throws {
        let catalog = try StudioViewModelTests.catalog()
        let member = try XCTUnwrap(catalog.looks.first { $0.tier == .member })
        let deps = AppDependencies.sample(catalog: catalog)
        let model = ExportViewModel(document: document(with: member.id), deps: deps, entitlement: .free)
        guard case .requiresMembership(let items) = model.decision else { return XCTFail("expected paywall") }
        XCTAssertEqual(items, [.look(id: member.id, name: member.name)])
        model.chooseFreeVersion()
        XCTAssertEqual(model.version, .closestFree)
        XCTAssertEqual(model.document.lookApplications.last?.lookID, model.alternative?.look.id)
        XCTAssertEqual(model.decision, .allowed(watermark: true, maxPixelSize: ExportGate.freeMaxPixelSize))
        model.membershipChanged(to: .member)
        XCTAssertEqual(model.decision, .allowed(watermark: false, maxPixelSize: nil))
    }

    func testMissingBackgroundStopsThePrint() async throws {
        let catalog = try StudioViewModelTests.catalog()
        let deps = AppDependencies.sample(catalog: catalog)
        let free = try XCTUnwrap(catalog.looks.first { $0.tier == .free })
        var doc = document(with: free.id)
        doc.addTouch(PhotoTouch(.background, background: PhotoTouch.photoBackground, photo: "gone"))
        let touching = PhotoTouching(photoID: doc.source.localIdentifier) { _, _ in throw PhotoLibraryError.notFound }
        let model = ExportViewModel(document: doc, deps: deps, entitlement: .free, touching: touching)
        await model.loadProof()
        XCTAssertNotNil(model.proof)
        await model.export(toPhotos: true)
        XCTAssertEqual(model.phase, .failed(String(localized: "The background photo is no longer available. Choose another one.")))
        XCTAssertEqual((deps.photos as? SamplePhotoLibrary)?.saved.count, 0)
    }

    func testSaveToPhotosWritesData() async throws {
        let catalog = try StudioViewModelTests.catalog()
        let deps = AppDependencies.sample(catalog: catalog)
        let free = try XCTUnwrap(catalog.looks.first { $0.tier == .free })
        let model = ExportViewModel(document: document(with: free.id), deps: deps, entitlement: .free)
        await model.export(toPhotos: true)
        XCTAssertEqual(model.phase, .saved)
        XCTAssertEqual((deps.photos as? SamplePhotoLibrary)?.saved.count, 1)
        XCTAssertNotNil(model.savedPicture)
    }

    func testAFinishIsSavedAndRememberedAndGoesOnThroughTheRoll() async throws {
        let catalog = try StudioViewModelTests.catalog()
        let deps = AppDependencies.sample(catalog: catalog)
        let free = try XCTUnwrap(catalog.looks.first { $0.tier == .free })
        let model = ExportViewModel(document: document(with: free.id), deps: deps, entitlement: .free)
        XCTAssertEqual(model.finish, .plain)
        XCTAssertFalse(model.hasDate)
        model.finish = .instant
        model.hasDate = true
        await model.export(toPhotos: true)
        XCTAssertEqual(model.phase, .saved)
        XCTAssertEqual(model.day, CalendarDay(year: 2024, month: 7, day: 19))
        let window = try XCTUnwrap(model.savedWindow)
        XCTAssertLessThan(window.height, 0.9)
        let roll = try XCTUnwrap(model.roll)
        await roll.load()
        roll.toggle(try XCTUnwrap(roll.frames.first).id)
        await roll.print()
        XCTAssertNotNil(roll.latest?.window)
        let prints = await deps.prints.list()
        XCTAssertEqual(prints.count, 2)
        XCTAssertTrue(prints.allSatisfy { $0.record.window != nil })
        let next = ExportViewModel(document: document(with: free.id), deps: deps, entitlement: .free)
        XCTAssertEqual(next.finish, .instant)
        XCTAssertTrue(next.hasDate)
    }

    func testAPlainPhotoHasNoFrameAndADateIsNeverMadeUp() async throws {
        let catalog = try StudioViewModelTests.catalog()
        let deps = AppDependencies.sample(catalog: catalog)
        (deps.photos as? SamplePhotoLibrary)?.day = nil
        let bare = EditDocument(source: SourceAsset(localIdentifier: "sample-0", pixelSize: PixelSize(width: 80, height: 60)))
        let model = ExportViewModel(document: bare, deps: deps, entitlement: .free)
        model.hasDate = true
        await model.export(toPhotos: true)
        XCTAssertEqual(model.phase, .saved)
        XCTAssertNil(model.day)
        XCTAssertNil(model.savedWindow)
        XCTAssertNil(model.roll, "Nothing carries over")
    }

    func testRollPrintsAtMostThreeFramesForFree() async throws {
        let catalog = try StudioViewModelTests.catalog()
        let deps = AppDependencies.sample(catalog: catalog)
        let free = try XCTUnwrap(catalog.looks.first { $0.tier == .free })
        let model = ExportViewModel(document: document(with: free.id), deps: deps, entitlement: .free)
        await model.export(toPhotos: true)
        let roll = try XCTUnwrap(model.roll)
        await roll.load()
        XCTAssertEqual(roll.count(.chosen), 0, "Photos from another day are offered, not chosen")
        for frame in roll.frames.prefix(5) { roll.toggle(frame.id) }
        XCTAssertEqual(roll.count(.chosen), 3)
        await roll.print()
        XCTAssertEqual(roll.count(.printed), 3)
        XCTAssertEqual((deps.photos as? SamplePhotoLibrary)?.saved.count, 4)
        let prints = await deps.prints.list()
        XCTAssertEqual(Set(prints.compactMap(\.record.rollID)).count, 1)
    }
}

/// The store can't be reached the first time it is asked for plans.
@MainActor
private final class UnreachableOncePurchases: PurchaseService {
    private let store = MockPurchaseService()
    private var wasAsked = false
    var entitlement: Entitlement { store.entitlement }
    var trial: TrialState { store.trial }
    var onEntitlementChange: ((Entitlement) -> Void)?

    func start() async {}
    func refresh() async {}
    func restore() async throws { throw URLError(.notConnectedToInternet) }
    func purchase(planID: String) async throws -> PurchaseOutcome { try await store.purchase(planID: planID) }
    func plans() async throws -> [MembershipPlan] {
        guard wasAsked else {
            wasAsked = true
            throw URLError(.notConnectedToInternet)
        }
        return try await store.plans()
    }
}

@MainActor
final class PaywallViewModelTests: XCTestCase {
    func testHighlightedPlanIsPreselectedAndTermsAreExplicit() async {
        let model = PaywallViewModel(purchases: MockPurchaseService(), analytics: RecordingAnalytics(), config: .defaults, trigger: "test")
        await model.load()
        XCTAssertEqual(model.selectedPlan?.period, .yearly)
        XCTAssertEqual(model.billedPrice, "$39.99 / year")
        XCTAssertTrue(model.firstPaymentLine.hasPrefix("First 7 days free. First payment on "))
        XCTAssertEqual(model.renewalLine, "Renews every year. Cancel anytime in Settings.")
    }

    func testStoreOutOfReachCanBeAskedAgain() async {
        let purchases = UnreachableOncePurchases()
        let model = PaywallViewModel(purchases: purchases, analytics: RecordingAnalytics(), config: .defaults, trigger: "test")
        XCTAssertFalse(model.hasNothingToSell, "Nothing is known while loading")
        await model.load()
        XCTAssertTrue(model.hasNothingToSell)
        await model.restore()
        XCTAssertTrue(model.hasNothingToSell, "Restoring does not take the button away")
        await model.load()
        XCTAssertFalse(model.hasNothingToSell)
        XCTAssertEqual(model.state, .ready)
        XCTAssertEqual(model.selectedPlan?.period, .yearly)
    }

    func testPurchaseCompletes() async {
        let purchases = MockPurchaseService()
        let analytics = RecordingAnalytics()
        let reminder = SilentTrialReminder()
        let model = PaywallViewModel(purchases: purchases, analytics: analytics, config: .defaults, trigger: "test", reminder: reminder)
        await model.load()
        await model.purchase()
        XCTAssertEqual(model.state, .purchased)
        XCTAssertEqual(purchases.entitlement, .member)
        XCTAssertEqual(analytics.events.last, .purchaseCompleted(planID: "yearly"))
        let asked = await reminder.asked
        let last = await reminder.last
        XCTAssertTrue(asked)
        XCTAssertEqual(last, purchases.trial)
    }
}
