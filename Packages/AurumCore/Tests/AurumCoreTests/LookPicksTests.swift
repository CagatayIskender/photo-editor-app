import XCTest
@testable import AurumCore

/// Mirrors LookPicksTest.kt: the same stand-in pictures must give the same six looks.
final class LookPicksTests: XCTestCase {
    private let day = ImageStats(luminance: 0.5, saturation: 0.25, warmth: 0.02, contrast: 0.2)
    private let original: [Float] = [50, 0, 0]

    /// A one-pixel "render" that depends only on the look's id.
    private func fake(_ id: String) -> [Float] {
        var h = 7
        for b in id.utf8 { h = (h * 31 + Int(b)) % 1_000_003 }
        return [Float(20 + h % 60), Float(h / 60 % 60 - 30), Float(h / 3600 % 60 - 30)]
    }

    private func pick(_ catalog: LookCatalog, taste: [String] = ["riviera"], seed: Int = 3, shown: Set<String> = []) -> [LookPicks.Pick] {
        LookPicks.pick(for: day, taste: taste, catalog: catalog, original: original, seed: seed, shown: shown, signature: fake)
    }

    func testEveryNamedLookIsInTheCatalogue() throws {
        let catalog = try TestSupport.shippedCatalog()
        for id in LookPicks.forLight.values.flatMap({ $0 }) + LookPicks.surprises {
            XCTAssertNotNil(catalog.look(id: id), id)
        }
        XCTAssertEqual(Set(LookPicks.forLight.keys), Set(LookPicks.Light.allCases))
    }

    func testSameChoicesOnBothPlatforms() throws {
        let picks = pick(try TestSupport.shippedCatalog())
        XCTAssertEqual(picks.map(\.lookID), [
            "riviera.riviera", "film-analog.corner-store", "film-analog.darkroom",
            "film-analog.linen", "film-analog.slide-night", "retro.rewind"
        ])
        XCTAssertEqual(picks.map(\.reason), [.taste, .light, .surprise, .taste, .light, .surprise])
    }

    func testMostFramesAreFreeAndOneIsBlackAndWhite() throws {
        let catalog = try TestSupport.shippedCatalog()
        for seed in 0..<16 {
            for taste in [[], ["glow", "retro"], ["noir"]] {
                let looks = pick(catalog, taste: taste, seed: seed).compactMap { catalog.look(id: $0.lookID) }
                XCTAssertEqual(Set(looks.map(\.id)).count, 6)
                XCTAssertLessThanOrEqual(looks.filter { $0.tier == .member }.count, LookPicks.maxMember)
                XCTAssertTrue(looks.contains { $0.tags.contains("monochrome") })
            }
        }
    }

    func testNothingLiesAcrossTheFirstSixFrames() throws {
        let catalog = try TestSupport.shippedCatalog()
        let across = Set(catalog.looks.filter { $0.params.optics?.crossesPicture == true }.map(\.id))
        XCTAssertTrue(across.contains("prism.spectre-2"))
        for seed in 0..<16 {
            for taste in ["prism", "retro", "glow"] {
                XCTAssertTrue(across.isDisjoint(with: pick(catalog, taste: [taste], seed: seed).map(\.lookID)))
            }
        }
    }

    func testSixMoreBringsNewLooksUntilAllAreShown() throws {
        let catalog = try TestSupport.shippedCatalog()
        var seen: Set<String> = []
        for _ in 0..<(catalog.looks.count / 6) {
            let next = pick(catalog, shown: seen).map(\.lookID)
            XCTAssertEqual(next.count, 6)
            XCTAssertTrue(seen.isDisjoint(with: next))
            seen.formUnion(next)
        }
    }

    func testAStrengthThePersonSetCarriesOver() throws {
        let catalog = try TestSupport.shippedCatalog()
        let linen = try XCTUnwrap(catalog.look(id: "film-analog.linen"))
        let sheet = try XCTUnwrap(catalog.look(id: "film-analog.contact-sheet"))
        XCTAssertEqual(LookPicks.intensity(after: LookApplication(lookID: linen.id, intensity: 0.9), for: sheet, catalog: catalog), 1)
        XCTAssertEqual(LookPicks.intensity(after: LookApplication(lookID: linen.id, intensity: 0.4), for: sheet, catalog: catalog), 0.4)
        XCTAssertEqual(LookPicks.intensity(after: nil, for: linen, catalog: catalog), 0.9)
    }

    func testSignatureIsLab() {
        let white = LookPicks.signature(ofRGBA: [255, 255, 255, 255])
        XCTAssertEqual(white[0], 100, accuracy: 0.1)
        XCTAssertEqual(LookPicks.distance(white, LookPicks.signature(ofRGBA: [0, 0, 0, 255])), 100, accuracy: 0.5)
    }

    func testLayoutFollowsThePhoto() {
        func layout(_ aspect: Double) -> LookPicks.Layout {
            LookPicks.layout(aspect: aspect, width: 361, height: 600, gapX: 10, gapY: 6, caption: 30)
        }
        XCTAssertEqual(layout(9.0 / 16).columns, 3)
        XCTAssertEqual(layout(1.5).columns, 2)
        for aspect in [0.4, 0.56, 0.75, 0.8, 1, 1.33, 1.78, 3] {
            let l = layout(aspect)
            XCTAssertLessThanOrEqual(l.frameWidth * Double(l.columns) + 10 * Double(l.columns - 1), 361.01)
            XCTAssertLessThanOrEqual((l.frameHeight + 30) * Double(l.rows) + 6 * Double(l.rows - 1), 600.01)
            let shape = l.frameWidth / l.frameHeight / aspect
            XCTAssertTrue((0.81...1.23).contains(shape))
        }
    }
}
