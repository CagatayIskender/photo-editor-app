import XCTest
@testable import AurumCore

/// The numbers here are the same in Android's `FineColourTest`.
final class FineColourTests: XCTestCase {
    private func colour(_ a: AdjustmentSet, _ r: Double, _ g: Double, _ b: Double) throws -> [Double] {
        // One cell of a cube fine enough to hold the colour exactly.
        if ColorCube.make(for: a, dimension: 2) == nil { return [r, g, b] }
        let dimension = 21
        let cube = try XCTUnwrap(ColorCube.make(for: a, dimension: dimension))
        let i = [r, g, b].map { Int(($0 * Double(dimension - 1)).rounded()) }
        let k = ((i[2] * dimension + i[1]) * dimension + i[0]) * 4
        return cube[k..<k + 3].map(Double.init)
    }

    func testEveryControlIsInOneGroup() {
        let all = AdjustmentGroup.allCases.flatMap(\.controls)
        XCTAssertEqual(all.count, AdjustmentControl.allCases.count)
        XCTAssertEqual(Set(all), Set(AdjustmentControl.allCases))
        XCTAssertEqual(Set(AdjustmentGroup.allCases.flatMap(\.tools)), Set(ColourTool.allCases))
    }

    func testBandsShareEveryHueAndNoMore() {
        for hue in 0..<360 {
            let sum = HSLAdjustments.Band.allCases.reduce(0) { $0 + ColorCube.weight(hue: Double(hue), of: $1) }
            XCTAssertEqual(sum, 1, accuracy: 1e-9)
        }
        for band in HSLAdjustments.Band.allCases {
            for other in HSLAdjustments.Band.allCases {
                XCTAssertEqual(ColorCube.weight(hue: ColorCube.centre(of: band), of: other), band == other ? 1 : 0, accuracy: 1e-9)
            }
        }
        XCTAssertEqual(ColorCube.weight(hue: 330, of: .magenta), 20.0 / 27, accuracy: 1e-9)
    }

    func testChangingRedLeavesOrangeSkinAlone() {
        var hsl = HSLAdjustments()
        hsl[.red] = .init(hue: 1, saturation: -1, luminance: 1)
        let skin = ColorCube.rgb(hue: 30, saturation: 0.45, lightness: 0.6)
        let out = ColorCube.applyHSL(skin.0, skin.1, skin.2, hsl)
        XCTAssertEqual(out.0, skin.0, accuracy: 1e-9)
        XCTAssertEqual(out.1, skin.1, accuracy: 1e-9)
        XCTAssertEqual(out.2, skin.2, accuracy: 1e-9)
    }

    func testLightnessKeepsColourAndSparesGreys() {
        var hsl = HSLAdjustments()
        hsl[.blue] = .init(luminance: 1)
        let sky = ColorCube.applyHSL(0.45, 0.62, 0.92, hsl)
        XCTAssertGreaterThan(sky.0, 0.45)
        XCTAssertGreaterThan(sky.2 - sky.0, 0.1, "lighter, not white")
        XCTAssertEqual(ColorCube.applyHSL(0.93, 0.94, 0.96, hsl).0, 0.93, accuracy: 0.01)
    }

    func testTouchedColourFindsItsBand() {
        XCTAssertEqual(ColorCube.band(0.3, 0.45, 0.85), .blue)
        XCTAssertEqual(ColorCube.band(0.85, 0.62, 0.5), .orange)
        XCTAssertEqual(ColorCube.band(0.2, 0.5, 0.2), .green)
        XCTAssertEqual(ColorCube.band(0.8, 0.1, 0.12), .red)
        XCTAssertNil(ColorCube.band(0.5, 0.51, 0.52))
    }

    func testCurveIsSmoothAndNeverOvershoots() {
        for shape in CurveShape.allCases {
            let curve = ToneCurveSampler(shape.points)
            for p in shape.points { XCTAssertEqual(curve.value(p.x), p.y, accuracy: 1e-9) }
            let ys = (0...200).map { curve.value(Double($0) / 200) }
            let steps = zip(ys, ys.dropFirst()).map { $1 - $0 }
            XCTAssertTrue(steps.allSatisfy { $0 >= -1e-12 })
            XCTAssertTrue(zip(steps, steps.dropFirst()).allSatisfy { abs($1 - $0) < 0.0012 }, "\(shape) has a kink")
        }
        let bump = ToneCurveSampler([CurvePoint(x: 0.25, y: 0.8), CurvePoint(x: 0.5, y: 0.3)])
        for i in 25...50 { XCTAssertTrue((0.3...0.8).contains(bump.value(Double(i) / 100))) }
        XCTAssertEqual(ToneCurveSampler(CurveShape.soft.points).value(0.15), 0.108, accuracy: 1e-9)
    }

    func testHandlesMoveSaveAndComeBack() {
        let rest = CurveHandles(saved: [])
        XCTAssertTrue(rest.saved.isEmpty)
        let lifted = rest.setting(.shadows, to: 0.12)
        XCTAssertEqual(lifted.amount(.shadows), 0.12, accuracy: 1e-9)
        XCTAssertEqual(CurveHandles(saved: lifted.saved), lifted)
        XCTAssertTrue(lifted.setting(.shadows, to: 0).saved.isEmpty)
        XCTAssertEqual(rest.setting(.blacks, to: -0.1).points[0], CurvePoint(x: 0.1, y: 0))
        XCTAssertEqual(rest.setting(.blacks, to: 0.1).points[0], CurvePoint(x: 0, y: 0.1))
        XCTAssertEqual(rest.setting(.whites, to: -0.1).points[4], CurvePoint(x: 1, y: 0.9))
        XCTAssertEqual(rest.setting(.whites, to: 0.1).points[4], CurvePoint(x: 0.9, y: 1))
        XCTAssertEqual(rest.moving(.shadows, x: 0.9, y: 0.3).points[1].x, 0.45, accuracy: 1e-9)
        XCTAssertEqual(rest.setting(.blacks, to: -0.5).points[0].x, 0.2, accuracy: 1e-9)
        for zone in CurveHandles.Zone.allCases { XCTAssertTrue(rest.range(zone).contains(0)) }
        XCTAssertTrue(rest.moving(.midtones, x: 0.6, y: 0.6).settled.isEmpty)
        XCTAssertEqual(CurveHandles(saved: [CurvePoint(x: 0.5, y: 0.7)]).points[2].y, 0.7, accuracy: 1e-9)
    }

    func testToningStartsFromAPairAndKeepsItsBalance() {
        let first = SplitToning().withStrength(0.35)
        XCTAssertTrue(TonePair.tealAmber.isIn(first))
        XCTAssertEqual(first.strength, 0.35, accuracy: 1e-9)
        let half = TonePair.blueGold.toning.withStrength(0.175)
        XCTAssertEqual(half.highlightSaturation, 0.14, accuracy: 1e-9)
        XCTAssertTrue(TonePair.blueGold.isIn(half.withStrength(0).withStrength(0.5)))
        XCTAssertEqual(SplitToning().withShadowHue(200).shadowSaturation, SplitToning.firstTint)
        XCTAssertFalse(TonePair.sepia.isIn(TonePair.sepia.toning.withStrength(0)))
    }

    func testEachToolResetsOnlyItself() {
        var all = AdjustmentSet()
        all.exposure = 0.3
        all.hsl[.blue] = .init(hue: 0.2)
        all.curves.master = CurveShape.deep.points
        all.splitToning = TonePair.sepia.toning
        for tool in ColourTool.allCases {
            XCTAssertTrue(tool.isChanged(in: all))
            var left = all
            tool.reset(&left)
            XCTAssertFalse(tool.isChanged(in: left))
            XCTAssertEqual(left.exposure, 0.3)
            XCTAssertTrue(ColourTool.allCases.filter { $0 != tool }.allSatisfy { $0.isChanged(in: left) })
        }
    }

    /// The same edit gives these colours on both platforms.
    func testReferenceColours() throws {
        var a = AdjustmentSet()
        a.hsl[.orange] = .init(hue: 0.2, saturation: 0.3, luminance: -0.2)
        a.hsl[.blue] = .init(hue: -0.4, saturation: 0.25, luminance: 0.3)
        a.curves.master = CurveShape.soft.points
        a.curves.blue = [CurvePoint(x: 0, y: 0.08), CurvePoint(x: 0.5, y: 0.52)]
        a.splitToning = TonePair.tealAmber.toning
        let expected: [([Double], [Double])] = [
            ([0.8, 0.6, 0.45], [0.885341, 0.587197, 0.267265]),
            ([0.3, 0.5, 0.85], [0.353711, 0.724277, 0.930573]),
            ([0.1, 0.1, 0.1], [0, 0.117815, 0.212212])
        ]
        for (input, want) in expected {
            let out = try colour(a, input[0], input[1], input[2])
            for i in 0..<3 { XCTAssertEqual(out[i], want[i], accuracy: 1e-5) }
        }
    }
}
