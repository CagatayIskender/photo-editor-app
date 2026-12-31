import XCTest
import AurumCore
@testable import AurumServices

final class PhotoAutosaveTests: XCTestCase {
    private let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    private let photo = EditDocument(source: SourceAsset(localIdentifier: "photo", pixelSize: PixelSize(width: 80, height: 60)))

    override func tearDownWithError() throws {
        try? FileManager.default.removeItem(at: directory)
    }

    func testPictureFailureStillSavesTheDocument() async throws {
        let store = FileDraftStore(directory: directory)
        let picture = directory.appendingPathComponent("\(photo.id.uuidString).jpg")
        try FileManager.default.createDirectory(at: picture, withIntermediateDirectories: true)
        try Data([1]).write(to: picture.appendingPathComponent("occupied"))
        try await store.save(photo, thumbnailJPEG: Data([2]))
        let saved = try await store.load(id: photo.id)
        XCTAssertEqual(saved.id, photo.id)
        XCTAssertTrue(FileManager.default.fileExists(atPath: picture.appendingPathComponent("occupied").path))
    }

    func testFailedDocumentWriteThrowsAndCanRetry() async throws {
        let store = FileDraftStore(directory: directory)
        try Data([1]).write(to: directory)
        do {
            try await store.save(photo, thumbnailJPEG: nil)
            XCTFail("A file in place of the draft directory should prevent saving")
        } catch {
            XCTAssertEqual(try Data(contentsOf: directory), Data([1]))
        }
        try FileManager.default.removeItem(at: directory)
        try await store.save(photo, thumbnailJPEG: nil)
        let saved = try await store.load(id: photo.id)
        XCTAssertEqual(saved.id, photo.id)
    }
}
