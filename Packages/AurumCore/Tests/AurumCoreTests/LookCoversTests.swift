import XCTest
@testable import AurumCore

/// Mirrors LookCoversTest.kt.
final class LookCoversTests: XCTestCase {
    func testEveryCollectionHasACoverOfItsOwn() throws {
        let catalog = try TestSupport.shippedCatalog()
        for collection in catalog.collections {
            let looks = LookCovers.looks(for: collection.id, catalog: catalog)
            XCTAssertFalse(looks.isEmpty, collection.id)
            XCTAssertTrue(looks.allSatisfy { $0.collection == collection.id }, collection.id)
        }
        XCTAssertEqual(LookCovers.looks(for: "seasons", catalog: catalog).count, 4)
        XCTAssertEqual(Set(LookCovers.sixLooks(catalog: catalog).map(\.id)).count, 6)
    }

    /// A grey photo with a patch of detail at `left`, `top`.
    private func photo(_ width: Int, _ height: Int, left: Int, top: Int) -> [Float] {
        var lab = [Float](repeating: 0, count: width * height * 3)
        for y in 0..<height {
            for x in 0..<width {
                let inPatch = (left..<(left + 8)).contains(x) && (top..<(top + 8)).contains(y)
                lab[(y * width + x) * 3] = inPatch && (x + y) % 3 == 0 ? 90 : 50
            }
        }
        return lab
    }

    func testTheWindowFollowsTheSubject() {
        let right = LookCovers.window(lab: photo(60, 40, left: 48, top: 16), width: 60, height: 40, aspect: LookCovers.aspect)
        XCTAssertGreaterThanOrEqual(right.x + 27.0 / 60, 56.0 / 60 - 0.02)
        XCTAssertEqual(right.y, 0)
        let left = LookCovers.window(lab: photo(60, 40, left: 4, top: 16), width: 60, height: 40, aspect: LookCovers.aspect)
        XCTAssertLessThanOrEqual(left.x, 4.0 / 60)
        let low = LookCovers.window(lab: photo(30, 60, left: 10, top: 50), width: 30, height: 60, aspect: LookCovers.aspect)
        XCTAssertGreaterThanOrEqual(low.y, 12.0 / 60)
        XCTAssertEqual(low.x, 0)
    }

    func testAPlainPhotoIsShownFromItsMiddle() {
        let flat = [Float](repeating: 50, count: 60 * 40 * 3)
        XCTAssertEqual(LookCovers.window(lab: flat, width: 60, height: 40, aspect: LookCovers.aspect).x, 17.0 / 60, accuracy: 0.02)
        let upright = [Float](repeating: 0, count: 40 * 60 * 3)
        XCTAssertEqual(LookCovers.window(lab: upright, width: 40, height: 60, aspect: LookCovers.aspect), NormalizedPoint(x: 0, y: 0))
    }
}

final class ScrollTickerTests: XCTestCase {
    func testASlowFingerFeelsEveryStepOnce() {
        var ticker = ScrollTicker()
        ticker.start(at: 0)
        let felt = (0...50).filter { ticker.moved(to: $0 / 10, time: Double($0) * 0.02) }
        XCTAssertEqual(felt.count, 5)
    }

    func testAFastThrowNeverBuzzes() {
        var ticker = ScrollTicker()
        ticker.start(at: 0)
        // Two hundred steps in a second.
        let felt = (1...200).filter { ticker.moved(to: $0, time: Double($0) * 0.005) }
        XCTAssertTrue((10...19).contains(felt.count), "\(felt.count)")
    }

    func testNothingIsFeltUntilTheScrollMoves() {
        var ticker = ScrollTicker()
        XCTAssertFalse(ticker.moved(to: 3, time: 0))
        ticker.start(at: 7)
        XCTAssertFalse(ticker.moved(to: 7, time: 0.1))
        XCTAssertTrue(ticker.moved(to: 6, time: 0.2))
    }
}
