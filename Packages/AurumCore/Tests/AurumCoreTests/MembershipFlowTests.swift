import XCTest
@testable import AurumCore

final class MembershipFlowTests: XCTestCase {
    private var calendar: Calendar {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(secondsFromGMT: 3 * 3600)!
        return c
    }

    private func day(_ y: Int, _ m: Int, _ d: Int, _ hour: Int = 12, _ minute: Int = 0) -> Date {
        calendar.date(from: DateComponents(year: y, month: m, day: d, hour: hour, minute: minute))!
    }

    private func pearls() -> Overlay { Overlay(content: .sticker(StickerOverlay(stickerID: "pearls", tier: .member))) }

    // MARK: Trial

    func testAWeekOfTrialRemindsOnDayFive() {
        let t = TrialTimeline(startsAt: day(2026, 12, 26, 14), days: 7, calendar: calendar)
        XCTAssertEqual(t.endsAt, day(2027, 1, 2, 14))
        XCTAssertEqual(t.reminderAt, day(2026, 12, 31, 14))
        XCTAssertEqual(t.reminderDay, 5)
    }

    func testThreeDaysRemindTheNextDayAndShorterTrialsDoNot() {
        XCTAssertEqual(TrialTimeline(startsAt: day(2026, 12, 26), days: 3, calendar: calendar).reminderDay, 1)
        for days in 1...2 { XCTAssertNil(TrialTimeline(startsAt: day(2026, 12, 26), days: days, calendar: calendar).reminderAt) }
    }

    func testRemindersKeepToWakingHoursAndLeaveTimeToCancel() throws {
        for hour in 0..<24 {
            let t = TrialTimeline(startsAt: day(2026, 12, 26, hour, 59), days: 7, calendar: calendar)
            let at = try XCTUnwrap(t.reminderAt)
            let parts = calendar.dateComponents([.day, .hour, .minute], from: at)
            XCTAssertEqual(parts.day, 31)
            XCTAssertTrue((10...19).contains(parts.hour!) || (parts.hour == 20 && parts.minute == 0))
            XCTAssertGreaterThanOrEqual(t.endsAt.timeIntervalSince(at), 36 * 3600)
        }
    }

    // MARK: The free way out

    func testTheFreeAlternativeKeepsTheEditAndSwapsTheLook() throws {
        let catalog = try TestSupport.shippedCatalog()
        var doc = TestSupport.document()
        doc.crop.quarterTurns = 1
        doc.applyLook("film-analog.slide-night", intensity: 0.6)
        doc.adjustments = { var a = AdjustmentSet(); a.exposure = 0.2; return a }()
        doc.addOverlay(pearls())
        let free = try XCTUnwrap(ExportGate.freeAlternative(for: doc, catalog: catalog))
        XCTAssertEqual(free.replaced.id, "film-analog.slide-night")
        XCTAssertEqual(free.look.tier, .free)
        XCTAssertEqual(free.document.lookApplications.map(\.lookID), [free.look.id])
        XCTAssertEqual(free.document.lookApplications.first?.intensity, 0.6)
        XCTAssertEqual(free.document.adjustments, doc.adjustments)
        XCTAssertEqual(free.document.crop, doc.crop)
        XCTAssertTrue(free.document.overlays.isEmpty)
        XCTAssertEqual(free.leftOut, [.sticker(id: "pearls")])
    }

    func testEveryMemberLookHasAFreeAlternative() throws {
        let catalog = try TestSupport.shippedCatalog()
        for look in catalog.looks where look.tier == .member {
            XCTAssertNotNil(look.nearestFree, look.id)
            var doc = TestSupport.document()
            doc.applyLook(look.id)
            let free = try XCTUnwrap(ExportGate.freeAlternative(for: doc, catalog: catalog))
            XCTAssertEqual(ExportGate.decision(for: free.document, entitlement: .free, catalog: catalog), .allowed(watermark: true, maxPixelSize: 2048))
        }
    }

    // MARK: The rest of the roll

    func testALookCarriesOverButACropDoesNot() {
        var doc = TestSupport.document()
        doc.crop.quarterTurns = 1
        doc.applyLook("film-analog.linen", intensity: 0.7)
        doc.retouch = RetouchSettings(global: .natural)
        doc.addOverlay(pearls())
        let source = SourceAsset(localIdentifier: "asset-2", pixelSize: PixelSize(width: 3000, height: 4000))
        let frame = Roll.frame(of: doc, source: source)
        XCTAssertEqual(frame.source, source)
        XCTAssertEqual(frame.lookApplications, doc.lookApplications)
        XCTAssertEqual(frame.crop, .identity)
        XCTAssertTrue(frame.overlays.isEmpty)
        XCTAssertEqual(frame.operations.count, 1)
        XCTAssertNotEqual(frame.id, doc.id)
    }

    func testAnEditWithNothingToCarryOffersNoRoll() {
        var doc = TestSupport.document()
        doc.crop.quarterTurns = 1
        XCTAssertFalse(Roll.canContinue(doc))
        doc.applyLook("film-analog.linen")
        XCTAssertTrue(Roll.canContinue(doc))
        doc.setActiveLookIntensity(0)
        XCTAssertFalse(Roll.canContinue(doc))
    }

    func testSuggestionsComeFromTheSameDayNearestFirst() {
        let printed = day(2026, 12, 20, 12)
        let photos = [day(2026, 12, 25), day(2026, 12, 20, 18), day(2026, 12, 20, 11), day(2026, 12, 19)]
        let same = Roll.suggestions(for: printed, from: photos, date: { $0 }, limit: 10, calendar: calendar)
        XCTAssertTrue(same.sameDay)
        XCTAssertEqual(same.photos, [photos[2], photos[1]])
        let recent = Roll.suggestions(for: day(2020, 1, 1), from: photos, date: { $0 }, limit: 2, calendar: calendar)
        XCTAssertFalse(recent.sameDay)
        XCTAssertEqual(recent.photos, Array(photos.prefix(2)))
    }

    func testPrintRecordsRoundTrip() throws {
        let record = PrintRecord(documentID: UUID(), lookID: "film-analog.linen", width: 1638, height: 2048, rollID: UUID())
        let encoder = JSONEncoder(), decoder = JSONDecoder()
        encoder.dateEncodingStrategy = .iso8601
        decoder.dateDecodingStrategy = .iso8601
        XCTAssertEqual(try decoder.decode(PrintRecord.self, from: encoder.encode(record)), record)
    }
}
