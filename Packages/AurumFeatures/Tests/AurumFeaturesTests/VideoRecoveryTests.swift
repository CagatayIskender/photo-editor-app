import UIKit
import XCTest
@testable import AurumFeatures
import AurumCore
import AurumServices

@MainActor
final class VideoRecoveryTests: XCTestCase {
    func testDeletingAnEditedCopyLeavesTheOriginalAndSharedPhotoRecoverable() async throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("aurum-test-\(UUID().uuidString)")
        let deps = AppDependencies.sample(catalog: try StudioViewModelTests.catalog(), directory: folder)
        let picked = folder.appendingPathComponent("Picked")
        try FileManager.default.createDirectory(at: picked, withIntermediateDirectories: true)
        let shared = picked.appendingPathComponent("shared.jpg")
        let missing = picked.appendingPathComponent("missing.jpg")
        let image = UIGraphicsImageRenderer(size: CGSize(width: 80, height: 60)).image { _ in }
        let jpeg = try XCTUnwrap(image.jpegData(compressionQuality: 0.9))
        try jpeg.write(to: shared)
        let clips = [missing, shared].map {
            Clip.photo(SourceAsset(localIdentifier: MediaFiles.identifier(for: $0), pixelSize: PixelSize(width: 80, height: 60)))
        }
        let original = VideoDraft(project: VideoProject(clips: clips), selectedClipID: clips[1].id)
        try await deps.videoDrafts.save(original)
        let app = AppModel(deps: deps)
        await app.start()
        await app.openVideoDraft(id: original.id)
        XCTAssertNil(app.flow)
        let prompt = try XCTUnwrap(app.recovery)
        XCTAssertEqual(prompt.missingCount, 1)
        await app.acceptRecovery(prompt)
        guard case .video(let model)? = app.flow else { return XCTFail() }
        let copy = try await deps.videoDrafts.load(id: model.project.id)
        XCTAssertNotEqual(copy.id, original.id)
        XCTAssertEqual(copy.project.clips, [clips[1]])
        model.setAspect(.square)
        app.closeVideoEditor()
        await model.draftIsWritten()
        app.removeDraft(id: copy.id)
        await app.finishRemoving()

        let later = AppModel(deps: deps)
        await later.start()
        XCTAssertEqual(later.videoDrafts.map(\.id), [original.id])
        XCTAssertTrue(FileManager.default.fileExists(atPath: shared.path))
        await later.openVideoDraft(id: original.id)
        let retry = try XCTUnwrap(later.recovery)
        try jpeg.write(to: missing)
        await later.retryRecovery(retry)
        guard case .video(let restored)? = later.flow else { return XCTFail() }
        XCTAssertEqual(restored.project, original.project)
        later.closeVideoEditor()
    }
}
