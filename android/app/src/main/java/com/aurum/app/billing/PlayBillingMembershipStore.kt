package com.aurum.app.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.acknowledgePurchase
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import com.aurum.app.data.Prefs
import com.aurum.core.BrandConfig
import com.aurum.core.Entitlement
import com.aurum.core.PlayMembership
import com.aurum.core.PlaySubscription
import com.aurum.core.PurchaseOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.Instant
import java.time.Period
import java.util.Currency

/**
 * Google Play Billing, used by release builds only. Product ids come from
 * Brand/brand.json (the same ids as the App Store products). Entitlement is
 * granted on purchase, even if acknowledgement needs another attempt.
 */
class PlayBillingMembershipStore(context: Context, private val brand: BrandConfig, private val prefs: Prefs) : MembershipStore {
    private val _entitlement = MutableStateFlow(Entitlement.free)
    override val entitlement: StateFlow<Entitlement> = _entitlement

    private val _trial = MutableStateFlow<TrialState>(TrialState.Unknown)
    override val trial: StateFlow<TrialState> = _trial

    private class Checkout(val product: String, val trialDays: Int) {
        val result = CompletableDeferred<PurchaseOutcome>()
    }

    // The application owns the listener. Only the wait for a result belongs to a screen.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ownership = PlayMembership<String>(productIds.toSet())
    private var checkout: Checkout? = null
    private val queryLock = Mutex()
    private val connectLock = Mutex()
    private val details = mutableMapOf<String, ProductDetails>()

    private val listener = PurchasesUpdatedListener { result, purchases ->
        scope.launch { updated(result.responseCode, purchases.orEmpty()) }
    }

    private val client: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener(listener)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .build()

    private val productIds get() = listOf(brand.products.yearly, brand.products.weekly)

    private suspend fun connect(): Boolean = connectLock.withLock {
        if (client.isReady) return true
        val done = CompletableDeferred<Boolean>()
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                done.complete(result.responseCode == BillingClient.BillingResponseCode.OK)
            }
            override fun onBillingServiceDisconnected() {
                done.complete(false)
            }
        })
        done.await()
    }

    override suspend fun refresh() {
        restore()
    }

    /** Serialize full reads, but never make a live approval wait for a slow read. */
    override suspend fun restore(): RestoreOutcome = withContext(Dispatchers.Main.immediate) {
        queryLock.withLock {
            val start = ownership.revision
            val flow = checkout
            val items = playRequest {
                if (!connect()) return@playRequest null
                val result = client.queryPurchasesAsync(
                    QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build(),
                )
                if (result.billingResult.responseCode == BillingClient.BillingResponseCode.OK) subscriptions(result.purchasesList) else null
            }
            val current = start == ownership.revision
            val outcome = ownership.queried(start, items)
            if (items != null && current) {
                // A foreground read can discover the purchase before the listener does.
                accept(items, flow?.takeIf { it === checkout }, publishOwnership = true)
            }
            outcome
        }
    }

    private fun subscriptions(purchases: List<Purchase>) = purchases.mapNotNull { purchase ->
        val purchased = when (purchase.purchaseState) {
            Purchase.PurchaseState.PURCHASED -> true
            Purchase.PurchaseState.PENDING -> false
            else -> return@mapNotNull null
        }
        PlaySubscription(
            purchase.purchaseToken, purchase.products, purchased, purchase.isAcknowledged,
            Instant.ofEpochMilli(purchase.purchaseTime), purchase.isAutoRenewing,
        )
    }

    private suspend fun updated(code: Int, purchases: List<Purchase>) {
        val flow = checkout
        when (code) {
            BillingClient.BillingResponseCode.OK -> {
                val items = subscriptions(purchases)
                if (items.isEmpty()) finish(flow, PurchaseOutcome.Failed)
                else accept(items, flow, publishOwnership = ownership.updated(items))
            }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                checkout = null
                finish(flow, ownership.alreadyOwned(restore()))
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> finish(flow, PurchaseOutcome.Cancelled)
            else -> finish(flow, PurchaseOutcome.Failed)
        }
    }

    private fun accept(items: List<PlaySubscription<String>>, flow: Checkout?, publishOwnership: Boolean) {
        val result = flow?.let { ownership.outcome(items, it.product, it.trialDays) }
        // A pending offer can be approved in a later process. An existing subscription
        // must keep its own trial length, even if a different offer is on screen.
        if (flow != null && result != null && items.any { flow.product in it.products && !it.acknowledged }) {
            prefs.setTrialDays(flow.product, flow.trialDays)
        }
        if (publishOwnership) publish()
        if (result != null) finish(flow, result)
    }

    private fun finish(flow: Checkout?, outcome: PurchaseOutcome) {
        if (flow == null) return
        if (checkout === flow) checkout = null
        flow.result.complete(outcome)
    }

    private fun publish() {
        val now = Instant.now()
        _trial.value = ownership.active.mapNotNull { item ->
            val days = item.products.maxOf { prefs.trialDays(it) }
            val end = item.boughtAt.plus(Duration.ofDays(days.toLong()))
            if (days > 0 && now.isBefore(end)) TrialState.Active(end, item.renews) else null
        }.maxByOrNull { it.endsAt } ?: TrialState.None
        _entitlement.value = ownership.entitlement
        for (key in ownership.needAcknowledgement()) {
            scope.launch {
                val result = playRequest {
                    client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(key).build())
                }
                ownership.acknowledged(key, result?.responseCode == BillingClient.BillingResponseCode.OK)
            }
        }
    }

    /** A disconnected service or missing reply isn't evidence that a subscription ended. */
    private suspend fun <T> playRequest(block: suspend () -> T): T? = try {
        withTimeoutOrNull(20_000L) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    override suspend fun plans(): Result<List<MembershipPlan>> {
        if (playRequest { connect() } != true) return Result.failure(IllegalStateException("Billing unavailable"))
        val params = QueryProductDetailsParams.newBuilder().setProductList(
            productIds.map {
                QueryProductDetailsParams.Product.newBuilder()
                    .setProductId(it)
                    .setProductType(BillingClient.ProductType.SUBS)
                    .build()
            },
        ).build()
        val result = playRequest { client.queryProductDetails(params) }
            ?: return Result.failure(IllegalStateException("Billing unavailable"))
        if (result.billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
            return Result.failure(IllegalStateException("Billing unavailable"))
        }
        val list = result.productDetailsList.orEmpty()
        list.forEach { details[it.productId] = it }
        return Result.success(list.mapNotNull(::plan).sortedBy { it.period != PlanPeriod.yearly })
    }

    private fun plan(product: ProductDetails): MembershipPlan? {
        val offer = bestOffer(product) ?: return null
        val phases = offer.pricingPhases.pricingPhaseList
        val paid = phases.lastOrNull { it.priceAmountMicros > 0 } ?: return null
        val trial = phases.firstOrNull { it.priceAmountMicros == 0L }?.let { days(it.billingPeriod) }
        val period = if (product.productId == brand.products.yearly) PlanPeriod.yearly else PlanPeriod.weekly
        val perWeek = if (period == PlanPeriod.yearly) {
            runCatching {
                val format = java.text.NumberFormat.getCurrencyInstance()
                format.currency = Currency.getInstance(paid.priceCurrencyCode)
                format.format(paid.priceAmountMicros / 1_000_000.0 / 52.0)
            }.getOrNull()
        } else null
        return MembershipPlan(product.productId, period, paid.formattedPrice, trial, perWeek)
    }

    /** Prefers an offer with a free trial the account is eligible for, then the base plan. */
    private fun bestOffer(product: ProductDetails): ProductDetails.SubscriptionOfferDetails? {
        val offers = product.subscriptionOfferDetails.orEmpty()
        return offers.firstOrNull { o -> o.pricingPhases.pricingPhaseList.any { it.priceAmountMicros == 0L } }
            ?: offers.firstOrNull { it.offerId == null }
            ?: offers.firstOrNull()
    }

    private fun days(iso: String): Int? = runCatching { Period.parse(iso).let { it.years * 365 + it.months * 30 + it.days } }.getOrNull()

    override suspend fun purchase(activity: Activity, plan: MembershipPlan): PurchaseOutcome {
        val product = details[plan.productId] ?: return PurchaseOutcome.Failed
        val offer = bestOffer(product) ?: return PurchaseOutcome.Failed
        val flowParams = BillingFlowParams.newBuilder().setProductDetailsParamsList(
            listOf(
                BillingFlowParams.ProductDetailsParams.newBuilder()
                    .setProductDetails(product)
                    .setOfferToken(offer.offerToken)
                    .build(),
            ),
        ).build()
        if (checkout?.result?.isActive == true) return PurchaseOutcome.Failed
        val flow = Checkout(plan.productId, plan(product)?.trialDays ?: 0)
        checkout = flow
        try {
            val launch = playRequest { client.launchBillingFlow(activity, flowParams) }
            if (launch == null) {
                finish(flow, PurchaseOutcome.Unavailable)
            } else if (launch.responseCode != BillingClient.BillingResponseCode.OK && checkout === flow) {
                scope.launch { updated(launch.responseCode, emptyList()) }
            }
            return flow.result.await()
        } finally {
            // Keep only the offer for a late callback, never the activity or its coroutine.
            flow.result.cancel()
        }
    }
}
