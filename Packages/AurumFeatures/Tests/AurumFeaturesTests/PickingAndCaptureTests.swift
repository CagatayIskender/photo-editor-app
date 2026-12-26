import AVFoundation
import CoreImage
import UIKit
import XCTest
@testable import AurumFeatures
import AurumCore
import AurumServices

@MainActor
final class PickingAndCaptureTests: XCTestCase {
    private func makeApp(refusesSaves: Bool = false, folder: URL? = nil) throws -> AppModel {
        let folder = folder ?? newFolder()
        let deps = AppDependencies.sample(catalog: try StudioViewModelTests.catalog(), directory: folder)
        (deps.photos as? SamplePhotoLibrary)?.refusesSaves = refusesSaves
        return AppModel(deps: deps)
    }

    private func newFolder() -> URL {
        FileManager.default.temporaryDirectory.appendingPathComponent("aurum-test-\(UUID().uuidString)")
    }

    private func photo() throws -> Data {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(size: CGSize(width: 80, height: 60), format: format).image { _ in }
        return try XCTUnwrap(image.jpegData(compressionQuality: 0.9))
    }

    private func wait(until condition: () -> Bool) async throws {
        for _ in 0..<200 where !condition() { try await Task.sleep(nanoseconds: 20_000_000) }
        XCTAssertTrue(condition())
    }

    // MARK: Captures

    func testACaptureOpensAndIsAddedToPhotos() async throws {
        let app = try makeApp()
        let library = try XCTUnwrap(app.deps.photos as? SamplePhotoLibrary)
        app.flow = .camera
        let look = app.catalog.looks[0].id
        let data = try photo()
        let isKept = await app.openNewPhoto(data, fileExtension: "jpg", lookID: look, source: "camera")
        XCTAssertTrue(isKept)
        XCTAssertNil(app.flow)
        let studio = try XCTUnwrap(app.studio)
        XCTAssertEqual(studio.document.source.pixelSize, PixelSize(width: 80, height: 60))
        try await wait { library.saved.count == 1 && !studio.isLoading }
        XCTAssertEqual(library.saved, [data])
        XCTAssertEqual(studio.activeLook?.lookID, look)
        XCTAssertNil(app.notice)
    }

    func testACaptureThatCannotBeSavedStaysInTheVaultAndReopens() async throws {
        let folder = newFolder()
        let app = try makeApp(refusesSaves: true, folder: folder)
        await app.openNewPhoto(try photo(), fileExtension: "jpg", lookID: nil, source: "camera")
        XCTAssertNotNil(app.studio)
        try await wait { app.notice != nil }
        await app.studio?.saveDraft()
        app.closeStudio()
        try await wait { app.drafts.count == 1 }

        // The next two launches, still without permission.
        for _ in 0..<2 {
            let later = try makeApp(refusesSaves: true, folder: folder)
            await later.start()
            XCTAssertEqual(later.drafts.count, 1)
            XCTAssertEqual(later.deps.files.all().count, 1)
            await later.openDraft(id: try XCTUnwrap(later.drafts.first).id)
            let studio = try XCTUnwrap(later.studio)
            XCTAssertFalse(studio.loadFailed)
        }
    }

    func testACaptureLeftBehindByACrashIsPutInTheVault() async throws {
        let folder = newFolder()
        _ = try await MediaFiles(documents: folder).keepCapture(photo(), fileExtension: "jpg")
        let app = try makeApp(folder: folder)
        await app.start()
        XCTAssertEqual(app.drafts.count, 1)
        let again = try makeApp(folder: folder)
        await again.start()
        XCTAssertEqual(again.drafts.count, 1)
        XCTAssertEqual(again.deps.files.all().count, 1)
    }

    func testAFileIsClearedOnceNothingNeedsIt() async throws {
        let folder = newFolder()
        let app = try makeApp(refusesSaves: true, folder: folder)
        await app.openNewPhoto(try photo(), fileExtension: "jpg", lookID: nil, source: "camera")
        try await wait { app.notice != nil }
        await app.studio?.saveDraft()
        app.closeStudio()
        try await wait { app.drafts.count == 1 }
        app.removeDraft(id: try XCTUnwrap(app.drafts.first).id)
        await app.finishRemoving()
        let later = try makeApp(folder: folder)
        await later.start()
        XCTAssertTrue(later.drafts.isEmpty)
        XCTAssertTrue(later.deps.files.all().isEmpty)
    }

    // MARK: The picker

    func testBackingOutOfThePickerForgetsWhatWasWaiting() throws {
        let app = try makeApp()
        app.startCreating(withLook: app.catalog.looks[0].id)
        app.isPickerPresented = false
        app.pickerDidDismiss()
        XCTAssertNil(app.queuedLookID)

        app.usePreset(Preset(name: "Mine", operations: []))
        app.isPickerPresented = false
        app.pickerDidDismiss()
        XCTAssertNil(app.queuedPreset)

        app.startCreating(withLook: app.catalog.looks[0].id)
        app.startCreating()
        XCTAssertNil(app.queuedLookID)
    }

    func testThePickedPhotoWearsTheWaitingLook() async throws {
        let app = try makeApp()
        let look = app.catalog.looks[0].id
        app.startCreating(withLook: look)
        app.openPhoto(LibraryPhoto(id: "sample-1", pixelSize: PixelSize(width: 1600, height: 2000), creationDate: nil))
        app.pickerDidDismiss()
        let studio = try XCTUnwrap(app.studio)
        try await wait { !studio.isLoading }
        XCTAssertEqual(studio.activeLook?.lookID, look)
        XCTAssertNil(app.queuedLookID)
    }

    // MARK: The roll

    private func makeRoll(_ entitlement: Entitlement, photos: PhotoLibraryService? = nil) throws -> RollModel {
        var deps = AppDependencies.sample(catalog: try StudioViewModelTests.catalog(), entitlement: entitlement)
        if let photos { deps.photos = photos }
        var document = EditDocument(source: SourceAsset(localIdentifier: "sample-0", pixelSize: PixelSize(width: 1600, height: 2000)))
        document.applyLook(deps.catalog.looks[0].id)
        return RollModel(document: document, format: .jpeg, deps: deps, entitlement: { entitlement })
    }

    private func others(_ ids: ClosedRange<Int>) -> [LibraryPhoto] {
        ids.map { LibraryPhoto(id: "other-\($0)", pixelSize: PixelSize(width: 10, height: 10), creationDate: nil) }
    }

    func testAnyNumberOfPhotosCanBeAddedToTheRoll() async throws {
        let roll = try makeRoll(.member)
        await roll.load()
        let offered = roll.frames.count
        roll.add(others(1...60))
        XCTAssertNil(roll.pickLimit)
        XCTAssertEqual(roll.count(.chosen), 60)
        XCTAssertEqual(roll.frames.count, offered + 60)
        XCTAssertEqual(roll.frames.first?.id, "other-1")
        roll.add(others(1...2))
        XCTAssertEqual(roll.frames.count, offered + 60)
    }

    func testAddedPhotosKeepToTheFreeLimitAndTakeThePlaceOfOthers() async throws {
        let roll = try makeRoll(.free)
        roll.add(others(1...3))
        roll.add(others(4...5))
        XCTAssertEqual(roll.frames.filter { $0.status == .chosen }.map(\.id), ["other-4", "other-5", "other-1"])
        roll.add([LibraryPhoto(id: "sample-0", pixelSize: PixelSize(width: 10, height: 10), creationDate: nil)])
        XCTAssertEqual(roll.frames.count, 5)
        await roll.print()
        XCTAssertEqual(roll.count(.printed), 3)
        XCTAssertEqual(roll.pickLimit, 0)
    }

    func testTheRollAsksForTheLibraryOnlyWhenTold() async throws {
        let roll = try makeRoll(.member, photos: UndecidedLibrary())
        await roll.load()
        XCTAssertTrue(roll.frames.isEmpty)
        XCTAssertTrue(roll.canAskForSuggestions)
        roll.add(others(1...2))
        await roll.suggest()
        XCTAssertFalse(roll.canAskForSuggestions)
        XCTAssertEqual(roll.frames.prefix(2).map(\.id), ["other-1", "other-2"])
        XCTAssertGreaterThan(roll.frames.count, 2)
    }
}

/// A library whose user has not been asked yet, and says yes.
private final class UndecidedLibrary: PhotoLibraryService, @unchecked Sendable {
    private let sample = SamplePhotoLibrary()
    private var isAllowed = false

    func access() -> LibraryAccess { isAllowed ? .full : .notDetermined }
    func requestAccess() async -> LibraryAccess {
        isAllowed = true
        return .full
    }
    func recentPhotos(limit: Int) async -> [LibraryPhoto] { isAllowed ? await sample.recentPhotos(limit: limit) : [] }
    func thumbnail(for id: String, side: CGFloat) async -> UIImage? { await sample.thumbnail(for: id, side: side) }
    func image(for id: String, maxPixelSize: CGFloat?) async throws -> CIImage { try await sample.image(for: id, maxPixelSize: maxPixelSize) }
    func save(_ data: Data, fileExtension: String) async throws -> String? { try await sample.save(data, fileExtension: fileExtension) }
}
