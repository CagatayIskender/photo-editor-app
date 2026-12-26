import XCTest

/// The core promise: import, apply a look and export in under ten seconds.
final class AurumUITests: XCTestCase {
    func testImportApplyExportUnderTenSeconds() throws {
        let app = XCUIApplication()
        app.launchArguments += ["-uiTesting"]
        app.launch()

        let start = Date()
        var last = start
        var timings: [String] = []
        func mark(_ step: String) {
            let now = Date()
            let line = String(format: "%@ %.2fs (total %.2fs)", step, now.timeIntervalSince(last), now.timeIntervalSince(start))
            print("AURUM-TIMING " + line)
            timings.append(line)
            last = now
        }
        // A first launch asks for a photo right away; later ones start from the "+".
        let first = app.buttons["onboarding.primary"]
        let create = app.buttons["tab.create"]
        if first.waitForExistence(timeout: 5) {
            first.tap()
        } else {
            XCTAssertTrue(create.waitForExistence(timeout: 5), "No way to a photo. Screen:\n\(app.debugDescription)")
            create.tap()
        }
        mark("photo asked for")
        let cell = app.buttons["picker.cell.0"]
        XCTAssertTrue(cell.waitForExistence(timeout: 3), "No picker cell. Screen:\n\(app.debugDescription)")
        mark("picker shown")
        // The promise is measured from choosing a photo to having it saved.
        let importStart = Date()
        cell.tap()
        let frame = app.buttons["sheet.frame.0"]
        XCTAssertTrue(frame.waitForExistence(timeout: 4), "No six frames. Screen:\n\(app.debugDescription)")
        mark("six frames shown")
        frame.tap()
        let keep = app.buttons["sheet.keep"]
        XCTAssertTrue(keep.waitForExistence(timeout: 3), "No keep button. Screen:\n\(app.debugDescription)")
        keep.tap()
        let export = app.buttons["studio.export"]
        XCTAssertTrue(export.waitForExistence(timeout: 3), "No Studio export button. Screen:\n\(app.debugDescription)")
        mark("studio shown")
        // Export unlocks once the photo has loaded and its look is on,
        // as a person would see. The 10-second budget below still counts it.
        let enabled = expectation(for: NSPredicate(format: "isEnabled == true"), evaluatedWith: export)
        wait(for: [enabled], timeout: 6)
        mark("export enabled")
        export.tap()
        let save = app.buttons["export.save"]
        XCTAssertTrue(save.waitForExistence(timeout: 3), "No export save button. Screen:\n\(app.debugDescription)")
        mark("export sheet shown")
        save.tap()
        XCTAssertTrue(app.staticTexts["Saved to Photos"].waitForExistence(timeout: 6), "Not saved. Screen:\n\(app.debugDescription)")
        mark("saved")
        XCTAssertLessThan(Date().timeIntervalSince(importStart), 10, "Steps: " + timings.joined(separator: "; "))
    }
}
