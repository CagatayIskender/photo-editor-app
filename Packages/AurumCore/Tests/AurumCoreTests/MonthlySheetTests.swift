import XCTest
@testable import AurumCore

final class MonthlySheetTests: XCTestCase {
    private let december = MonthStamp(year: 2026, month: 12)
    private let calendar: Calendar = {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(identifier: "Europe/Istanbul")!
        return c
    }()

    private func print(_ day: Int, _ look: String? = nil, document: UUID? = UUID(), kind: String = PrintRecord.photo) -> PrintRecord {
        PrintRecord(
            createdAt: calendar.date(from: DateComponents(year: 2026, month: 12, day: day, hour: 12))!,
            kind: kind, documentID: document, lookID: look, width: 1000, height: 1250
        )
    }

    private func sheet(_ prints: [PrintRecord]) -> MonthlySheet? { MonthlySheet(prints: prints, month: december, calendar: calendar) }

    func testNothingPrintedMeansNoSheet() {
        XCTAssertNil(sheet([]))
        XCTAssertNil(sheet([print(3, kind: PrintRecord.video)]))
        XCTAssertNil(MonthlySheet(prints: [print(3)], month: december.previous, calendar: calendar))
    }

    func testMonthsFollowTheLocalClock() {
        // 22:30 on 30 November in UTC is already December in Istanbul.
        var late = print(1)
        late.createdAt = Date(timeIntervalSince1970: 1_796_077_800)
        XCTAssertEqual(sheet([late])?.count, 1)
        var utc = calendar
        utc.timeZone = TimeZone(identifier: "UTC")!
        XCTAssertNil(MonthlySheet(prints: [late], month: december, calendar: utc))
    }

    func testAFullMonthIsSpreadOverNineFrames() throws {
        let prints = (1...28).map { print($0) }
        let sheet = try XCTUnwrap(sheet(prints.shuffled()))
        XCTAssertEqual(sheet.count, 28)
        XCTAssertEqual(Set(sheet.frames.map(\.id)).count, 9)
        XCTAssertEqual(sheet.frames.first, prints.first)
        XCTAssertEqual(sheet.frames.last, prints.last)
    }

    func testRepeatsOfOneEditOnlyFillEmptyPlaces() throws {
        let same = UUID()
        let repeats = (1...9).map { print($0, document: same) }
        let few = try XCTUnwrap(sheet(repeats + (10...14).map { print($0) }))
        XCTAssertEqual(few.frames.count, 9)
        XCTAssertEqual(few.frames.filter { $0.documentID != same }.count, 5)
        let plenty = try XCTUnwrap(sheet(repeats + (10...20).map { print($0) }))
        XCTAssertEqual(plenty.frames.filter { $0.documentID == same }.count, 1)
    }

    func testTopLookNeedsTwoUsesAndTiesGoToTheLatest() {
        XCTAssertNil(sheet([print(1, "a"), print(2, "b")])?.topLookID)
        XCTAssertEqual(sheet([print(1, "a"), print(2, "b"), print(3, "a"), print(4, "b")])?.topLookID, "b")
    }

    func testNoCountLeavesAHole() {
        for n in 1...9 {
            XCTAssertEqual(MonthlySheet.rows(n).reduce(0, +), n)
            let slots = MonthlySheet.slots(n, gap: 0.02)
            XCTAssertEqual(slots.count, n)
            for row in Dictionary(grouping: slots, by: \.y).values {
                XCTAssertEqual(row.map { $0.x + $0.width }.max() ?? 0, 1, accuracy: 1e-9)
            }
        }
    }

    func testTheOfferRunsFromTheLastDayIntoTheNextMonth() {
        XCTAssertNil(MonthlySheet.offered(today: DayStamp(year: 2026, month: 12, day: 30)))
        XCTAssertEqual(MonthlySheet.offered(today: DayStamp(year: 2026, month: 12, day: 31)), december)
        XCTAssertEqual(MonthlySheet.offered(today: DayStamp(year: 2027, month: 1, day: 10)), december)
        XCTAssertNil(MonthlySheet.offered(today: DayStamp(year: 2027, month: 1, day: 11)))
    }
}
