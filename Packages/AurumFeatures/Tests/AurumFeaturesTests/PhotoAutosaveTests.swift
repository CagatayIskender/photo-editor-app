import XCTest
@testable import AurumFeatures
import AurumCore
import AurumServices

@MainActor
final class PhotoAutosaveTests: XCTestCase {
    private func studio(_ store: DraftStore) async throws -> StudioViewModel {
        var deps = AppDependencies.sample(catalog: try StudioViewModelTests.catalog())
        deps.drafts = store
        let photo = SourceAsset(localIdentifier: "sample-0", pixelSize: PixelSize(width: 80, height: 60))
        let model = StudioViewModel(document: EditDocument(source: photo), isNew: true, deps: deps, entitlement: { .free })
        await model.loaded(proxy: StudioViewModelTests.card(), startingLook: nil, preset: nil, tool: .adjust)
        return model
    }

    func testCloseJoinsFailedSaveAndRetryNeedsNoEdit() async throws {
        let store = PhotoWrites(failOn: 1)
        let model = try await studio(store)
        model.setAdjustment(.contrast, 0.2)
        let first = await model.saveDraft()
        XCTAssertFalse(first)
        XCTAssertTrue(model.saveFailed)
        let retry = await model.saveDraft()
        XCTAssertTrue(retry)
        XCTAssertFalse(model.saveFailed)
        let saved = try await store.load(id: model.document.id)
        XCTAssertEqual(saved.adjustments.contrast, 0.2)
    }

    func testOnlyTheLastQueuedWriteDecidesWhetherToClose() async throws {
        for failure in [1, 2] {
            let store = PhotoWrites(failOn: failure)
            let model = try await studio(store)
            model.setAdjustment(.contrast, 0.2)
            model.setAdjustment(.contrast, 0.4)
            let saved = await model.saveDraft()
            XCTAssertEqual(saved, failure == 1)
            XCTAssertEqual(model.saveFailed, failure == 2)
            let draft = try await store.load(id: model.document.id)
            XCTAssertEqual(draft.adjustments.contrast, failure == 1 ? 0.4 : 0.2)
        }
    }

    func testUndoWhileFirstSaveIsPendingLeavesNoDraft() async throws {
        let store = PhotoWrites(failOn: nil)
        let model = try await studio(store)
        model.setAdjustment(.contrast, 0.2)
        model.undo()
        let saved = await model.saveDraft()
        let draft = await store.document
        XCTAssertTrue(saved)
        XCTAssertNil(draft)
    }
}

private actor PhotoWrites: DraftStore {
    private let failOn: Int?
    private var writes = 0
    private(set) var document: EditDocument?

    init(failOn: Int?) { self.failOn = failOn }

    func save(_ document: EditDocument, thumbnailJPEG: Data?, modifiedAt: Date?) throws {
        writes += 1
        if writes == failOn { throw CocoaError(.fileWriteOutOfSpace) }
        self.document = document
    }

    func saveThumbnail(_ jpeg: Data, for id: UUID) throws { throw CocoaError(.fileWriteOutOfSpace) }
    func load(id: UUID) throws -> EditDocument { try XCTUnwrap(document) }
    func list() -> [DraftSummary] { [] }
    func delete(id: UUID) { document = nil }
    func mentioned(_ fileNames: [String]) -> Set<String> { [] }
}
