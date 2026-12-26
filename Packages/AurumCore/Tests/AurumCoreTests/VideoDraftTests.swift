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
}
