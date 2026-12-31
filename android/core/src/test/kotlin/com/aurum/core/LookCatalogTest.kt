package com.aurum.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LookCatalogTest {
    /** Mirrors the deny-list in LookCatalogTests.swift and tools/generate_catalog.py. */
    private val denyList = listOf(
        "vsco", "huji", "dazz", "lightroom", "snapseed", "picsart", "prequel", "facetune",
        "kodak", "fuji", "polaroid", "ilford", "agfa", "instagram", "tiktok", "lomo",
        "portra", "ektar", "velvia", "tri-x", "hp5", "cinestill", "hasselblad", "leica",
    )

    @Test fun shippedCatalogOpensWithTheFilmLooks() {
        val catalog = TestSupport.shippedCatalog()
        assertEquals(10, catalog.collections.size)
        assertEquals("film-analog", catalog.collections.first().id)
        for (c in catalog.collections) assertEquals(c.id, when (c.id) { "film-analog" -> 24; "seasons" -> 7; else -> 5 }, catalog.looks(c.id).size)
        for (look in catalog.looks) assertTrue(look.id, look.params.film != null && (look.collection != "film-analog" || look.params.optics == null))
        assertTrue(catalog.looks("film-analog").all { "film" in it.tags })
    }

    @Test fun freeLooks() {
        val catalog = TestSupport.shippedCatalog()
        assertEquals(24, catalog.looks.count { it.tier == Tier.free })
        assertEquals(Tier.free, catalog.looks("film-analog").first().tier)
    }

    /** An edit, preset or template saved with a look of an older catalogue opens with today's closest one. */
    @Test fun retiredLooksStillOpen() {
        val catalog = TestSupport.shippedCatalog()
        assertEquals(70, catalog.retired.size)
        for ((old, new) in catalog.retired) {
            assertFalse(old, catalog.looks.any { it.id == old })
            assertEquals(old, new, catalog.look(old)?.id)
            assertEquals(new, catalog.currentID(old))
        }
        // These were free, so what stands in for them must be free too.
        for (old in listOf(
            "cinematic.anamorphic", "cinematic.last-reel", "haze.blush-veil", "glow.halo", "retro.mixtape", "retro.tracking",
            "nocturne.blue-salon", "nocturne.velvet-hour", "prism.neon-atelier", "prism.spectre",
        )) assertEquals(old, Tier.free, catalog.look(old)?.tier)
        val doc = TestSupport.document().applyLook("prism.glasshouse", 0.5)
        assertEquals("prism.glasshouse", doc.lookApplications.single().lookID)
        assertEquals(LookApplication("prism.prism", 0.5), catalog.current(LookApplication("prism.glasshouse", 0.5)))
        assertNull(catalog.look("no.such-look"))
    }

    @Test fun noNameUsesADeniedTerm() {
        val catalog = TestSupport.shippedCatalog()
        val names = catalog.looks.map { it.name } + catalog.collections.map { it.name } +
            StickerDefinition.starterSet.map { it.name } + CollageLayout.library.map { it.name }
        for (name in names) for (term in denyList) assertFalse("$name contains $term", name.lowercase().contains(term))
    }

    @Test fun parametersAreInRange() {
        for (look in TestSupport.shippedCatalog().looks) {
            val p = look.params
            for (v in listOf(p.exposure, p.contrast, p.highlights, p.shadows, p.saturation, p.vibrance, p.warmth, p.tint)) {
                assertTrue(look.id, v in -1.0..1.0)
            }
            for (v in listOf(p.fade, p.grain, p.vignette, p.lightLeak, p.bloom)) assertTrue(look.id, v in 0.0..1.0)
            assertEquals(look.id, 3, p.shadowsTint.size)
            assertEquals(look.id, 3, p.highlightsTint.size)
        }
    }

    @Test fun duplicateIDsAreRejected() {
        val c = TestSupport.smallCatalog
        try {
            c.copy(looks = c.looks + c.looks[0]).validate()
            fail()
        } catch (e: LookCatalog.LoadError.DuplicateLookID) {
            assertEquals("film.a", e.id)
        }
    }

    @Test(expected = LookCatalog.LoadError.UnknownCollection::class)
    fun unknownCollectionIsRejected() {
        val c = TestSupport.smallCatalog
        c.copy(looks = c.looks + LookRecipe("x.y", "X", "missing", Tier.free, params = LookParameters())).validate()
    }

    @Test fun neighbourWrapsWithinTheCollection() {
        val c = TestSupport.smallCatalog
        assertEquals("film.b", c.neighbour("film.a", 1)?.id)
        assertEquals("film.a", c.neighbour("film.c", 1)?.id)
        assertEquals("film.c", c.neighbour("film.a", -1)?.id)
        assertEquals("noir.a", c.neighbour("noir.a", 1)?.id)
        assertNull(c.neighbour("nope", 1))
    }

    @Test fun searchRanksNameMatchesFirst() {
        val results = TestSupport.smallCatalog.search("bravo warm")
        assertEquals("film.b", results.first().id)
        assertTrue(results.any { it.id == "film.a" })
    }

    @Test fun searchUsesSynonyms() = assertEquals(listOf("noir.a"), TestSupport.smallCatalog.search("bw").map { it.id })

    @Test fun searchUnderstandsTurkish() {
        val c = TestSupport.shippedCatalog()
        for (word in listOf("Sıcak", "siyah beyaz", "sinematik", "gece")) assertTrue(word, c.search(word).isNotEmpty())
    }

    @Test fun turkishSpellingsFindTheSameLooksInOrder() {
        val catalog = TestSupport.shippedCatalog()
        for (forms in listOf(
            listOf("sıcak", "SICAK", "sicak", "SİCAK", "SI\u0307CAK"),
            listOf("ışıltı", "Işıltı", "isilti", "IS\u0327ILTI"),
            listOf("kış", "KIŞ", "kis"),
        )) {
            val expected = catalog.search(forms.first()).map { it.id }
            assertTrue(expected.isNotEmpty())
            for (form in forms.drop(1)) assertEquals(form, expected, catalog.search(form).map { it.id })
        }
    }

    @Test fun searchFoldsBothSidesAndKeepsEnglishRanking() {
        val c = TestSupport.smallCatalog
        val local = c.copy(
            collections = listOf(c.collections.first().copy(name = "GÖĞÜS")),
            looks = listOf(c.looks.first().copy(name = "Çığ", tags = listOf("Tu\u0308lu\u0308"))),
        )
        for (word in listOf("cig", "gogus", "tulu", "TÜLÜ")) assertEquals(listOf("film.a"), local.search(word).map { it.id })
        assertEquals(listOf("film.b", "film.a", "film.c"), c.search("warm FILM").map { it.id })
        val tagged = local.copy(looks = listOf(local.looks.first().copy(tags = listOf("SICAK"))))
        assertEquals(listOf("film.a"), tagged.search("warm").map { it.id })
    }

    @Test fun searchFindsRealLooks() {
        val c = TestSupport.shippedCatalog()
        assertTrue(c.search("warm film").isNotEmpty())
        assertTrue(c.search("90s").isNotEmpty())
        assertFalse(c.search("sparkle").isEmpty() || c.search("glow").isEmpty())
    }

    @Test fun emptySearchReturnsEverything() = assertEquals(4, TestSupport.smallCatalog.search("  ").size)

    @Test fun refineOverridesApply() {
        val refined = LookParameters(grain = 0.2).applying(RefineOverrides(grain = 3.0, fade = 0.4))
        assertEquals(1.0, refined.grain, 0.0)
        assertEquals(0.4, refined.fade, 0.0)
        assertEquals(0.0, refined.vignette, 0.0)
    }

    @Test fun missingParametersDecodeToNeutral() {
        val p = AurumJson.decode<LookParameters>("""{"warmth": 0.3}""")
        assertEquals(0.3, p.warmth, 0.0)
        assertEquals(1.0, p.grainSize, 0.0)
        assertEquals(listOf(1.0, 1.0, 1.0), p.highlightsTint)
        assertFalse(p.monochrome)
    }
}
