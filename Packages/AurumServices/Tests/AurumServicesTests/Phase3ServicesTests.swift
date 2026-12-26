import XCTest
@testable import AurumServices
import AurumCore

final class Phase3ServicesTests: XCTestCase {
    func tempDir() -> URL {
        FileManager.default.temporaryDirectory.appendingPathComponent("aurum-p3-\(UUID().uuidString)", isDirectory: true)
    }

    func testCatalogUpdaterWithoutURLDoesNothing() async {
        let updater = CatalogUpdater(manifestURL: nil, appVersion: SemanticVersion(1), directory: tempDir())
        let configured = await updater.isConfigured
        XCTAssertFalse(configured)
        do {
            _ = try await updater.update()
            XCTFail("expected notConfigured")
        } catch {
            XCTAssertEqual(error as? CatalogUpdater.UpdateError, .notConfigured)
        }
    }

    func testSHA256Hex() {
        XCTAssertEqual(CatalogUpdater.sha256Hex(Data("abc".utf8)), "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }
}
