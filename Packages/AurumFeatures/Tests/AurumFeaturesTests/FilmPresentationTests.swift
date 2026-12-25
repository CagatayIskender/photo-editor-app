import XCTest
@testable import AurumFeatures
import AurumCore

@MainActor
final class FilmPresentationTests: XCTestCase {
    func testFilmLooksShareOneCollection() throws {
        let catalog = try StudioViewModelTests.catalog()
        XCTAssertFalse(catalog.filmLooks.isEmpty)
        let id = try XCTUnwrap(catalog.filmCollectionID)
        XCTAssertTrue(catalog.filmLooks.allSatisfy { $0.collection == id })
    }

    func testSweepFollowsTheSwipe() throws {
        let catalog = try StudioViewModelTests.catalog()
        let looks = catalog.looks(in: try XCTUnwrap(catalog.filmCollectionID))
        let first = try XCTUnwrap(looks.first).id
        let last = try XCTUnwrap(looks.last).id
        XCTAssertTrue(LookChange.isForward(from: first, to: looks[1].id, in: catalog))
        XCTAssertFalse(LookChange.isForward(from: looks[1].id, to: first, in: catalog))
        // Swiping past either end wraps, and still moves the way the finger did.
        XCTAssertTrue(LookChange.isForward(from: last, to: first, in: catalog))
        XCTAssertFalse(LookChange.isForward(from: first, to: last, in: catalog))
    }

    func testSamplePhotosCycle() {
        XCTAssertEqual(SamplePhoto.at(0), SamplePhoto.at(SamplePhoto.allCases.count))
    }
}
