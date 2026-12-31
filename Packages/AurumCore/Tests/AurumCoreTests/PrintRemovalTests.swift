import XCTest
@testable import AurumCore

final class PrintRemovalTests: XCTestCase {
    func testOnlyTheLastPrintOfAFinishedEditNeedsConfirmation() {
        let edit = UUID()
        let print = PrintRecord(documentID: edit, width: 80, height: 60)
        let other = PrintRecord(documentID: edit, width: 80, height: 60)
        let unlinked = PrintRecord(width: 80, height: 60)
        XCTAssertNil(print.editToRemove(visible: [print, other], modifiedAt: print.createdAt))
        XCTAssertNil(print.editToRemove(visible: [print], modifiedAt: print.createdAt.addingTimeInterval(1)))
        XCTAssertNil(print.editToRemove(visible: [print], modifiedAt: nil))
        XCTAssertNil(unlinked.editToRemove(visible: [unlinked], modifiedAt: print.createdAt))
        XCTAssertEqual(print.editToRemove(visible: [print, unlinked], modifiedAt: print.createdAt), edit)
    }
}
