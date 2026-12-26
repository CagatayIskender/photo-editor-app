import AVFoundation
import CoreImage
import UIKit
import XCTest
import AurumCore
import AurumServices
@testable import AurumFeatures

/// Sharing and playing from the Vault: asks for the library once, and says why when nothing opens.
@MainActor
final class PrintReadingTests: XCTestCase {
    private func makeApp(_ library: ScriptedLibrary) throws -> AppModel {
        var deps = AppDependencies.sample(catalog: try StudioViewModelTests.catalog())
        deps.photos = library
        return AppModel(deps: deps)
    }

    private let photo = PrintRecord(assetID: "a", width: 4, height: 5)
    private let video = PrintRecord(kind: PrintRecord.video, assetID: "a", width: 4, height: 5)

    func testAsksOnceAndOpens() async throws {
        let library = ScriptedLibrary()
        let app = try makeApp(library)
        let file = await app.file(of: photo)
        XCTAssertEqual(file?.lastPathComponent, "a")
        let asset = await app.video(of: video)
        XCTAssertNotNil(asset)
        XCTAssertEqual(library.asked, 1)
        XCTAssertNil(app.notice)
    }

    func testPrintWithoutALibraryItemAsksNothing() async throws {
        let library = ScriptedLibrary()
        let app = try makeApp(library)
        let file = await app.file(of: PrintRecord(width: 4, height: 5))
        XCTAssertNil(file)
        XCTAssertEqual(library.asked, 0)
        XCTAssertNil(app.notice)
    }

    func testSaysWhyNothingOpens() async throws {
        let library = ScriptedLibrary()
        let app = try makeApp(library)
        var said: Set<String> = []
        func share(_ access: LibraryAccess, failure: PhotoLibraryError?) async {
            library.state = access
            library.failure = failure
            app.notice = nil
            let file = await app.file(of: photo)
            XCTAssertNil(file)
            XCTAssertNotNil(app.notice)
            app.notice.map { _ = said.insert($0) }
        }
        await share(.denied, failure: nil)
        await share(.limited, failure: .notFound)
        await share(.full, failure: .notFound)
        await share(.full, failure: .loadFailed)
        XCTAssertEqual(said.count, 4, "Each reason has its own words")
    }
}

private final class ScriptedLibrary: PhotoLibraryService, @unchecked Sendable {
    var state = LibraryAccess.notDetermined
    var failure: PhotoLibraryError?
    private(set) var asked = 0

    func access() -> LibraryAccess { state }
    func requestAccess() async -> LibraryAccess {
        asked += 1
        state = .full
        return state
    }
    func recentPhotos(limit: Int) async -> [LibraryPhoto] { [] }
    func thumbnail(for id: String, side: CGFloat) async -> UIImage? { nil }
    func image(for id: String, maxPixelSize: CGFloat?) async throws -> CIImage { throw PhotoLibraryError.notFound }
    func save(_ data: Data, fileExtension: String) async throws -> String? { "a" }
    func file(for id: String) async throws -> URL {
        if let failure { throw failure }
        return URL(fileURLWithPath: "/" + id)
    }
    func videoAsset(for id: String) async throws -> AVAsset {
        if let failure { throw failure }
        return AVURLAsset(url: URL(fileURLWithPath: "/" + id))
    }
}
