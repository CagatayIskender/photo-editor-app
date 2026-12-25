import XCTest
import CoreImage
@testable import AurumRender
import AurumCore

final class FilmRendererTests: XCTestCase {
    /// Colour-managed like the app's own context, so the sRGB round trip is tested too.
    let context = CIContext(options: [.workingColorSpace: CGColorSpace(name: CGColorSpace.extendedLinearDisplayP3)!])
    let sRGB = CGColorSpace(name: CGColorSpace.sRGB)!

    func image(_ w: Int, _ h: Int, _ pixel: (Int, Int) -> (UInt8, UInt8, UInt8)) -> CIImage {
        var bytes = [UInt8](repeating: 255, count: w * h * 4)
        for y in 0..<h {
            for x in 0..<w {
                let c = pixel(x, y), i = (y * w + x) * 4
                bytes[i] = c.0; bytes[i + 1] = c.1; bytes[i + 2] = c.2
            }
        }
        return CIImage(bitmapData: Data(bytes), bytesPerRow: w * 4, size: CGSize(width: w, height: h), format: .RGBA8, colorSpace: sRGB)
    }

    /// Pixels in the order they were written: top row first.
    func pixels(_ image: CIImage) -> [UInt8] {
        let w = Int(image.extent.width), h = Int(image.extent.height)
        var buffer = [UInt8](repeating: 0, count: w * h * 4)
        context.render(image, toBitmap: &buffer, rowBytes: w * 4, bounds: image.extent, format: .RGBA8, colorSpace: sRGB)
        return buffer
    }

    func develop(_ p: LookParameters, _ image: CIImage, seed: UInt64 = 1) -> [UInt8] {
        pixels(FilmRenderer.apply(p, film: p.film ?? FilmStock(), to: image, seed: seed))
    }

    func params(_ change: (inout LookParameters, inout FilmStock) -> Void) -> LookParameters {
        var p = LookParameters(), film = FilmStock()
        change(&p, &film)
        p.film = film
        return p
    }

    func testColoursMatchTheSharedResponse() {
        let p = params { p, film in
            p.warmth = 0.1
            p.fade = 0.1
            film.contrast = [1.5, 1.4, 1.3]
            film.couplers = [1.1, -0.05, -0.05, 0, 1.05, -0.05, -0.05, -0.05, 1.1]
            film.density = 0.4
        }
        let response = FilmResponse(p, film: p.film!)
        for c in [(128, 128, 128), (225, 160, 120), (40, 90, 200), (250, 250, 250), (12, 12, 14)] {
            let out = develop(p, image(16, 16) { _, _ in (UInt8(c.0), UInt8(c.1), UInt8(c.2)) })
            let expected = response.transform(Double(c.0) / 255, Double(c.1) / 255, Double(c.2) / 255)
            let i = (8 * 16 + 8) * 4
            for (value, target) in zip(out[i..<(i + 3)], [expected.0, expected.1, expected.2]) {
                XCTAssertEqual(Double(value), target * 255, accuracy: 4, "\(c)")
            }
            XCTAssertEqual(out[i + 3], 255)
        }
    }

    func testHalationGlowsRedAroundLightsOnly() {
        let w = 200
        let scene = image(w, 120) { x, y in (90...110).contains(x) && (50...70).contains(y) ? (255, 255, 255) : (16, 16, 16) }
        let off = develop(params { _, _ in }, scene)
        let on = develop(params { _, film in film.halation = 1; film.halationSize = 2 }, scene)
        func at(_ px: [UInt8], _ x: Int, _ y: Int) -> [Int] { (0..<3).map { Int(px[(y * w + x) * 4 + $0]) } }
        let beside = at(on, 113, 60)
        XCTAssertGreaterThan(beside[0], at(off, 113, 60)[0] + 15)
        XCTAssertGreaterThan(beside[0], beside[1])
        XCTAssertGreaterThanOrEqual(beside[1], beside[2])
        XCTAssertEqual(Double(at(on, 100, 60)[2]), Double(at(off, 100, 60)[2]), accuracy: 3)
        XCTAssertEqual(Double(at(on, 5, 5)[0]), Double(at(off, 5, 5)[0]), accuracy: 3)
    }

    /// Large images blur the halo on a reduced copy; it must stay centred on the light.
    func testHalationStaysCentredAtExportSize() {
        let w = 1601, h = 401
        let scene = image(w, h) { x, y in (780...820).contains(x) && (180...220).contains(y) ? (255, 255, 255) : (16, 16, 16) }
        let on = develop(params { _, film in film.halation = 1 }, scene)
        func red(_ x: Int, _ y: Int) -> Double { Double(on[(y * w + x) * 4]) }
        XCTAssertGreaterThan(red(826, 200), red(5, 5) + 15)
        XCTAssertEqual(red(826, 200), red(774, 200), accuracy: 6)
        XCTAssertEqual(red(800, 226), red(800, 174), accuracy: 6)
        XCTAssertEqual(red(826, 200), red(800, 226), accuracy: 6)
    }

    func testGrainKeepsTheAverageAndLivesInTheMidtones() {
        func stats(_ level: UInt8) -> (mean: Double, deviation: Double) {
            let out = develop(params { p, _ in p.grain = 0.5 }, image(1080, 120) { _, _ in (level, level, level) })
            let greens = stride(from: 1, to: out.count, by: 4).map { Double(out[$0]) }
            let mean = greens.reduce(0, +) / Double(greens.count)
            return (mean, (greens.reduce(0) { $0 + ($1 - mean) * ($1 - mean) } / Double(greens.count)).squareRoot())
        }
        let mid = stats(118)
        let plain = develop(params { _, _ in }, image(16, 16) { _, _ in (118, 118, 118) })
        XCTAssertEqual(mid.mean, Double(plain[1]), accuracy: 4)
        XCTAssertTrue((3.0...14.0).contains(mid.deviation), "\(mid.deviation)")
        XCTAssertLessThan(stats(250).deviation, mid.deviation / 2)
    }

    func testLeakEntersFromTheRightEdgeNearTheTop() {
        let w = 160, h = 120
        let out = develop(params { p, film in p.lightLeak = 1; film.leakStyle = 0 }, image(w, h) { _, _ in (30, 30, 30) })
        func red(_ x: Int, _ y: Int) -> Int { Int(out[(y * w + x) * 4]) }
        XCTAssertGreaterThan(red(156, 36), red(4, 36) + 60)
        XCTAssertGreaterThan(red(156, 36), red(156, 110) + 20)
    }

    func testVignetteDarkensTheCorners() {
        let w = 160, h = 120
        let out = develop(params { p, _ in p.vignette = 0.8 }, image(w, h) { _, _ in (128, 128, 128) })
        XCTAssertLessThan(Int(out[1]) + 40, Int(out[(60 * w + 80) * 4 + 1]))
    }

    func testDustIsSeededAndSparse() {
        let scene = image(540, 400) { _, _ in (32, 32, 32) }
        let p = params { _, film in film.dust = 1 }
        let a = develop(p, scene, seed: 1)
        XCTAssertEqual(a, develop(p, scene, seed: 1))
        XCTAssertNotEqual(a, develop(p, scene, seed: 2))
        let marked = stride(from: 1, to: a.count, by: 4).filter { a[$0] > 60 }.count
        XCTAssertTrue((50...(540 * 400 / 50)).contains(marked), "\(marked)")
    }

    func testEveryShippedFilmKeepsTheFrameAndStaysOpaque() throws {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("Looks/catalog.json")
        let catalog = try LookCatalog.decode(from: Data(contentsOf: url))
        let scene = image(64, 48) { x, y in (UInt8(x * 4), UInt8(y * 5), 120) }
        for look in catalog.looks(in: "film-analog") {
            let out = FilterGraph(catalog: catalog).applyLook(LookApplication(lookID: look.id, intensity: 0.8), to: scene, seed: 3)
            XCTAssertEqual(out.extent, scene.extent, look.id)
            let px = pixels(out)
            XCTAssertTrue(stride(from: 3, to: px.count, by: 4).allSatisfy { px[$0] == 255 }, look.id)
        }
    }
}
