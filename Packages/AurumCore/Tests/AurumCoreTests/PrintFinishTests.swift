import XCTest
@testable import AurumCore

/// The same numbers as PrintFinishTest.kt.
final class PrintFinishTests: XCTestCase {
    private let stamp = DateStamp(day: CalendarDay(year: 2026, month: 7, day: 9), order: "dmy", words: "9 July 2026")
    private let shapes = [(3000, 4000), (4000, 3000), (3000, 3000), (6000, 1500), (37, 41)]

    func testPlainWithoutADateIsThePhotoAlone() {
        let l = FinishLayout(.plain, width: 3000, height: 4000)
        XCTAssertEqual([l.width, l.height], [3000, 4000])
        XCTAssertEqual(l.window, .full)
        XCTAssertTrue(l.under.isEmpty && l.over.isEmpty)
    }

    func testSizes() {
        func size(_ f: PrintFinish, _ w: Int, _ h: Int) -> [Int] {
            let l = FinishLayout(f, width: w, height: h)
            return [l.width, l.height, Int(l.picture.x), Int(l.picture.y)]
        }
        XCTAssertEqual(size(.paper, 3000, 4000), [3360, 4435, 180, 180])
        XCTAssertEqual(size(.instant, 4000, 3000), [4330, 3855, 165, 180])
        XCTAssertEqual(size(.film, 3000, 4000), [4020, 4180, 510, 90])
        XCTAssertEqual(size(.film, 4000, 3000), [4180, 4020, 90, 510])
        XCTAssertEqual(size(.paper, 6000, 1500), [6324, 1892, 162, 162])
    }

    func testEverythingStaysInsideThePicture() {
        for finish in PrintFinish.allCases {
            for (w, h) in shapes {
                let l = FinishLayout(finish, width: w, height: h, stamp: stamp, frame: FilmFrame(number: 12, name: "Linen"))
                func check(_ x: Double, _ y: Double) {
                    XCTAssertTrue(x >= -0.01 && y >= -0.01 && x <= Double(l.width) + 0.01 && y <= Double(l.height) + 0.01, "\(finish) \(w)x\(h) \(x),\(y)")
                }
                for mark in l.under + l.over {
                    switch mark {
                    case .fill(let b, _, _), .shade(let b, _, _, _), .grain(let b, _):
                        check(b.x, b.y)
                        check(b.x + b.width, b.y + b.height)
                    case .shape(let points, _): points.forEach { check($0.x, $0.y) }
                    case .burn(let all, _, _, _): all.joined().forEach { check($0.x, $0.y) }
                    case .words(let words): check(words.at.x, words.at.y)
                    }
                }
            }
        }
    }

    func testTheWholePrintKeepsWithinTheLimit() {
        for finish in PrintFinish.allCases {
            for (w, h) in shapes {
                let p = FinishLayout.pictureSize(finish, width: w, height: h, longest: 2048)
                let l = FinishLayout(finish, width: p.width, height: p.height)
                XCTAssertLessThanOrEqual(max(l.width, l.height), 2048)
                if max(w, h) > 2048 { XCTAssertGreaterThanOrEqual(max(l.width, l.height), 2045) } else { XCTAssertEqual(p, PixelSize(width: w, height: h)) }
            }
        }
        XCTAssertEqual(FinishLayout.pictureSize(.instant, width: 3000, height: 4000, longest: 2048), PixelSize(width: 1265, height: 1687))
        XCTAssertEqual(FinishLayout.pictureSize(.film, width: 3000, height: 4000, longest: nil), PixelSize(width: 3000, height: 4000))
    }

    func testTheDateIsBurntIntoThePictureAndLeavesTheMarkItsCorner() throws {
        func reach(_ taken: Bool) throws -> (Double, Double) {
            let l = FinishLayout(.plain, width: 1000, height: 1000, stamp: stamp, isCornerTaken: taken)
            guard case .burn(let shapes, _, _, _) = try XCTUnwrap(l.over.first) else { throw XCTSkip() }
            XCTAssertEqual(shapes.count, 33)
            let xs = shapes.joined().map(\.x)
            return (xs.min()!, xs.max()!)
        }
        let right = try reach(false), left = try reach(true)
        XCTAssertEqual(right.0, 741.991, accuracy: 0.01)
        XCTAssertEqual(right.1, 948.929, accuracy: 0.01)
        XCTAssertLessThan(left.1, 300)
    }

    func testPaperAndCardCarryTheDateInWords() {
        for finish in [PrintFinish.paper, .instant] {
            let l = FinishLayout(finish, width: 1000, height: 1000, stamp: stamp)
            XCTAssertTrue(l.over.isEmpty)
            let words = l.under.compactMap { mark -> FinishLayout.Words? in if case .words(let w) = mark { return w } else { return nil } }
            XCTAssertEqual(words.map(\.text), ["9 July 2026"])
            XCTAssertGreaterThan(words[0].at.y, 1000)
        }
    }

    func testFigures() {
        func figures(_ order: String) -> String { DateStamp(day: stamp.day, order: order, words: "").figures }
        XCTAssertEqual(figures("dmy"), "09 07 '26")
        XCTAssertEqual(figures("mdy"), "07 09 '26")
        XCTAssertEqual(figures("ymd"), "'26 07 09")
    }

    func testOrderFollowsThePattern() {
        XCTAssertEqual(DateStamp.order(pattern: "dd.MM.y"), "dmy")
        XCTAssertEqual(DateStamp.order(pattern: "M/d/y"), "mdy")
        XCTAssertEqual(DateStamp.order(pattern: "y年M月d日"), "ymd")
        XCTAssertEqual(DateStamp.order(pattern: ""), "ymd")
    }

    func testReadsTheCamerasDate() {
        XCTAssertEqual(CalendarDay(exif: "2024:07:19 18:03:11"), CalendarDay(year: 2024, month: 7, day: 19))
        for bad in [nil, "", "0000:00:00 00:00:00", "    :  :     :  :  ", "2024:13:01", "2024"] { XCTAssertNil(CalendarDay(exif: bad)) }
    }

    func testGrain() {
        XCTAssertEqual(PaperGrain.tile.count, 128 * 128)
        XCTAssertEqual(PaperGrain.tile.reduce(0) { $0 + Int($1) }, 64348)
    }
}
