import XCTest
@testable import AurumCore

final class PhotoTouchTests: XCTestCase {
    private let source = PixelSize(width: 400, height: 300)
    private lazy var document = EditDocument(source: SourceAsset(localIdentifier: "photo-1", pixelSize: source))

    private func spot(_ x: Double, _ y: Double, radius: Double = 0.05) -> BrushMask {
        BrushMask(strokes: [BrushMask.Stroke(points: [NormalizedPoint(x: x, y: y)], radius: radius)])
    }

    func testBackgroundPhotoIsRequiredEvenIfItsIdentifierIsMissing() {
        XCTAssertTrue(PhotoTouch(.background, background: PhotoTouch.photoBackground, photo: "picked").requiresBackgroundPhoto)
        XCTAssertTrue(PhotoTouch(.background, background: PhotoTouch.photoBackground).requiresBackgroundPhoto)
        XCTAssertFalse(PhotoTouch(.background, background: "ivory").requiresBackgroundPhoto)
        XCTAssertFalse(PhotoTouch(.blur).requiresBackgroundPhoto)
    }

    func testTouchesAreCarriedOutInAFixedOrderAndOnlyRemovalsAddUp() {
        var doc = document
        doc.addTouch(PhotoTouch(.blur, amount: 0.4))
        doc.addTouch(PhotoTouch(.remove, mask: spot(0.2, 0.2)))
        doc.addTouch(PhotoTouch(.blur, amount: 0.7))
        doc.addTouch(PhotoTouch(.remove, mask: spot(0.8, 0.8)))
        XCTAssertEqual(doc.photoTouches.map(\.kind), [.remove, .remove, .blur])
        XCTAssertEqual(doc.photoTouches[0].mask?.strokes[0].points[0].x, 0.2)
        XCTAssertEqual(doc.touch(.blur)?.amount, 0.7)
        XCTAssertFalse(doc.isPristine)
        var replaced = doc
        replaced.addTouch(PhotoTouch(.background, background: "ivory"))
        XCTAssertNil(replaced.touch(.blur))
        doc.removeTouch(.blur)
        doc.removeTouch(.remove)
        XCTAssertEqual(doc, document)
    }

    func testDocumentsReadAndWriteAsBeforeAndAsOnAndroid() throws {
        let encoder = EditDocument.makeEncoder()
        let plain = try encoder.encode(document)
        XCTAssertFalse(String(decoding: plain, as: UTF8.self).contains("touches"))
        XCTAssertNil(try EditDocument.makeDecoder().decode(EditDocument.self, from: plain).touches)
        let android = #"{"amount":1,"kind":"remove","mask":{"polygons":[],"strokes":[{"isEraser":false,"points":[{"x":0.25,"y":0.5}],"radius":0.05}]}}"#
        let touch = try JSONDecoder().decode(PhotoTouch.self, from: Data(android.utf8))
        XCTAssertEqual(touch, PhotoTouch(.remove, mask: spot(0.25, 0.5)))
        var doc = document
        doc.addTouch(touch)
        XCTAssertEqual(try EditDocument.makeDecoder().decode(EditDocument.self, from: encoder.encode(doc)).touches, [touch])
    }

    func testLevellingTurnsTheHorizonFlatOnTheShownPhoto() {
        // Rising to the right: tilted 5 degrees counter-clockwise.
        var doc = document
        AutoFix.turn(.straighten, on: true, in: &doc, analysis: SceneAnalysis(horizonDegrees: 5))
        let left = CropFrame.sourcePoint(NormalizedPoint(x: 0, y: 0.5), crop: doc.crop, source: source)
        let right = CropFrame.sourcePoint(NormalizedPoint(x: 1, y: 0.5), crop: doc.crop, source: source)
        XCTAssertEqual((left.y - right.y) * 300 / ((right.x - left.x) * 400), tan(5 * Double.pi / 180), accuracy: 1e-9)
    }

    func testAPointOnTheCroppedPhotoIsFoundAgainBeforeTheCrop() {
        let crop = CropSpec(rect: NormalizedRect(x: 0.5, y: 0, width: 0.5, height: 0.5))
        XCTAssertEqual(CropFrame.sourcePoint(NormalizedPoint(x: 0.5, y: 0.5), crop: crop, source: source), NormalizedPoint(x: 0.75, y: 0.25))
        // One clockwise turn: the shown top right is the photo's top left.
        let turned = CropFrame.sourcePoint(NormalizedPoint(x: 1, y: 0), crop: CropSpec(quarterTurns: 1), source: source)
        XCTAssertEqual(turned.x, 0, accuracy: 1e-9)
        XCTAssertEqual(turned.y, 0, accuracy: 1e-9)
        XCTAssertEqual(CropFrame.sourcePoint(NormalizedPoint(x: 0.1, y: 0.3), crop: CropSpec(flipHorizontal: true), source: source).x, 0.9, accuracy: 1e-9)
        XCTAssertEqual(CropFrame.sourceLength(0.1, crop: crop, source: source), 0.1 * 200 / 300, accuracy: 1e-9)
    }

    func testEverySuggestionTurnsOnAndOffAgain() {
        let analysis = SceneAnalysis(luminance: 0.3, warmth: 0.2, horizonDegrees: -2.3, contrast: 0.15)
        for kind in AutoSuggestion.Kind.allCases {
            var doc = document
            XCTAssertFalse(AutoFix.isOn(kind, in: doc, analysis: analysis), "\(kind)")
            AutoFix.turn(kind, on: true, in: &doc, analysis: analysis)
            XCTAssertTrue(AutoFix.isOn(kind, in: doc, analysis: analysis), "\(kind)")
            AutoFix.turn(kind, on: false, in: &doc, analysis: analysis)
            XCTAssertTrue(doc.isPristine, "\(kind)")
        }
    }

    func testFixesChooseTheSameValuesAsAndroid() {
        let analysis = SceneAnalysis(luminance: 0.3, warmth: 0.05, contrast: 0.15)
        XCTAssertEqual(AutoFix.adjustments(for: .balanceColour, analysis: analysis)[.warmth]!, -0.43, accuracy: 1e-9)
        let enhance = AutoFix.adjustments(for: .enhance, analysis: analysis)
        XCTAssertEqual(enhance[.exposure]!, 0.3, accuracy: 1e-9)
        XCTAssertEqual(enhance[.contrast]!, 0.14, accuracy: 1e-9)
    }

    func testAFilledHoleIsAsGrainyAsTheGroundAroundIt() {
        let w = 160, h = 120
        var state: UInt64 = 7
        func random() -> Double {
            state = state &* 6364136223846793005 &+ 1442695040888963407
            return Double(state >> 33) / Double(1 << 31)
        }
        var bytes = [UInt8](repeating: 255, count: w * h * 4)
        for i in 0..<(w * h) {
            // Something on every side that no single copy could avoid.
            if i % w < 6 || i / w < 6 { continue }
            let v = UInt8(120 + (random() - 0.5) * 48)
            for k in 0..<3 { bytes[i * 4 + k] = v }
        }
        let mask = (0..<(w * h)).map { i -> Float in i % w >= 40 && (60...99).contains(i / w) ? 1 : 0 }
        let filled = Inpainter.fill(RGBAImageBuffer(rgba8: bytes, width: w, height: h), mask: mask).rgba8
        func roughness(_ rows: ClosedRange<Int>) -> Double {
            let v = rows.flatMap { y in (60...140).map { x in Double(filled[(y * w + x) * 4]) } }
            let mean = v.reduce(0, +) / Double(v.count)
            return (v.reduce(0) { $0 + ($1 - mean) * ($1 - mean) } / Double(v.count)).squareRoot()
        }
        XCTAssertEqual(roughness(65...95), roughness(20...50), accuracy: 5)
    }
}
