import XCTest
@testable import AurumCore

final class FilmStockTests: XCTestCase {
    /// The same numbers are asserted in Android's FilmStockTest.kt: both apps
    /// must develop the same film. Change them only together.
    static let reference: [(look: String, input: [Double], output: [Double])] = [
        ("linen", [0.5, 0.5, 0.5], [0.555498, 0.534306, 0.515074]),
        ("linen", [0.9, 0.6, 0.45], [0.916656, 0.61492, 0.429198]),
        ("linen", [0.1, 0.3, 0.8], [0.141378, 0.287075, 0.803806]),
        ("night-bus", [0.5, 0.5, 0.5], [0.499458, 0.552765, 0.588094]),
        ("night-bus", [0.9, 0.6, 0.45], [0.918096, 0.615205, 0.47897]),
        ("contact-sheet", [0.9, 0.6, 0.45], [0.752062, 0.748618, 0.740016]),
        ("contact-sheet", [0.1, 0.3, 0.8], [0.43264, 0.430659, 0.426738]),
        ("red-room", [0.5, 0.5, 0.5], [0.699314, 0.41416, 0.211156]),
        ("red-room", [0.1, 0.3, 0.8], [0.279087, 0.179773, 0.21682])
    ]

    func params(_ id: String) throws -> LookParameters {
        try XCTUnwrap(TestSupport.shippedCatalog().look(id: "film-analog.\(id)")).params
    }

    func testResponseMatchesAndroid() throws {
        for row in Self.reference {
            let p = try params(row.look)
            let out = FilmResponse(p, film: try XCTUnwrap(p.film)).transform(row.input[0], row.input[1], row.input[2])
            for (a, b) in zip([out.0, out.1, out.2], row.output) { XCTAssertEqual(a, b, accuracy: 1e-5, row.look) }
        }
    }

    /// Deep skin in the shade, lit skin and a blue wall, as the three darkest looks develop them.
    func testSkinMatchesAndroid() throws {
        let reference: [(look: String, input: [Double], output: [Double])] = [
            ("nocturne.nocturne", [0.30, 0.18, 0.13], [0.278653, 0.208304, 0.203214]),
            ("nocturne.nocturne", [0.78, 0.58, 0.48], [0.662282, 0.570385, 0.539500]),
            ("nocturne.velvet-hour-2", [0.30, 0.18, 0.13], [0.396178, 0.109345, 0.072148]),
            ("cinematic.last-reel-2", [0.30, 0.18, 0.13], [0.365468, 0.234242, 0.192986]),
            ("cinematic.last-reel-2", [0.13, 0.18, 0.30], [0.066310, 0.104169, 0.181790])
        ]
        for row in reference {
            let p = try XCTUnwrap(TestSupport.shippedCatalog().look(id: row.look)).params
            let out = FilmResponse(p, film: try XCTUnwrap(p.film)).transform(row.input[0], row.input[1], row.input[2])
            for (a, b) in zip([out.0, out.1, out.2], row.output) { XCTAssertEqual(a, b, accuracy: 1e-5, row.look) }
        }
    }

    func testEveryLookSaysWhatIsSeen() throws {
        for look in try TestSupport.shippedCatalog().looks {
            XCTAssertLessThanOrEqual(try XCTUnwrap(look.line).split(separator: " ").count, 6, look.id)
        }
    }

    func testGrainDustAndLeaksMatchAndroid() {
        let tile = FilmGrain.tile
        for (i, v) in [(0, -1.4880), (1, 1.0932), (2, -0.3984), (70_001, -1.8016), (786_431, 0.6090)] {
            XCTAssertEqual(Double(tile[i]), v, accuracy: 0.002)
        }
        let dust = FilmDust.plane(imageWidth: 1600, imageHeight: 1200, amount: 0.6, seed: 42)
        XCTAssertEqual(dust.width, 1080)
        XCTAssertEqual(dust.height, 810)
        XCTAssertEqual(Double(dust.data.reduce(0) { $0 + Int($1) }), 67137, accuracy: 20)
        let leak = FilmLight.leak(style: 0, amount: 0.8, u: 0.9, v: 0.2)
        XCTAssertEqual(leak.0, 0.460684, accuracy: 1e-5)
        XCTAssertEqual(leak.1, 0.108746, accuracy: 1e-5)
        XCTAssertEqual(leak.2, 0.009229, accuracy: 1e-5)
    }

    func testEveryStockIsWellFormed() throws {
        for look in try TestSupport.shippedCatalog().looks(in: "film-analog") {
            let film = try XCTUnwrap(look.params.film)
            for row in 0..<3 { XCTAssertEqual(film.couplers[(row * 3)..<(row * 3 + 3)].reduce(0, +), 1, accuracy: 1e-3, look.id) }
            if let mono = film.mono { XCTAssertEqual(mono.reduce(0, +), 1, accuracy: 1e-9, look.id) }
            for v in [film.halation, film.softness, film.grainChroma, film.dust] { XCTAssertTrue((0.0...1.0).contains(v), look.id) }
            XCTAssertTrue((0.5...2.0).contains(film.halationSize), look.id)
            // The film pipeline ignores the generic colour steps, so a stock must not set them.
            var p = look.params
            p.exposure = 0; p.warmth = 0; p.tint = 0; p.fade = 0
            p.grain = 0; p.grainSize = 1; p.vignette = 0; p.lightLeak = 0
            p.film = nil
            XCTAssertEqual(p, LookParameters(), look.id)
        }
    }

    func testGreysStayInOrder() throws {
        for look in try TestSupport.shippedCatalog().looks(in: "film-analog") {
            let response = FilmResponse(look.params, film: try XCTUnwrap(look.params.film))
            var last = (-1.0, -1.0, -1.0)
            for i in 0...32 {
                let v = Double(i) / 32
                let c = response.transform(v, v, v)
                XCTAssertTrue(c.0 > last.0 && c.1 > last.1 && c.2 > last.2, "\(look.id) at \(v)")
                XCTAssertTrue(c.0 <= 1 && c.1 <= 1 && c.2 <= 1, look.id)
                last = c
            }
        }
    }

    func testRefineReachesTheStock() throws {
        let p = try params("linen").applying(RefineOverrides(halation: 2, dust: 0.5))
        XCTAssertEqual(p.film?.halation, 1)
        XCTAssertEqual(p.film?.dust, 0.5)
        XCTAssertNil(LookParameters().applying(RefineOverrides(halation: 1)).film)
    }

    func testStockDecodingChecksListLengths() throws {
        let film = try JSONDecoder().decode(FilmStock.self, from: Data(#"{"halation": 0.4}"#.utf8))
        XCTAssertEqual(film.halation, 0.4)
        XCTAssertEqual(film.contrast, [1.25, 1.25, 1.25])
        XCTAssertThrowsError(try JSONDecoder().decode(FilmStock.self, from: Data(#"{"mid": [1, 1]}"#.utf8)))
    }
}
