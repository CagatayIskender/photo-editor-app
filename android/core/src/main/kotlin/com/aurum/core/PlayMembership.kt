package com.aurum.core

import java.time.Instant

enum class RestoreOutcome { restored, nothingFound, failed }

sealed interface PurchaseOutcome {
    data class Purchased(val startedTrial: Boolean) : PurchaseOutcome
    data object Pending : PurchaseOutcome
    data object Cancelled : PurchaseOutcome
    data object Failed : PurchaseOutcome
    data object Unavailable : PurchaseOutcome
}

/** A paywall can stay on screen during its exit animation, or resume after a permission dialog. */
class PaywallCompletion {
    var finished = false
        private set

    fun dismiss() { finished = true }

    fun complete(entitlement: Entitlement, busy: Boolean, asking: Boolean): Boolean {
        if (finished || busy || asking || entitlement != Entitlement.member) return false
        finished = true
        return true
    }
}

/** A purchase identity stays in memory and out of messages and diagnostics. */
class PlaySubscription<K>(
    val key: K,
    val products: List<String>,
    val purchased: Boolean,
    val acknowledged: Boolean,
    val boughtAt: Instant,
    val renews: Boolean,
)

/** Called on one dispatcher. A callback is a change, only a current query is a snapshot. */
class PlayMembership<K>(private val productIds: Set<String>) {
    private val owned = mutableMapOf<K, PlaySubscription<K>>()
    private val acknowledging = mutableSetOf<K>()
    private val acknowledged = mutableSetOf<K>()
    var revision = 0L
        private set

    val active: Collection<PlaySubscription<K>> get() = owned.values
    val entitlement: Entitlement get() = if (owned.isEmpty()) Entitlement.free else Entitlement.member

    /** A failed query has no list. An approval received during the query takes precedence. */
    fun queried(start: Long, items: List<PlaySubscription<K>>?): RestoreOutcome {
        if (items == null) return RestoreOutcome.failed
        if (start == revision) {
            revision++
            owned.clear()
            addPurchased(items)
            acknowledged.retainAll(owned.keys)
        }
        return if (owned.isEmpty()) RestoreOutcome.nothingFound else RestoreOutcome.restored
    }

    /** Updates ownership even if no purchase screen is listening. */
    fun updated(items: List<PlaySubscription<K>>): Boolean {
        if (!addPurchased(items)) return false
        revision++
        return true
    }

    private fun addPurchased(items: List<PlaySubscription<K>>): Boolean {
        var changed = false
        for (item in items) {
            if (!item.purchased || item.products.none { it in productIds }) continue
            owned[item.key] = item
            if (item.acknowledged) acknowledged.add(item.key)
            changed = true
        }
        return changed
    }

    /** Only the offer being bought can report a pending approval or start a new trial. */
    fun outcome(items: Collection<PlaySubscription<K>>, product: String, trialDays: Int): PurchaseOutcome? {
        val matching = items.filter { product in it.products }
        return when {
            matching.any { it.purchased && !it.acknowledged } -> PurchaseOutcome.Purchased(trialDays > 0)
            matching.any { it.purchased } -> PurchaseOutcome.Purchased(startedTrial = false)
            matching.isNotEmpty() -> PurchaseOutcome.Pending
            else -> null
        }
    }

    fun alreadyOwned(result: RestoreOutcome): PurchaseOutcome = when (result) {
        RestoreOutcome.restored -> PurchaseOutcome.Purchased(startedTrial = false)
        RestoreOutcome.nothingFound -> PurchaseOutcome.Failed
        RestoreOutcome.failed -> PurchaseOutcome.Unavailable
    }

    /** Reserve each item once while Play answers. Failure leaves it eligible on the next refresh. */
    fun needAcknowledgement(): List<K> = owned.keys.filter { it !in acknowledged && acknowledging.add(it) }

    fun acknowledged(key: K, success: Boolean) {
        acknowledging.remove(key)
        if (success && key in owned) acknowledged.add(key)
    }
}
