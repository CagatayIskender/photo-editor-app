import XCTest
@testable import AurumCore

final class VideoDraftTests: XCTestCase {
    private func photo(_ name: String) -> Clip {
        Clip.photo(SourceAsset(localIdentifier: name, pixelSize: PixelSize(width: 1200, height: 1500)))
    }

    func testReopensExactlyAsLeft() throws {
        var second = photo("b")
        second.transitionIn = .slide(duration: 0.4)
        let project = VideoProject(
            clips: [photo("a"), second], aspect: .square,
            layers: [TimedLayer(overlay: Overlay(content: .text(TextOverlay(text: "Işık"))), start: 0.5, end: 2)],
            music: MusicSelection(source: .imported(fileName: "song.m4a"), title: "song"),
            intro: BookendEffect(presetID: "curtain", duration: 1.5, title: "İzmir"), templateID: "t"
        )
        let draft = VideoDraft(project: project, playhead: 2.25, selectedClipID: second.id)
        XCTAssertEqual(try VideoDraft.decode(from: draft.encoded()), draft)
    }

    func testMissingMediaIsLeftOut() {
        var second = photo("b")
        second.transitionIn = .dissolve(duration: 0.5)
        let first = photo("a")
        let draft = VideoDraft(project: VideoProject(clips: [first, second, photo("a")]), selectedClipID: first.id)
        XCTAssertEqual(draft.mediaIdentifiers, ["a", "b"])
        let left = draft.without(["a"])
        XCTAssertEqual(left.project.clips.map(\.id), [second.id])
        XCTAssertEqual(left.project.clips[0].transitionIn, .cut)
        XCTAssertNil(left.selectedClipID)
        XCTAssertEqual(draft.without([]), draft)
    }

    func testRecoveryKeepsSurvivingClipsAndLeavesTheOriginalAlone() throws {
        var clip = photo("b")
        clip.speed = 1.5
        var last = photo("c")
        last.transitionIn = .slide(duration: 0.4)
        let project = VideoProject(
            clips: [photo("gone"), clip, photo("gone"), last],
            intro: BookendEffect(presetID: "curtain", duration: 1.5, title: "İzmir"), templateID: "t"
        )
        let original = VideoDraft(project: project, playhead: 1.25, selectedClipID: last.id)
        let bytes = try original.encoded()
        guard case .partial(let count, let makeCopy) = original.recovery(missing: ["gone"]) else { return XCTFail() }
        XCTAssertEqual(count, 2)
        XCTAssertEqual(try original.encoded(), bytes)
        let copy = makeCopy()
        XCTAssertEqual(try VideoDraft.decode(from: copy.encoded()), copy)
        XCTAssertNotEqual(copy.project.id, original.id)
        var expected = project
        expected.id = copy.id
        expected.createdAt = copy.project.createdAt
        expected.modifiedAt = copy.project.modifiedAt
        expected.clips = [clip, last]
        XCTAssertEqual(copy.project, expected)
        XCTAssertEqual(copy.selectedClipID, last.id)
        XCTAssertEqual(copy.playhead, original.playhead)
        guard case .unavailable = original.recovery(missing: original.mediaIdentifiers),
              case .complete(let restored) = original.recovery(missing: []) else { return XCTFail() }
        XCTAssertEqual(try restored.encoded(), bytes)
    }
}
