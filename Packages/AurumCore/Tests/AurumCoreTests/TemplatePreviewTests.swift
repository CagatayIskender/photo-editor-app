import XCTest
@testable import AurumCore

final class TemplatePreviewTests: XCTestCase {
    private let template = TemplateDefinition(
        id: "t", name: "T", tagline: "", tier: .free,
        slots: [TemplateSlot(beats: 2), TemplateSlot(beats: 2, transition: .slide(duration: 0.5)), TemplateSlot(beats: 1)],
        bpm: 60, intro: BookendEffect(presetID: "curtain", duration: 2)
    )

    func testCutsWhereTheTemplateCuts() throws {
        let preview = try XCTUnwrap(TemplatePreview(template: template, pictureCount: 2))
        XCTAssertEqual(preview.duration, 5, accuracy: 1e-9)
        XCTAssertEqual(preview.frame(at: 1.4).picture, 0)
        let sliding = preview.frame(at: 1.75)
        XCTAssertEqual(sliding.picture, 1)
        XCTAssertEqual(sliding.outgoing, 0)
        XCTAssertEqual(sliding.progress, 0.5, accuracy: 1e-9)
        XCTAssertEqual(sliding.transition, .slide(duration: 0.5))
        XCTAssertNil(preview.frame(at: 2.5).outgoing)
        XCTAssertEqual(preview.frame(at: 1.75 + preview.duration), sliding)
    }

    func testEveryShippedTemplateDrawsAtEveryMoment() throws {
        let data = try Data(contentsOf: TestSupport.repoRoot.appendingPathComponent("Content/templates.json"))
        for template in try JSONDecoder().decode([TemplateDefinition].self, from: data) {
            let preview = try XCTUnwrap(TemplatePreview(template: template, pictureCount: 4))
            for t in stride(from: 0, to: preview.duration * 1.5, by: 0.05) {
                let frame = preview.frame(at: t)
                XCTAssertTrue((0..<4).contains(frame.picture) && (1.0...1.09).contains(frame.scale), template.id)
            }
        }
    }
}
