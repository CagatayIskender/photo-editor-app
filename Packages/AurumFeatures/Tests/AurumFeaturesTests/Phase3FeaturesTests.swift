import XCTest
import CoreImage
@testable import AurumFeatures
import AurumCore
import AurumRender
import AurumServices

@MainActor
final class FixesTests: XCTestCase {
    func makeModel() throws -> StudioViewModel {
        let deps = AppDependencies.sample(catalog: try StudioViewModelTests.catalog(), entitlement: .free)
        let document = EditDocument(source: SourceAsset(localIdentifier: "photo-1", pixelSize: PixelSize(width: 400, height: 300)))
        return StudioViewModel(document: document, isNew: true, deps: deps, entitlement: { .free })
    }

    func testOpeningForATool() async throws {
        let model = try makeModel()
        await model.loaded(proxy: CIImage(color: .gray).cropped(to: CGRect(x: 0, y: 0, width: 400, height: 300)), startingLook: nil, preset: nil, tool: .fixes)
        XCTAssertEqual(model.activeTool, .fixes)
        XCTAssertFalse(model.isChoosingLook)
        XCTAssertFalse(model.canUndo)
    }

    func testASuggestionIsOneUndoStep() async throws {
        let model = try makeModel()
        await model.analyse()
        XCTAssertNotNil(model.analysis)
        model.turn(.enhance, on: true)
        XCTAssertTrue(model.isOn(.enhance))
        model.undo()
        XCTAssertTrue(model.document.isPristine)
    }

    func testAStrokeIsPlacedOnThePhotoBeforeItsCrop() throws {
        let model = try makeModel()
        model.edit { $0.crop.rect = NormalizedRect(x: 0.5, y: 0, width: 0.5, height: 0.5) }
        model.erase([AurumCore.NormalizedPoint(x: 0.5, y: 0.5)], radius: 0.1)
        let stroke = try XCTUnwrap(model.document.touch(.remove)?.mask?.strokes.first)
        XCTAssertEqual(stroke.points, [AurumCore.NormalizedPoint(x: 0.75, y: 0.25)])
        XCTAssertEqual(stroke.radius, 0.1 * 200 / 300, accuracy: 1e-9)
        model.undo()
        XCTAssertNil(model.document.touches)
    }

    func testTheFingerDrawsAStrokeAndASecondFingerDropsIt() {
        let hand = EraserHand()
        let frame = CGRect(x: 100, y: 0, width: 200, height: 100)
        var strokes: [EraserStroke] = []
        hand.radius = { 20 }
        hand.onStroke = { strokes.append($0); return strokes.count }
        hand.brush(.began, [CGPoint(x: 50, y: 50)], on: frame)
        XCTAssertNil(hand.current, "beside the photo")
        hand.brush(.began, [CGPoint(x: 200, y: 50)], on: frame)
        hand.brush(.cancelled, [], on: frame)
        hand.brush(.ended, [CGPoint(x: 200, y: 50)], on: frame)
        XCTAssertTrue(strokes.isEmpty)
        hand.brush(.began, [CGPoint(x: 200, y: 50)], on: frame)
        hand.brush(.moved, [CGPoint(x: 400, y: 50)], on: frame)
        hand.brush(.ended, [CGPoint(x: 400, y: 50)], on: frame)
        XCTAssertEqual(strokes.first?.points, [AurumCore.NormalizedPoint(x: 0.5, y: 0.5), AurumCore.NormalizedPoint(x: 1, y: 0.5)])
        XCTAssertEqual(strokes.first?.radius, 0.1)
        // Kept in sight until the photo without it arrives.
        hand.settle(shown: 0, inDocument: 1, isTouching: true)
        XCTAssertEqual(hand.waiting.count, 1)
        hand.settle(shown: 1, inDocument: 1, isTouching: false)
        XCTAssertTrue(hand.waiting.isEmpty)
    }
}

final class CollageGeometryTests: XCTestCase {
    func testImageAlwaysCoversTheCell() {
        let cell = CGSize(width: 100, height: 200)
        let image = CGSize(width: 400, height: 300)
        for center in [NormalizedPoint(x: 0, y: 0), .center, NormalizedPoint(x: 1, y: 1)] {
            let frame = CollageCellGeometry.imageFrame(cell: cell, image: image, zoom: 1.5, center: center)
            XCTAssertLessThanOrEqual(frame.minX, 0.0001)
            XCTAssertLessThanOrEqual(frame.minY, 0.0001)
            XCTAssertGreaterThanOrEqual(frame.maxX, cell.width - 0.0001)
            XCTAssertGreaterThanOrEqual(frame.maxY, cell.height - 0.0001)
        }
    }

    func testPanningRightMovesTheCentreLeft() {
        let cell = CGSize(width: 100, height: 100)
        let image = CGSize(width: 400, height: 200)
        let moved = CollageCellGeometry.panned(.center, by: CGSize(width: 20, height: 0), cell: cell, image: image, zoom: 1)
        XCTAssertLessThan(moved.x, 0.5)
        XCTAssertEqual(moved.y, 0.5, accuracy: 1e-9)
    }
}

@MainActor
final class CollageViewModelTests: XCTestCase {
    func makeModel(entitlement: Entitlement = .free, layoutID: String = "collage.quartet") throws -> CollageViewModel {
        let deps = AppDependencies.sample(catalog: try StudioViewModelTests.catalog(), entitlement: entitlement)
        return CollageViewModel(deps: deps, entitlement: { entitlement }, layout: CollageLayout.layout(id: layoutID))
    }

    func picked(_ n: Int) -> [PickedMedia] {
        (0..<n).map { PickedMedia(id: "sample-\($0)", kind: .photo, pixelSize: PixelSize(width: 1600, height: 2000)) }
    }

    func testAddingFillsCellsInOrderAndIgnoresVideos() throws {
        let model = try makeModel()
        var items = picked(2)
        items.append(PickedMedia(id: "clip", kind: .video, pixelSize: PixelSize(width: 1080, height: 1920), duration: 3))
        model.add(items)
        XCTAssertEqual(model.project.filledCount, 2)
        XCTAssertEqual(model.project.cells[0]?.source.localIdentifier, "sample-0")
        XCTAssertEqual(model.emptyCellCount, 2)
    }

    func testTappingTwoCellsSwapsThem() throws {
        let model = try makeModel()
        model.add(picked(2))
        XCTAssertFalse(model.tap(cell: 0))
        XCTAssertEqual(model.selectedCell, 0)
        XCTAssertTrue(model.tap(cell: 1))
        XCTAssertNil(model.selectedCell)
        XCTAssertEqual(model.project.cells[0]?.source.localIdentifier, "sample-1")
    }

    func testMemberLayoutAsksForMembershipOnlyAtExport() throws {
        let model = try makeModel(layoutID: "collage.marquee")
        model.add(picked(3))
        guard case .requiresMembership = model.decision else { return XCTFail("member layout should need membership") }
        model.useFreeLayout()
        XCTAssertEqual(model.project.layout.tier, .free)
        XCTAssertEqual(model.project.layout.photoCount, 3)
        XCTAssertEqual(model.project.filledCount, 3)
        guard case .allowed(let watermark, _) = model.decision else { return XCTFail("free layout should export") }
        XCTAssertTrue(watermark)
    }

    func testFramingAdjustsZoomFromTheGestureStart() throws {
        let model = try makeModel()
        model.add(picked(1))
        model.beginAdjusting(cell: 0)
        model.adjust(cell: 0, translation: .zero, magnification: 2, cellSize: CGSize(width: 100, height: 100))
        model.adjust(cell: 0, translation: .zero, magnification: 2, cellSize: CGSize(width: 100, height: 100))
        model.endAdjusting()
        XCTAssertEqual(model.project.cells[0]?.zoom ?? 0, 2, accuracy: 1e-9)
    }
}

@MainActor
final class Phase3SmallLogicTests: XCTestCase {
    func testMemberMovesNeedMembershipOnlyForFreeUsers() {
        XCTAssertTrue(DepthMotionViewModel.requiresMembership(preset: .orbit, entitlement: .free))
        XCTAssertFalse(DepthMotionViewModel.requiresMembership(preset: .orbit, entitlement: .member))
        XCTAssertFalse(DepthMotionViewModel.requiresMembership(preset: .dolly, entitlement: .free))
    }

    func testExportSizeIsEvenAndCapped() {
        let size = DepthMotionViewModel.exportSize(for: CGSize(width: 4033, height: 3025))
        XCTAssertLessThanOrEqual(max(size.width, size.height), DepthMotionViewModel.exportLongestSide)
        XCTAssertEqual(size.width.truncatingRemainder(dividingBy: 2), 0)
        XCTAssertEqual(size.height.truncatingRemainder(dividingBy: 2), 0)
    }

    func testCarouselCountIsClamped() {
        XCTAssertEqual(CarouselViewModel.clampCount(1), 2)
        XCTAssertEqual(CarouselViewModel.clampCount(12), 10)
        XCTAssertEqual(CarouselViewModel.clampCount(5), 5)
    }

    func testDropsSummaryShowsTheActiveDropAndWhatIsNext() {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        func day(_ y: Int, _ m: Int, _ d: Int) -> Date {
            calendar.date(from: DateComponents(year: y, month: m, day: d, hour: 12))!
        }
        let schedule = DropSchedule(drops: [
            Drop(id: "a", title: "A", startsAt: day(2026, 10, 1), endsAt: day(2026, 12, 1), lookIDs: ["x", "y"], stickerIDs: ["s"]),
            Drop(id: "b", title: "B", startsAt: day(2026, 12, 1), endsAt: day(2027, 1, 1))
        ])
        let summary = DropsSummary(schedule: schedule, date: day(2026, 11, 3))
        XCTAssertEqual(summary.active?.id, "a")
        XCTAssertEqual(summary.upcoming.map(\.id), ["b"])
        XCTAssertEqual(DropsSummary.contents(of: schedule.drops[0]), "2 looks · 1 sticker")
    }

    func testBundledDropScheduleIsValid() throws {
        let root = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .deletingLastPathComponent().deletingLastPathComponent()
        let data = try Data(contentsOf: root.appendingPathComponent("Content/drops.json"))
        let schedule = try DropSchedule.decode(from: data)
        XCTAssertEqual(schedule.drops.count, 3)
    }
}
