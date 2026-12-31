import UIKit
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

    func testOnlyTheLastPrintAsksAndUndoRestoresBothAfterRestart() async throws {
        let deps = AppDependencies.sample(catalog: try StudioViewModelTests.catalog())
        let id = try await draft(in: deps)
        let image = UIGraphicsImageRenderer(size: CGSize(width: 80, height: 60)).image { _ in }
        let jpeg = try XCTUnwrap(image.jpegData(compressionQuality: 0.9))
        for _ in 0..<2 { await deps.prints.record(documentID: id, picture: jpeg) }
        let app = AppModel(deps: deps)
        await app.start()
        XCTAssertEqual(app.prints.count, 2)
        XCTAssertNil(app.removePrint(try XCTUnwrap(app.prints.first)))
        XCTAssertNil(app.undoable.first?.edit)
        await app.finishRemoving()
        let last = try XCTUnwrap(app.prints.first)
        app.openPrint = last
        XCTAssertEqual(app.removePrint(last), id)
        XCTAssertEqual(app.openPrint, last)
        XCTAssertTrue(deps.preferences.removals.isEmpty)
        XCTAssertEqual(app.removePrint(last, confirmedEdit: UUID()), id)
        XCTAssertNil(app.removePrint(last, confirmedEdit: id))
        XCTAssertTrue(app.prints.isEmpty)
        XCTAssertTrue(app.drafts.isEmpty)

        let next = AppModel(deps: deps)
        await next.start()
        XCTAssertEqual(next.undoable.first?.edit, id)
        await next.undoRemoving()
        XCTAssertEqual(next.prints.map(\.id), [last.id])
        XCTAssertEqual(next.drafts.map(\.id), [id])
        XCTAssertNil(next.removePrint(last, confirmedEdit: id))
        await next.finishRemoving()
        let remaining = await deps.drafts.list()
        XCTAssertTrue(remaining.isEmpty)
    }
}
