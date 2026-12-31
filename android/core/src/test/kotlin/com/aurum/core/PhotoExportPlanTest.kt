package com.aurum.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoExportPlanTest {
    private val catalog = TestSupport.smallCatalog

    @Test fun approvalRemovesMarkAndSizeLimitTogether() {
        val edit = TestSupport.document().applyLook("film.a")
        val free = PhotoExportPlan(edit, Entitlement.free, catalog)
        assertTrue(free.marked)
        assertEquals(ExportDecision.Allowed(true, 2048), free.decision)
        val member = free.forSave(edit, Entitlement.member, catalog)
        assertFalse(member.marked)
        assertEquals(ExportDecision.Allowed(false, null), member.decision)
        assertTrue(member.forSave(edit, Entitlement.free, catalog).marked)
    }

    @Test fun approvalUnlocksOriginalAndRevocationAtSaveRestoresGateAndAlternative() {
        val edit = TestSupport.document().applyLook("film.b")
        val free = PhotoExportPlan(edit, Entitlement.free, catalog)
        val alternative = requireNotNull(free.alternative).document
        val member = free.forSave(edit, Entitlement.member, catalog)
        assertNull(member.alternative)
        assertEquals(ExportDecision.Allowed(false, null), member.decision)
        assertEquals(edit, member.document)

        val expired = member.forSave(edit, Entitlement.free, catalog)
        assertTrue(expired.decision is ExportDecision.RequiresMembership)
        assertNotNull(expired.alternative)
        assertEquals(alternative, expired.alternative?.document)
        val chosen = expired.forSave(alternative, Entitlement.free, catalog)
        assertEquals(ExportDecision.Allowed(true, 2048), chosen.decision)
        assertEquals(alternative, chosen.forSave(alternative, Entitlement.member, catalog).document)
    }

    @Test fun memberStickerAloneReturnsToStripOption() {
        val edit = TestSupport.document().addOverlay(Overlay(content = OverlayContent.Sticker(StickerOverlay("pearls", Tier.member))))
        val gate = PhotoExportPlan(edit, Entitlement.member, catalog).forSave(edit, Entitlement.free, catalog)
        assertTrue(gate.decision is ExportDecision.RequiresMembership)
        assertNull(gate.alternative)
        assertTrue(gate.forSave(ExportGate.strippingPremium(edit, catalog), Entitlement.free, catalog).marked)
    }
}
