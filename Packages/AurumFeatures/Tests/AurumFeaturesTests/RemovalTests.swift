import XCTest
@testable import AurumFeatures
import AurumCore
import AurumServices

/// Deleting hides at once and deletes only when the time to take it back is over.
@MainActor
final class RemovalTests: XCTestCase {
    private func draft(in deps: AppDependencies) async throws -> UUID {
        var document = EditDocument(source: SourceAsset(localIdentifier: "sample-0", pixelSize: PixelSize(width: 80, height: 60)))
        document.applyLook(deps.catalog.looks[0].id)
        try await deps.drafts.save(document, thumbnailJPEG: nil)
        return document.id
    }

    func testUndoBringsADraftBackEvenAfterTheAppWasClosed() async throws {
        let deps = AppDependencies.sample(catalog: try StudioViewModelTests.catalog())
        let id = try await draft(in: deps)
        let app = AppModel(deps: deps)
        await app.start()
        app.removeDraft(id: id)
        XCTAssertTrue(app.unfinished.isEmpty)
        // The next launch: only what is on the phone survives.
        let next = AppModel(deps: deps)
        await next.start()
        XCTAssertTrue(next.unfinished.isEmpty)
        XCTAssertEqual(next.undoable.map(\.id), [id])
        await next.undoRemoving()
        XCTAssertEqual(next.unfinished.map(\.id), [id])
        XCTAssertTrue(deps.preferences.removals.isEmpty)
    }

    func testDeletesWhenTheTimeIsOver() async throws {
        let deps = AppDependencies.sample(catalog: try StudioViewModelTests.catalog())
        let id = try await draft(in: deps)
        let app = AppModel(deps: deps)
        await app.start()
        app.removeDraft(id: id)
        await app.finishRemoving()
        XCTAssertTrue(app.undoable.isEmpty)
        let left = await deps.drafts.list()
        XCTAssertTrue(left.isEmpty)
    }
}
