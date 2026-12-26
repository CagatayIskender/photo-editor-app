package com.aurum.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.ZoneId

class MembershipFlowTest {
    private val catalog = TestSupport.shippedCatalog()
    private fun pearls() = Overlay(content = OverlayContent.Sticker(StickerOverlay("pearls", Tier.member)))

    // Trial

    @Test fun aWeekOfTrialRemindsOnDayFive() {
        val t = TrialTimeline(TestSupport.day(2026, 12, 26, 14), 7, TestSupport.zone)
        assertEquals(TestSupport.day(2027, 1, 2, 14), t.endsAt)
        assertEquals(TestSupport.day(2026, 12, 31, 14), t.reminderAt)
        assertEquals(5, t.reminderDay)
    }

    @Test fun threeDaysRemindTheNextDayAndShorterTrialsDoNot() {
        assertEquals(1, TrialTimeline(TestSupport.day(2026, 12, 26), 3, TestSupport.zone).reminderDay)
        for (days in 1..2) assertNull(TrialTimeline(TestSupport.day(2026, 12, 26), days, TestSupport.zone).reminderAt)
    }

    @Test fun remindersKeepToWakingHoursAndLeaveTimeToCancel() {
        for (hour in 0..23) for (minute in listOf(0, 59)) {
            val t = TrialTimeline(TestSupport.day(2026, 12, 26, hour, minute), 7, TestSupport.zone)
            val at = t.reminderAt!!.atZone(TestSupport.zone)
            assertEquals(31, at.dayOfMonth)
            assertTrue("$at", at.hour in 10..19 || (at.hour == 20 && at.minute == 0))
            assertTrue(Duration.between(t.reminderAt, t.endsAt) >= Duration.ofHours(36))
        }
    }

    @Test fun theReminderDayMatchesItsDateAcrossADaylightSavingChange() {
        val berlin = ZoneId.of("Europe/Berlin")
        // Clocks go forward on 28 March 2027.
        val start = java.time.LocalDateTime.of(2027, 3, 26, 23, 30).atZone(berlin).toInstant()
        val t = TrialTimeline(start, 7, berlin)
        val at = t.reminderAt!!.atZone(berlin)
        assertEquals(10, at.hour)
        assertEquals(java.time.LocalDate.of(2027, 3, 26).plusDays(t.reminderDay!!.toLong()), at.toLocalDate())
        assertTrue(Duration.between(t.reminderAt, t.endsAt) >= Duration.ofHours(36))
    }

    // The free way out

    @Test fun theFreeAlternativeKeepsTheEditAndSwapsTheLook() {
        val text = Overlay(content = OverlayContent.Text(TextOverlay("Hi")))
        val crop = CropSpec.of(quarterTurns = 1)
        val doc = TestSupport.document().copy(crop = crop).applyLook("film-analog.slide-night", 0.6)
            .withAdjustments(AdjustmentSet(exposure = 0.2)).addOverlay(text).addOverlay(pearls())
        val free = ExportGate.freeAlternative(doc, catalog)!!
        assertEquals("film-analog.slide-night", free.replaced.id)
        assertEquals(Tier.free, free.look.tier)
        assertEquals(listOf(LookApplication(free.look.id, 0.6)), free.document.lookApplications)
        assertEquals(doc.adjustments, free.document.adjustments)
        assertEquals(crop, free.document.crop)
        assertEquals(listOf(text.id), free.document.overlays.map { it.id })
        assertEquals(listOf(PremiumItem.Sticker("pearls")), free.leftOut)
        assertEquals(ExportDecision.Allowed(true, 2048), ExportGate.decision(free.document, Entitlement.free, catalog))
    }

    @Test fun noAlternativeWithoutAMemberLook() {
        assertNull(ExportGate.freeAlternative(TestSupport.document().applyLook("film-analog.linen").addOverlay(pearls()), catalog))
        assertNull(ExportGate.freeAlternative(TestSupport.document().applyLook("film-analog.slide-night").setActiveLookIntensity(0.0), catalog))
    }

    @Test fun everyMemberLookHasAFreeAlternative() {
        for (look in catalog.looks.filter { it.tier == Tier.member }) {
            val free = ExportGate.freeAlternative(TestSupport.document().applyLook(look.id), catalog)
            assertTrue(look.id, free != null && ExportGate.premiumItems(free.document, catalog).isEmpty())
        }
    }

    // The rest of the roll

    @Test fun aLookCarriesOverButACropDoesNot() {
        val doc = TestSupport.document().copy(crop = CropSpec.of(quarterTurns = 1))
            .applyLook("film-analog.linen", 0.7).withAdjustments(AdjustmentSet(contrast = 0.1))
            .withRetouch(RetouchSettings(FaceRetouch.natural)).addOverlay(pearls())
        val source = SourceAsset("asset-2", PixelSize(3000, 4000))
        val frame = Roll.frame(doc, source)
        assertEquals(source, frame.source)
        assertEquals(doc.lookApplications, frame.lookApplications)
        assertEquals(doc.adjustments, frame.adjustments)
        assertTrue(frame.crop.isIdentity && frame.overlays.isEmpty() && frame.retouch.isNeutral)
        assertTrue(frame.id != doc.id && frame.operations.none { op -> doc.operations.any { it.id == op.id } })
    }

    @Test fun anEditWithNothingToCarryOffersNoRoll() {
        assertFalse(Roll.canContinue(TestSupport.document().copy(crop = CropSpec.of(quarterTurns = 1))))
        val linen = TestSupport.document().applyLook("film-analog.linen")
        assertTrue(Roll.canContinue(linen))
        assertFalse(Roll.canContinue(linen.setActiveLookIntensity(0.0)))
        assertFalse(Roll.canContinue(linen.toggleOperation(linen.operations[0].id)))
    }

    @Test fun freeRollsAreLimitedAndMembersAreNot() {
        assertEquals(3, Roll.limit(Entitlement.free))
        assertNull(Roll.limit(Entitlement.member))
    }

    @Test fun printRecordsRoundTrip() {
        val full = PrintRecord(TestSupport.id(1), TestSupport.day(2026, 12, 26), PrintRecord.PHOTO, TestSupport.id(2), "film-analog.linen", "content://media/1", 1638, 2048, TestSupport.id(3))
        val bare = PrintRecord(TestSupport.id(1), TestSupport.day(2026, 12, 26), PrintRecord.COLLAGE, width = 10, height = 20)
        for (r in listOf(full, bare)) assertEquals(r, AurumJson.decode<PrintRecord>(AurumJson.encodeCanonical(r)))
        assertFalse(AurumJson.encodeCanonical(bare).contains("rollID"))
    }
}
