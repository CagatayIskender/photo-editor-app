import XCTest
@testable import AurumCore

final class AtelierDraftTests: XCTestCase {
    private func photo(_ name: String) -> SourceAsset { SourceAsset(localIdentifier: name, pixelSize: PixelSize(width: 1200, height: 1500)) }

    func testReopensExactlyAsLeft() throws {
        let salon = try XCTUnwrap(CollageLayout.layout(id: "collage.salon"))
        let collage = CollageProject(
            layout: salon,
            cells: [.init(source: photo("a"), zoom: 1.7, center: NormalizedPoint(x: 0.3, y: 0.6)), nil, .init(source: photo("b"))],
            spacing: 0.03, cornerRadius: 0.05, backgroundHex: "#F4EFE6"
        )
        for work in [
            AtelierDraft.Work.collage(collage),
            .carousel(CarouselCut(source: photo("w"), count: 5, aspect: .square, position: 0.2)),
            .depthMotion(DepthScene(source: photo("d"), preset: .swing, intensity: 0.85))
        ] {
            let draft = AtelierDraft(work: work)
            XCTAssertEqual(try AtelierDraft.decode(from: draft.encoded()), draft)
        }
    }

    /// Written by the Android app.
    func testReadsTheAndroidDraft() throws {
        let json = #"{"carousel":{"aspect":"square","count":2,"position":1,"source":{"localIdentifier":"w","pixelSize":{"height":900,"width":2400}}},"id":"A8EA84B3-C694-4F63-AD97-45A4ADDBF280","modifiedAt":"2026-12-26T22:04:51Z"}"#
        let draft = try AtelierDraft.decode(from: Data(json.utf8))
        XCTAssertEqual(draft.work, .carousel(CarouselCut(source: SourceAsset(localIdentifier: "w", pixelSize: PixelSize(width: 2400, height: 900)), count: 2, aspect: .square, position: 1)))
    }

    func testWorkFromALaterVersionIsRefused() {
        let json = #"{"id":"2B0F9E0C-8B0B-4C39-9C57-0B4B8C1C6B11","modifiedAt":"2026-12-26T10:00:00Z","poster":{}}"#
        XCTAssertThrowsError(try AtelierDraft.decode(from: Data(json.utf8)))
    }

    func testACollageGoesOnWithoutAMissingPhoto() throws {
        let duet = try XCTUnwrap(CollageLayout.layout(id: "collage.duet"))
        let draft = AtelierDraft(work: .collage(CollageProject(layout: duet, cells: [.init(source: photo("a")), .init(source: photo("b"))])))
        guard case .collage(let left)? = draft.without(["a"])?.work else { return XCTFail("the other photo is still there") }
        XCTAssertEqual(left.cells.map { $0?.source.localIdentifier }, [nil, "b"])
        XCTAssertNil(draft.without(["a", "b"]))
        XCTAssertEqual(draft.without(["z"]), draft)
        XCTAssertNil(AtelierDraft(work: .carousel(CarouselCut(source: photo("w")))).without(["w"]))
    }

    func testTheStripSlidesAlongTheFreeSide() throws {
        // Three portrait panels are 2.4 wide by 1 high: narrower than a 3:1 photo, so the strip moves sideways.
        let left = Carousel.panels(for: 3, count: 3, panelAspect: 0.8, position: 0)
        let right = Carousel.panels(for: 3, count: 3, panelAspect: 0.8, position: 1)
        XCTAssertEqual(left[0].x, 0, accuracy: 1e-9)
        XCTAssertEqual(right[2].x + right[2].width, 1, accuracy: 1e-9)
        XCTAssertEqual(left[0].height, 1, accuracy: 1e-9)
        // A 1:1 photo leaves room above and below instead.
        let top = Carousel.panels(for: 1, count: 3, panelAspect: 0.8, position: 0)
        let bottom = Carousel.panels(for: 1, count: 3, panelAspect: 0.8, position: 1)
        XCTAssertEqual(top[0].y, 0, accuracy: 1e-9)
        XCTAssertEqual(bottom[0].y + bottom[0].height, 1, accuracy: 1e-9)
        XCTAssertEqual(Carousel.panels(for: 3, count: 3, panelAspect: 0.8), Carousel.panels(for: 3, count: 3, panelAspect: 0.8, position: 0.5))
    }

    func testRecoveryKeepsEmptyCellsAndTransforms() throws {
        let layout = try XCTUnwrap(CollageLayout.layout(id: "collage.salon"))
        var collage = CollageProject(
            layout: layout,
            cells: [.init(source: photo("a")), nil, .init(source: photo("b"), zoom: 1.7, center: NormalizedPoint(x: 0.3, y: 0.6))],
            spacing: 0.03
        )
        let original = AtelierDraft(work: .collage(collage))
        let bytes = try original.encoded()
        guard case .partial(let count, let makeCopy) = original.recovery(missing: ["a"]) else { return XCTFail() }
        XCTAssertEqual(count, 1)
        let copy = makeCopy()
        XCTAssertNotEqual(original.id, copy.id)
        collage.assign(nil, at: 0)
        XCTAssertEqual(copy.work, .collage(collage))
        XCTAssertEqual(try AtelierDraft.decode(from: copy.encoded()), copy)
        XCTAssertEqual(try original.encoded(), bytes)
        for draft in [original, AtelierDraft(work: .carousel(CarouselCut(source: photo("a")))), AtelierDraft(work: .depthMotion(DepthScene(source: photo("b"))))] {
            guard case .unavailable = draft.recovery(missing: draft.mediaIdentifiers),
                  case .complete(let restored) = draft.recovery(missing: []) else { return XCTFail() }
            XCTAssertEqual(draft, restored)
        }
    }
}
