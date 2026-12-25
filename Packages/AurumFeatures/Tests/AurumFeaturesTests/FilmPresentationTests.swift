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

    func testSampleRendersWaitWhilePausedAndRunOneAtATime() async {
        let gate = RenderGate()
        await gate.setPaused(true)
        let counter = RenderCounter()
        let tasks = (0..<5).map { _ in
            Task {
                guard await gate.enter() else { return }
                await counter.begin()
                await Task.yield()
                await counter.end()
                await gate.leave()
            }
        }
        try? await Task.sleep(nanoseconds: 50_000_000)
        let whilePaused = await counter.finished
        XCTAssertEqual(whilePaused, 0)

        tasks[0].cancel()
        await gate.setPaused(false)
        for task in tasks { await task.value }
        let finished = await counter.finished
        let mostAtOnce = await counter.mostAtOnce
        XCTAssertEqual(finished, 4, "A cancelled render gives up its turn")
        XCTAssertEqual(mostAtOnce, 1)
    }
}

private actor RenderCounter {
    private var running = 0
    private(set) var finished = 0
    private(set) var mostAtOnce = 0
    func begin() { running += 1; mostAtOnce = max(mostAtOnce, running) }
    func end() { running -= 1; finished += 1 }
}
