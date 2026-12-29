import XCTest
@testable import AurumCore

/// The same numbers are asserted in Android's LookOpticsTest.kt: both apps
/// must draw the same glass, air and tape. Change them only together.
final class LookOpticsTests: XCTestCase {
    private var lights: [Float] {
        var luma = [Float](repeating: 0.02, count: 120 * 90)
        for (x, y, v) in [(20, 30, Float(0.9)), (21, 30, 0.8), (70, 20, 0.6), (100, 70, 1)] { luma[y * 120 + x] = v }
        return luma
    }

    func testStarsMatchAndroid() {
        let stars = Optics.stars(luma: lights, width: 120, height: 90)
        XCTAssertEqual(stars.count, 3)
        XCTAssertEqual(stars[0].u, 0.8375, accuracy: 1e-9)
        XCTAssertEqual(stars[1].strength, 0.920042, accuracy: 1e-5)
        XCTAssertEqual(Optics.starPlane(stars, amount: 0.8, width: 160, height: 120).reduce(0) { $0 + Double($1) }, 81.6891346, accuracy: 0.01)
        // A bright wall is no star.
        XCTAssertTrue(Optics.stars(luma: [Float](repeating: 0.95, count: 1200), width: 40, height: 30).isEmpty)
    }

    func testShapesMatchAndroid() {
        XCTAssertEqual(Optics.facet(0.9, 0.2).index, 0)
        XCTAssertEqual(Optics.facet(0.9, 0.2).share, 1)
        XCTAssertEqual(Optics.facet(0.55, -0.45).index, 5)
        XCTAssertEqual(Optics.facet(0.55, -0.45).share, 0)
        XCTAssertEqual(Optics.ghost(0.8, 0.5, 0.4), 0.433971, accuracy: 1e-5)
        var o = LookOptics()
        o.mist = 0.2
        o.edgeBlur = 0.9
        XCTAssertEqual(Optics.mist(o, u: 0.1, v: 0.3), 0.565304, accuracy: 1e-5)
        for (shape, expected) in [0.4, 0.355556, 0.371868, 0.229076].enumerated() {
            XCTAssertEqual(Optics.veil(shape: shape, amount: 0.4, u: 0.2, v: 0.35), expected, accuracy: 1e-5)
        }
        let band = Optics.spectrum(0.7, u: 0.4, v: 0.9)
        XCTAssertEqual(band.0, 0.336379, accuracy: 1e-5)
        XCTAssertEqual(band.1, 0.393505, accuracy: 1e-5)
        XCTAssertEqual(band.2, 0.107801, accuracy: 1e-5)
        XCTAssertEqual(Optics.gelMix(u: 0.45, v: 0.8), 0.509375, accuracy: 1e-5)
        XCTAssertEqual(Optics.row(lines: 0.7, v: 0.333, height: 1350), 0.716705, accuracy: 1e-5)
        XCTAssertEqual(Optics.stripe(phosphor: 0.7, u: 0.2513, channel: 1, width: 1080, height: 1350), 1.064499, accuracy: 1e-5)
        XCTAssertEqual(Optics.frame(style: 1, u: 0.0225, v: 0.5, width: 1080, height: 1350), 0.683594, accuracy: 1e-5)
        XCTAssertEqual(Optics.frame(style: 2, u: 0.0065, v: 0.5, width: 1080, height: 1350), 0.623842, accuracy: 1e-5)
    }

    func testTapeMatchesAndroid() {
        let slips = Optics.slips(0.6)
        XCTAssertEqual(slips.count, 14)
        XCTAssertEqual(slips.reduce(0) { $0 + abs($1.shift) }, 0.345139, accuracy: 1e-5)
        let noise = Optics.noise(imageWidth: 1600, imageHeight: 1200, amount: 0.5, seed: 42)
        XCTAssertEqual(noise.width, 1080)
        XCTAssertEqual(noise.height, 810)
        XCTAssertEqual(Double(noise.data.reduce(0) { $0 + Int($1) }), 538209, accuracy: 50)
    }

    func testAWeakLookBendsThePictureLess() {
        var o = LookOptics()
        o.facets = 0.8
        o.bloom = 0.4
        o.frame = 2
        let weak = o.bent(by: 0.5)
        XCTAssertEqual(weak.facets, 0.4)
        XCTAssertEqual(weak.bloom, 0.4)
        XCTAssertEqual(weak.frame, 2)
        XCTAssertFalse(LookOptics().bendsPicture)
    }

    func testAColourWithoutThreeValuesIsRejected() {
        XCTAssertThrowsError(try JSONDecoder().decode(LookOptics.self, from: Data(#"{"veil": 0.2, "veilTint": [1, 1]}"#.utf8)))
    }
}
