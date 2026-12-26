import XCTest
@testable import AurumCore

final class CropFrameTests: XCTestCase {
    private let source = PixelSize(width: 4000, height: 3000)

    private func rect(_ x: Double, _ y: Double, _ w: Double, _ h: Double) -> NormalizedRect {
        NormalizedRect(x: x, y: y, width: w, height: h)
    }

    private func assertRect(_ e: NormalizedRect, _ a: NormalizedRect, line: UInt = #line) {
        XCTAssertEqual(e.x, a.x, accuracy: 1e-9, line: line)
        XCTAssertEqual(e.y, a.y, accuracy: 1e-9, line: line)
        XCTAssertEqual(e.width, a.width, accuracy: 1e-9, line: line)
        XCTAssertEqual(e.height, a.height, accuracy: 1e-9, line: line)
    }

    func testAFrameSurvivesTheTripToTheScreenAndBack() {
        let r = rect(0.1, 0.2, 0.3, 0.4)
        for turns in 0...3 {
            for h in [false, true] {
                for v in [false, true] {
                    let crop = CropSpec(rect: r, aspect: .free, quarterTurns: turns, flipHorizontal: h, flipVertical: v)
                    assertRect(r, CropFrame.placing(CropFrame.shown(crop), in: crop).rect)
                }
            }
        }
    }

    func testOneClockwiseTurnTakesTheTopLeftCornerToTheTopRight() {
        let crop = CropSpec(rect: rect(0, 0, 0.25, 0.5), aspect: .free, quarterTurns: 1)
        assertRect(rect(0.5, 0, 0.5, 0.25), CropFrame.shown(crop))
    }

    func testAFreeCornerMovesBothSidesAndStopsAtThePhoto() {
        let f = rect(0.2, 0.2, 0.5, 0.5)
        let ratio = 4.0 / 3
        assertRect(rect(0.1, 0.3, 0.6, 0.4), CropFrame.resized(f, handle: .topLeft, dx: -0.1, dy: 0.1, lock: nil, shownRatio: ratio))
        assertRect(rect(0.2, 0.2, 0.8, 0.8), CropFrame.resized(f, handle: .bottomRight, dx: 5, dy: 5, lock: nil, shownRatio: ratio))
        assertRect(rect(0.6, 0.6, 0.1, 0.1), CropFrame.resized(f, handle: .topLeft, dx: 5, dy: 5, lock: nil, shownRatio: ratio))
        assertRect(rect(0.2, 0.2, 0.7, 0.5), CropFrame.resized(f, handle: .right, dx: 0.2, dy: 0.9, lock: nil, shownRatio: ratio))
    }

    func testALockedCornerKeepsItsShapeAndTheOppositeCorner() throws {
        let crop = CropSpec().withAspect(.square, source: source)
        assertRect(rect(0.125, 0, 0.75, 1), crop.rect)
        let lock = try XCTUnwrap(CropFrame.lock(crop, source: source))
        for handle in CropHandle.allCases where handle.isCorner {
            for d in [-0.7, -0.2, 0.05, 0.3, 2.0] {
                let f = CropFrame.resized(crop.rect, handle: handle, dx: d, dy: d / 2, lock: lock, shownRatio: 4.0 / 3)
                XCTAssertEqual(lock, f.width / f.height, accuracy: 1e-9)
                XCTAssertTrue(f.x >= -1e-9 && f.y >= -1e-9 && f.x + f.width <= 1 + 1e-9 && f.y + f.height <= 1 + 1e-9)
                XCTAssertTrue(f.width >= 0.1 - 1e-9 && f.height >= 0.1 - 1e-9)
            }
        }
    }

    func testMovingAndPinchingKeepTheFrameOnThePhoto() {
        let f = rect(0.2, 0.2, 0.5, 0.25)
        assertRect(rect(0.5, 0, 0.5, 0.25), CropFrame.moved(f, dx: 9, dy: -9))
        assertRect(rect(0, 0.075, 1, 0.5), CropFrame.scaled(f, by: 9))
        assertRect(rect(0.35, 0.275, 0.2, 0.1), CropFrame.scaled(f, by: 0.01))
        XCTAssertEqual(CropFrame.sidesAtEdge(CropFrame.moved(f, dx: 9, dy: -9)), 2)
    }

    func testShapesDescribeThePictureThatComesOutAlsoOnATurnedPhoto() throws {
        for aspect in AspectPreset.allCases {
            guard let ratio = aspect.ratio else { continue }
            var crop = CropSpec().withAspect(aspect, source: source)
            for _ in 0..<4 {
                XCTAssertEqual(ratio, crop.outputSize(for: source).aspectRatio, accuracy: 0.002)
                crop = crop.turned(source: source)
            }
        }
        let turned = CropSpec(quarterTurns: 1).withAspect(.story, source: source)
        XCTAssertEqual(turned.outputSize(for: source), PixelSize(width: 2250, height: 4000))
    }

    func testUnturnedShapesMatchTheCropsAlreadyInSavedEdits() {
        for aspect in AspectPreset.allCases {
            assertRect(CropSpec.centred(aspect: aspect, source: source).rect, CropSpec().withAspect(aspect, source: source).rect)
        }
    }

    func testFreeKeepsTheFrameAndHoldsNothing() {
        let crop = CropSpec().withAspect(.square, source: source).withAspect(.free, source: source)
        assertRect(rect(0.125, 0, 0.75, 1), crop.rect)
        XCTAssertNil(CropFrame.lock(crop, source: source))
    }

    func testMirroringFollowsTheScreen() {
        XCTAssertTrue(CropSpec().mirrored().flipHorizontal)
        XCTAssertTrue(CropSpec(quarterTurns: 1).mirrored().flipVertical)
    }
}
