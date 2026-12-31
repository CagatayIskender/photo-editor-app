package com.aurum.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PlayMembershipTest {
    private val store = PlayMembership<Int>(setOf("year", "week"))
    private fun item(id: Int = 1, product: String = "year", purchased: Boolean = true, acknowledged: Boolean = false) =
        PlaySubscription(id, listOf(product), purchased, acknowledged, Instant.EPOCH, renews = true)

    private fun query(vararg items: PlaySubscription<Int>) = store.queried(store.revision, items.toList())
    private fun offline() = store.queried(store.revision, null)

    @Test fun pendingThenApprovedOnAnOpenPaywall() {
        val paywall = PaywallCompletion()
        val pending = listOf(item(purchased = false))
        store.updated(pending)
        assertEquals(PurchaseOutcome.Pending, store.outcome(pending, "year", 7))
        assertEquals(Entitlement.free, store.entitlement)
        assertFalse(paywall.complete(store.entitlement, busy = false, asking = false))
        assertTrue(store.needAcknowledgement().isEmpty())

        store.updated(listOf(item()))
        assertEquals(Entitlement.member, store.entitlement)
        assertEquals(PurchaseOutcome.Purchased(true), store.outcome(listOf(item()), "year", 7))
        assertTrue(paywall.complete(store.entitlement, busy = false, asking = false))
        assertFalse(paywall.complete(store.entitlement, busy = false, asking = false))
    }

    @Test fun foregroundReadBeforeCallbackWaitsForReminderAndOpensPickerOnlyOnce() {
        val paywall = PaywallCompletion()
        query(item())
        assertEquals(PurchaseOutcome.Purchased(true), store.outcome(store.active, "year", 7))
        assertFalse(paywall.complete(store.entitlement, busy = true, asking = false))
        store.updated(listOf(item()))
        assertFalse(paywall.complete(store.entitlement, busy = false, asking = true))
        assertTrue(paywall.complete(store.entitlement, busy = false, asking = false))
        assertFalse(paywall.complete(store.entitlement, busy = false, asking = false))
    }

    @Test fun approvalAfterDismissalNeedsNoCheckoutAndDuplicateDoesNotGrantTwice() {
        val paywall = PaywallCompletion()
        store.updated(listOf(item(purchased = false)))
        paywall.dismiss()
        store.updated(listOf(item()))
        assertFalse(paywall.complete(store.entitlement, busy = false, asking = false))
        assertEquals(Entitlement.member, store.entitlement)
        assertEquals(listOf(1), store.needAcknowledgement())
        store.updated(listOf(item()))
        assertEquals(1, store.active.size)
        assertTrue(store.needAcknowledgement().isEmpty())
        assertEquals(Entitlement.member, store.entitlement)
    }

    @Test fun foregroundReadFindsApprovalEvenAfterProcessRestart() {
        assertEquals(RestoreOutcome.nothingFound, query(item(purchased = false)))
        val restarted = PlayMembership<Int>(setOf("year"))
        assertEquals(RestoreOutcome.restored, restarted.queried(restarted.revision, listOf(item())))
        assertEquals(Entitlement.member, restarted.entitlement)
        assertEquals(listOf(1), restarted.needAcknowledgement())
    }

    @Test fun partialUpdatesCannotRevokeAnotherProductOrCompleteItsCheckout() {
        query(item())
        val changes = listOf(item(2, "week", purchased = false), item(3, "other"))
        store.updated(changes)
        assertNull(store.outcome(changes, "year", 7))
        assertEquals(Entitlement.member, store.entitlement)
        assertEquals(listOf(1), store.active.map { it.key })
        store.updated(listOf(item(2, "week")))
        assertEquals(setOf(1, 2), store.active.map { it.key }.toSet())
    }

    @Test fun staleEmptyReadCannotUndoALiveApproval() {
        val started = store.revision
        store.updated(listOf(item()))
        assertEquals(RestoreOutcome.restored, store.queried(started, emptyList()))
        assertEquals(Entitlement.member, store.entitlement)
        assertEquals(RestoreOutcome.nothingFound, query())
        assertEquals(Entitlement.free, store.entitlement)
    }

    @Test fun failedRestoreIsNeverAbsenceOrCachedSuccess() {
        assertEquals(RestoreOutcome.failed, offline())
        query(item())
        assertEquals(RestoreOutcome.failed, offline())
        assertEquals(Entitlement.member, store.entitlement)
        assertEquals(1, store.active.size)
        assertEquals(RestoreOutcome.nothingFound, query(item(2, "other")))
        assertEquals(Entitlement.free, store.entitlement)
    }

    @Test fun retryUnacknowledgedItemsWithoutWithholdingMembership() {
        query(item(), item(2, "week", acknowledged = true))
        assertEquals(listOf(1), store.needAcknowledgement())
        store.acknowledged(1, false)
        assertEquals(Entitlement.member, store.entitlement)
        query(item())
        assertEquals(listOf(1), store.needAcknowledgement())
        store.acknowledged(1, true)
        store.updated(listOf(item()))
        assertTrue(store.needAcknowledgement().isEmpty())
    }

    @Test fun alreadyOwnedNeedsConfirmationAndDoesNotStartANewTrial() {
        assertEquals(PurchaseOutcome.Purchased(false), store.outcome(listOf(item(acknowledged = true)), "year", 7))
        assertEquals(PurchaseOutcome.Purchased(false), store.alreadyOwned(query(item())))
        assertEquals(PurchaseOutcome.Unavailable, store.alreadyOwned(offline()))
        assertEquals(PurchaseOutcome.Failed, store.alreadyOwned(query()))
    }
}
