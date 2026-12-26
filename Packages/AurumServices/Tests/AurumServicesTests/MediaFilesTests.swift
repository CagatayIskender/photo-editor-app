import UIKit
import XCTest
@testable import AurumServices
import AurumCore

final class MediaFilesTests: XCTestCase {
    private var folder: URL!
    private var files: MediaFiles!

    override func setUpWithError() throws {
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("aurum files \(UUID().uuidString)")
        files = MediaFiles(documents: folder)
    }

    override func tearDownWithError() throws {
        try? FileManager.default.removeItem(at: folder)
    }

    private func photo(width: CGFloat = 40, height: CGFloat = 30) throws -> Data {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format).image { _ in }
        return try XCTUnwrap(image.jpegData(compressionQuality: 0.9))
    }

    func testACaptureIsReadBackByItsIdentifier() async throws {
        let data = try photo()
        let file = try await files.keepCapture(data, fileExtension: "jpg")
        let identifier = MediaFiles.identifier(for: file)
        XCTAssertEqual(MediaFiles.url(from: identifier)?.path, file.path)
        XCTAssertEqual(try Data(contentsOf: file), data)
        XCTAssertEqual(MediaFiles.photoSize(at: file), PixelSize(width: 40, height: 30))
        let isThere = await LivePhotoLibrary().contains(identifier)
        XCTAssertTrue(isThere)
        XCTAssertNil(MediaFiles.url(from: "B84E8479-475C-4727-A4A4-B77AA9980897/L0/001"))
    }

    func testTidyingNeverDeletesTheOnlyCopyOfACapture() async throws {
        let only = try await files.keepCapture(photo(), fileExtension: "jpg")
        let edited = try await files.keepCapture(photo(), fileExtension: "jpg")
        let saved = try await files.keepCapture(photo(), fileExtension: "jpg")
        let copy = try files.newPicked(fileExtension: "jpg")
        try photo().write(to: copy)
        files.release(edited)
        files.release(saved)
        // Release is for captures; a copy goes when no edit needs it.
        files.release(copy)

        let all = files.all()
        XCTAssertEqual(Set(all.map(\.lastPathComponent)), Set([only, edited, saved, copy].map(\.lastPathComponent)))
        let orphans = files.tidy(all, needed: [edited.lastPathComponent, copy.lastPathComponent])
        XCTAssertEqual(orphans.map(\.lastPathComponent), [only.lastPathComponent])
        XCTAssertEqual(Set(files.all().map(\.lastPathComponent)), Set([only, edited, copy].map(\.lastPathComponent)))

        _ = files.tidy(files.all(), needed: [])
        XCTAssertEqual(files.all().map(\.lastPathComponent), [only.lastPathComponent])
    }

    func testDraftsSayWhichFilesTheyNeed() async throws {
        let store = FileDraftStore(directory: folder.appendingPathComponent("Drafts"), catalog: nil)
        let none = try await store.mentioned(["a.heic"])
        XCTAssertTrue(none.isEmpty)
        let file = try await files.keepCapture(photo(), fileExtension: "jpg")
        try await store.save(EditDocument(source: SourceAsset(localIdentifier: MediaFiles.identifier(for: file), pixelSize: PixelSize(width: 40, height: 30))), thumbnailJPEG: nil)
        let needed = try await store.mentioned([file.lastPathComponent, "a.heic"])
        XCTAssertEqual(needed, [file.lastPathComponent])
    }
}
