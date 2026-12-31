import CoreImage
import XCTest
@testable import AurumFeatures
import AurumCore
import AurumServices

/// Collage, carousel and 3D Motion are kept as they are made. `launch` on the
/// same folder stands for the app starting again.
@MainActor
final class AtelierDraftFlowTests: XCTestCase {
    private func newFolder() -> URL {
        FileManager.default.temporaryDirectory.appendingPathComponent("aurum-test-\(UUID().uuidString)")
    }

    private func launch(_ folder: URL) async throws -> AppModel {
        let app = AppModel(deps: AppDependencies.sample(catalog: try StudioViewModelTests.catalog(), directory: folder))
        await app.start()
        return app
    }

    private func picked(_ ids: String...) -> [PickedMedia] {
        ids.map { PickedMedia(id: $0, kind: .photo, pixelSize: PixelSize(width: 1600, height: 2000)) }
    }

    private func wait(until condition: () -> Bool) async throws {
        for _ in 0..<250 where !condition() { try await Task.sleep(nanoseconds: 20_000_000) }
        XCTAssertTrue(condition())
    }

    private func collage(_ app: AppModel) throws -> CollageViewModel {
        guard case .collage(let model)? = app.flow else { throw CocoaError(.featureUnsupported) }
        return model
    }

    private func file(_ id: UUID, in folder: URL) -> URL {
        folder.appendingPathComponent("AtelierDrafts/\(id.uuidString).json")
    }

    func testAClosedCollageReopensAsItWasLeft() async throws {
        let folder = newFolder()
        let app = try await launch(folder)
        app.openCollage()
        let model = try collage(app)
        model.setLayout(try XCTUnwrap(CollageLayout.layout(id: "collage.quartet")))
        model.add(picked("sample-1", "sample-2", "sample-3"))
        model.beginAdjusting(cell: 1)
        model.adjust(cell: 1, translation: CGSize(width: 9, height: -4), magnification: 1.7, cellSize: CGSize(width: 100, height: 100))
        model.endAdjusting()
        model.tap(cell: 0)
        model.tap(cell: 2)
        model.spacing = 0.03
        model.cornerRadius = 0.05
        model.setBackground(CollageViewModel.backgrounds[1])
        let left = model.project
        app.closeFlow()
        XCTAssertNil(app.flow)
        try await wait { app.unfinished.first?.thumbnailURL != nil && app.unfinished.first?.isPictureBehind == false }
        XCTAssertEqual(app.unfinished.map(\.kind), [.collage])

        let later = try await launch(folder)
        let work = try XCTUnwrap(later.unfinished.first)
        later.open(work)
        try await wait { later.flow != nil }
        XCTAssertEqual(try collage(later).project, left)
        XCTAssertEqual(try collage(later).phase, .editing)
    }

    func testAKilledAppLosesNothing() async throws {
        let folder = newFolder()
        let app = try await launch(folder)
        app.openCarousel()
        guard case .carousel(let carousel)? = app.flow else { return XCTFail("no carousel") }
        await carousel.setPhoto(picked("sample-4"))
        carousel.setCount(5)
        carousel.setAspect(.square)
        carousel.slide(to: 0.8)
        // The finger is still down: written once it rests.
        try await Task.sleep(nanoseconds: 900_000_000)
        await carousel.keeper.isWritten()

        let second = try await launch(folder)
        XCTAssertEqual(second.unfinished.map(\.kind), [.carousel])
        second.openDepthMotion()
        guard case .depthMotion(let depth)? = second.flow else { return XCTFail("no 3D move") }
        await depth.setPhoto(picked("sample-5"))
        depth.choosePreset(.orbit)
        depth.turnIntensity(0.35)
        depth.endTurning()
        await depth.keeper.isWritten()

        let third = try await launch(folder)
        XCTAssertEqual(Set(third.unfinished.map(\.id)), [carousel.id, depth.id])
        await third.openAtelierDraft(id: carousel.id)
        guard case .carousel(let again)? = third.flow else { return XCTFail("no carousel") }
        XCTAssertEqual([again.photo?.id, "\(again.count)", again.aspect.rawValue, "\(again.position)"], ["sample-4", "5", AspectPreset.square.rawValue, "0.8"])
        try await wait { again.canExport }
        third.closeFlow()
        await third.openAtelierDraft(id: depth.id)
        guard case .depthMotion(let move)? = third.flow else { return XCTFail("no 3D move") }
        XCTAssertEqual(move.photo?.id, "sample-5")
        XCTAssertEqual(move.preset, .orbit)
        XCTAssertEqual(move.intensity, 0.35)
    }

    func testADraftOnlyLookedAtIsLeftAlone() async throws {
        let folder = newFolder()
        let app = try await launch(folder)
        app.openCollage()
        let model = try collage(app)
        model.add(picked("sample-1"))
        app.closeFlow()
        try await wait { app.unfinished.first?.isPictureBehind == false }
        let before = try FileManager.default.attributesOfItem(atPath: file(model.id, in: folder).path)[.modificationDate] as? Date
        let bytes = try Data(contentsOf: file(model.id, in: folder))

        await app.openAtelierDraft(id: model.id)
        let again = try collage(app)
        again.tap(cell: 0)
        app.closeFlow()
        await again.keeper.isWritten()
        XCTAssertEqual(try FileManager.default.attributesOfItem(atPath: file(model.id, in: folder).path)[.modificationDate] as? Date, before)
        XCTAssertEqual(try Data(contentsOf: file(model.id, in: folder)), bytes)
    }

    func testNothingIsKeptWithoutAPhoto() async throws {
        let folder = newFolder()
        let app = try await launch(folder)
        app.openCollage()
        app.closeFlow()
        app.openCollage()
        let model = try collage(app)
        model.add(picked("sample-1"))
        model.clear(cell: 0)
        app.closeFlow()
        await model.keeper.isWritten()
        let later = try await launch(folder)
        XCTAssertTrue(later.atelierDrafts.isEmpty)
    }

    func testAPrintFinishesTheWorkUntilItIsChanged() async throws {
        let folder = newFolder()
        let app = try await launch(folder)
        app.openCollage()
        let model = try collage(app)
        model.setLayout(try XCTUnwrap(CollageLayout.library.first { $0.tier == .free }))
        model.add(picked("sample-1", "sample-2"))
        await model.export()
        XCTAssertEqual(model.phase, .saved)
        app.closeFlow()
        try await wait { app.prints.count == 1 && !app.atelierDrafts.isEmpty }
        XCTAssertEqual(app.prints.first?.record.documentID, model.id)
        XCTAssertTrue(app.unfinished.isEmpty)

        try await Task.sleep(nanoseconds: 1_100_000_000)
        app.editPrint(try XCTUnwrap(app.prints.first))
        try await wait { app.flow != nil }
        try collage(app).setBackground(CollageViewModel.backgrounds[1])
        app.closeFlow()
        try await wait { app.unfinished.map(\.id) == [model.id] }
    }

    func testOnlyAnOccupiedCellNeedsAReadablePhoto() async throws {
        let folder = newFolder()
        let app = try await launch(folder)
        app.openCollage()
        let model = try collage(app)
        let gone = MediaFiles.identifier(for: folder.appendingPathComponent("Captures/gone.jpg"))
        model.add(picked("sample-1", gone))
        await model.export()
        let number = 2
        XCTAssertEqual(model.phase, .failed(String(localized: "Photo \(number) couldn't be opened. Replace it or remove it.")))
        XCTAssertEqual((model.deps.photos as? SamplePhotoLibrary)?.saved.count, 0)
        model.clear(cell: 1)
        await model.export()
        XCTAssertEqual(model.phase, .saved)
        XCTAssertEqual((model.deps.photos as? SamplePhotoLibrary)?.saved.count, 1)
    }

    func testACollageNeedsConsentAndASavedCopyWhenAPhotoIsGone() async throws {
        let folder = newFolder()
        let app = try await launch(folder)
        let gone = MediaFiles.identifier(for: folder.appendingPathComponent("Captures/gone.jpg"))
        app.openCollage()
        let model = try collage(app)
        model.add(picked("sample-1", gone))
        app.closeFlow()
        await model.keeper.isWritten()
        let before = try Data(contentsOf: file(model.id, in: folder))
        await app.openAtelierDraft(id: model.id)
        XCTAssertNil(app.flow)
        XCTAssertEqual(app.recovery?.missingCount, 1)
        app.recovery = nil
        let afterCancel = await app.deps.atelierDrafts.list()
        XCTAssertEqual(afterCancel.map(\.id), [model.id])
        await app.openAtelierDraft(id: model.id)
        let prompt = try XCTUnwrap(app.recovery)
        await app.acceptRecovery(prompt)
        let again = try collage(app)
        XCTAssertNotEqual(again.id, model.id)
        XCTAssertEqual(again.project.cells.compactMap { $0?.source.localIdentifier }, ["sample-1"])
        XCTAssertEqual(again.phase, .editing)
        let saved = try await app.deps.atelierDrafts.load(id: again.id)
        XCTAssertEqual(saved.work, .collage(again.project))
        await again.export()
        XCTAssertEqual(again.phase, .saved)
        app.closeFlow()
        await app.refreshVault()
        XCTAssertEqual(app.prints.first?.record.documentID, again.id)
        XCTAssertEqual(try Data(contentsOf: file(model.id, in: folder)), before)

        app.openCarousel()
        guard case .carousel(let carousel)? = app.flow else { return XCTFail("no carousel") }
        await carousel.setPhoto(picked(gone))
        app.closeFlow()
        await carousel.keeper.isWritten()
        await app.openAtelierDraft(id: carousel.id)
        XCTAssertNil(app.flow)
        XCTAssertEqual(app.recovery?.id, carousel.id)
        XCTAssertNil(app.recovery?.openCopy)
        let kept = await app.deps.atelierDrafts.contains(id: carousel.id)
        XCTAssertTrue(kept)
    }

    func testDeletingHidesThenDeletesAndLetsGoOfItsFiles() async throws {
        let folder = newFolder()
        let app = try await launch(folder)
        let copy = folder.appendingPathComponent("Picked/copy.jpg")
        try FileManager.default.createDirectory(at: copy.deletingLastPathComponent(), withIntermediateDirectories: true)
        try Data([1]).write(to: copy)
        app.openCollage()
        let model = try collage(app)
        model.add(picked(MediaFiles.identifier(for: copy)))
        app.closeFlow()
        await model.keeper.isWritten()

        // A copy that a collage uses stays when the app starts again.
        let later = try await launch(folder)
        XCTAssertTrue(FileManager.default.fileExists(atPath: copy.path))
        XCTAssertEqual(later.atelierDrafts.count, 1)
        later.removeDraft(id: model.id)
        XCTAssertTrue(later.atelierDrafts.isEmpty)
        await later.undoRemoving()
        XCTAssertEqual(later.atelierDrafts.count, 1)
        later.removeDraft(id: model.id)
        await later.finishRemoving()
        XCTAssertFalse(FileManager.default.fileExists(atPath: file(model.id, in: folder).path))

        let last = try await launch(folder)
        XCTAssertTrue(last.atelierDrafts.isEmpty)
        XCTAssertFalse(FileManager.default.fileExists(atPath: copy.path))
    }
}
