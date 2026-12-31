import XCTest
@testable import AurumCore

final class LookCatalogTests: XCTestCase {
    /// Competitor, app and camera-brand terms that must never appear in our names.
    /// Mirrors the list in tools/generate_catalog.py.
    static let denyList = [
        "vsco", "huji", "dazz", "lightroom", "snapseed", "picsart", "prequel", "facetune",
        "kodak", "fuji", "polaroid", "ilford", "agfa", "instagram", "tiktok", "lomo",
        "portra", "ektar", "velvia", "tri-x", "hp5", "cinestill", "hasselblad", "leica"
    ]

    func testShippedCatalogOpensWithTheFilmLooks() throws {
        let catalog = try TestSupport.shippedCatalog()
        XCTAssertEqual(catalog.collections.count, 10)
        XCTAssertEqual(catalog.collections.first?.id, "film-analog")
        for collection in catalog.collections {
            let expected = ["film-analog": 24, "seasons": 7][collection.id] ?? 5
            XCTAssertEqual(catalog.looks(in: collection.id).count, expected, collection.id)
        }
        for look in catalog.looks {
            XCTAssertNotNil(look.params.film, look.id)
            if look.collection == "film-analog" { XCTAssertNil(look.params.optics, look.id) }
        }
        XCTAssertTrue(catalog.looks(in: "film-analog").allSatisfy { $0.tags.contains("film") })
    }

    func testFreeLooks() throws {
        let catalog = try TestSupport.shippedCatalog()
        XCTAssertEqual(catalog.looks.filter { $0.tier == .free }.count, 24)
        XCTAssertEqual(catalog.looks(in: "film-analog").first?.tier, .free)
    }

    /// An edit, preset or template saved with a look of an older catalogue opens with today's closest one.
    func testRetiredLooksStillOpen() throws {
        let catalog = try TestSupport.shippedCatalog()
        XCTAssertEqual(catalog.retired.count, 70)
        for (old, new) in catalog.retired {
            XCTAssertFalse(catalog.looks.contains { $0.id == old }, old)
            XCTAssertEqual(catalog.look(id: old)?.id, new, old)
            XCTAssertEqual(catalog.currentID(of: old), new)
        }
        // These were free, so what stands in for them must be free too.
        for old in ["cinematic.anamorphic", "cinematic.last-reel", "haze.blush-veil", "glow.halo", "retro.mixtape", "retro.tracking",
                    "nocturne.blue-salon", "nocturne.velvet-hour", "prism.neon-atelier", "prism.spectre"] {
            XCTAssertEqual(catalog.look(id: old)?.tier, .free, old)
        }
        let current = catalog.current(LookApplication(lookID: "prism.glasshouse", intensity: 0.5))
        XCTAssertEqual(current.lookID, "prism.prism")
        XCTAssertEqual(current.intensity, 0.5)
        XCTAssertNil(catalog.look(id: "no.such-look"))
    }

    func testNoNameUsesADeniedTerm() throws {
        let catalog = try TestSupport.shippedCatalog()
        let names = catalog.looks.map(\.name) + catalog.collections.map(\.name)
        for name in names {
            for term in Self.denyList {
                XCTAssertFalse(name.lowercased().contains(term), "\(name) contains \(term)")
            }
        }
    }

    func testParametersAreInRange() throws {
        let catalog = try TestSupport.shippedCatalog()
        for look in catalog.looks {
            let p = look.params
            for v in [p.exposure, p.contrast, p.highlights, p.shadows, p.saturation, p.vibrance, p.warmth, p.tint] {
                XCTAssertTrue((-1.0...1.0).contains(v), look.id)
            }
            for v in [p.fade, p.grain, p.vignette, p.lightLeak, p.bloom] {
                XCTAssertTrue((0.0...1.0).contains(v), look.id)
            }
            XCTAssertEqual(p.shadowsTint.count, 3, look.id)
            XCTAssertEqual(p.highlightsTint.count, 3, look.id)
        }
    }

    func testDuplicateIDsAreRejected() {
        var catalog = TestSupport.smallCatalog
        catalog.looks.append(catalog.looks[0])
        XCTAssertThrowsError(try catalog.validate()) { error in
            XCTAssertEqual(error as? LookCatalog.LoadError, .duplicateLookID("film.a"))
        }
    }

    func testUnknownCollectionIsRejected() {
        var catalog = TestSupport.smallCatalog
        catalog.looks.append(LookRecipe(id: "x.y", name: "X", collection: "missing", tier: .free, params: LookParameters()))
        XCTAssertThrowsError(try catalog.validate())
    }

    func testNeighbourWrapsWithinTheCollection() {
        let catalog = TestSupport.smallCatalog
        XCTAssertEqual(catalog.neighbour(of: "film.a", offset: 1)?.id, "film.b")
        XCTAssertEqual(catalog.neighbour(of: "film.c", offset: 1)?.id, "film.a")
        XCTAssertEqual(catalog.neighbour(of: "film.a", offset: -1)?.id, "film.c")
        XCTAssertEqual(catalog.neighbour(of: "noir.a", offset: 1)?.id, "noir.a")
        XCTAssertNil(catalog.neighbour(of: "nope", offset: 1))
    }

    func testSearchRanksNameMatchesFirst() {
        let results = TestSupport.smallCatalog.search("bravo warm")
        XCTAssertEqual(results.first?.id, "film.b")
        XCTAssertTrue(results.contains { $0.id == "film.a" })
    }

    func testSearchUsesSynonyms() {
        let results = TestSupport.smallCatalog.search("bw")
        XCTAssertEqual(results.map(\.id), ["noir.a"])
    }

    func testSearchUnderstandsTurkish() throws {
        let catalog = try TestSupport.shippedCatalog()
        for word in ["Sıcak", "siyah beyaz", "sinematik", "gece"] {
            XCTAssertFalse(catalog.search(word).isEmpty, word)
        }
    }

    func testTurkishSpellingsFindTheSameLooksInOrder() throws {
        let catalog = try TestSupport.shippedCatalog()
        for forms in [
            ["sıcak", "SICAK", "sicak", "SİCAK", "SI\u{0307}CAK"],
            ["ışıltı", "Işıltı", "isilti", "IS\u{0327}ILTI"],
            ["kış", "KIŞ", "kis"]
        ] {
            let expected = catalog.search(forms[0]).map(\.id)
            XCTAssertFalse(expected.isEmpty)
            for form in forms.dropFirst() { XCTAssertEqual(catalog.search(form).map(\.id), expected, form) }
        }
    }

    func testSearchFoldsBothSidesAndKeepsEnglishRanking() {
        let catalog = TestSupport.smallCatalog
        var local = catalog
        local.collections[0].name = "GÖĞÜS"
        local.looks = [catalog.looks[0]]
        local.looks[0].name = "Çığ"
        local.looks[0].tags = ["Tu\u{0308}lu\u{0308}"]
        for word in ["cig", "gogus", "tulu", "TÜLÜ"] { XCTAssertEqual(local.search(word).map(\.id), ["film.a"]) }
        XCTAssertEqual(catalog.search("warm FILM").map(\.id), ["film.b", "film.a", "film.c"])
        local.looks[0].tags = ["SICAK"]
        XCTAssertEqual(local.search("warm").map(\.id), ["film.a"])
    }

    func testSearchFindsRealLooks() throws {
        let catalog = try TestSupport.shippedCatalog()
        XCTAssertFalse(catalog.search("warm film").isEmpty)
        XCTAssertFalse(catalog.search("90s").isEmpty)
        XCTAssertFalse(catalog.search("sparkle").isEmpty || catalog.search("glow").isEmpty)
    }

    func testEmptySearchReturnsEverything() {
        XCTAssertEqual(TestSupport.smallCatalog.search("  ").count, 4)
    }

    func testRefineOverridesApply() {
        var params = LookParameters()
        params.grain = 0.2
        let refined = params.applying(RefineOverrides(grain: 3, fade: 0.4))
        XCTAssertEqual(refined.grain, 1)
        XCTAssertEqual(refined.fade, 0.4)
        XCTAssertEqual(refined.vignette, 0)
    }

    func testMissingParametersDecodeToNeutral() throws {
        let json = #"{"warmth": 0.3}"#.data(using: .utf8)!
        let params = try JSONDecoder().decode(LookParameters.self, from: json)
        XCTAssertEqual(params.warmth, 0.3)
        XCTAssertEqual(params.grainSize, 1)
        XCTAssertEqual(params.highlightsTint, [1, 1, 1])
        XCTAssertFalse(params.monochrome)
    }
}
