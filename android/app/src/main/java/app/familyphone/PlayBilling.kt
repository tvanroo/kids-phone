package app.familyphone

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

internal const val PLAY_SUBSCRIPTION_PRODUCT_ID = "family_phone_household"
internal const val PLAY_BASE_PLAN_MONTHLY = "monthly"
internal const val PLAY_BASE_PLAN_ANNUAL = "annual"

internal class PlayBillingManager(
    ctx: Context,
    private val onStatus: (String) -> Unit,
    private val onVerifiedPurchase: (purchaseToken: String, basePlanId: String) -> Unit,
) : PurchasesUpdatedListener {

    private var productDetails: ProductDetails? = null
    private var lastBasePlanId: String = PLAY_BASE_PLAN_MONTHLY
    private var connected = false

    private val client: BillingClient = BillingClient.newBuilder(ctx.applicationContext)
        .setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .build()

    fun connect(onReady: (Boolean, String) -> Unit) {
        if (connected && productDetails != null) {
            onReady(true, "Google Play billing ready.")
            return
        }
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    connected = true
                    queryProduct(onReady)
                } else {
                    connected = false
                    onReady(false, "Google Play billing unavailable (${result.debugMessage.ifBlank { "not installed from Play Store" }}).")
                }
            }

            override fun onBillingServiceDisconnected() {
                connected = false
            }
        })
    }

    private fun queryProduct(onReady: (Boolean, String) -> Unit) {
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(PLAY_SUBSCRIPTION_PRODUCT_ID)
            .setProductType(BillingClient.ProductType.SUBS)
            .build()
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(listOf(product))
            .build()
        client.queryProductDetailsAsync(params) { result, list ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK && list.isNotEmpty()) {
                productDetails = list.first()
                onReady(true, "Google Play billing ready.")
                restorePurchases(userInitiated = false)
            } else {
                productDetails = null
                onReady(false, "Subscription product not yet published on Google Play Console.")
            }
        }
    }

    fun launchSubscription(activity: Activity, basePlanId: String) {
        lastBasePlanId = basePlanId
        val details = productDetails
        if (details == null) {
            onStatus("Google Play product unavailable on this sideloaded build. You can manage your plan at familyphone.app.")
            return
        }
        val offer = details.subscriptionOfferDetails
            ?.firstOrNull { it.basePlanId == basePlanId }
            ?: run {
                onStatus("Offer '$basePlanId' is not configured yet in Google Play Console.")
                return
            }
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
            .setOfferToken(offer.offerToken)
            .build()
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productParams))
            .build()
        val result = client.launchBillingFlow(activity, flowParams)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            onStatus("Could not open Google Play checkout (${result.debugMessage}).")
        }
    }

    fun restorePurchases(userInitiated: Boolean = false) {
        if (!connected) {
            if (userInitiated) {
                onStatus("Google Play billing is not connected yet.")
            }
            return
        }
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()
        client.queryPurchasesAsync(params) { result, purchases ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                if (userInitiated) {
                    onStatus("Could not check Google Play purchases (${result.debugMessage.ifBlank { result.responseCode.toString() }}).")
                }
                return@queryPurchasesAsync
            }
            val matching = purchases.filter {
                it.purchaseState == Purchase.PurchaseState.PURCHASED &&
                    it.products.contains(PLAY_SUBSCRIPTION_PRODUCT_ID)
            }
            if (matching.isEmpty()) {
                if (userInitiated) {
                    onStatus("No active Google Play subscription found for this account.")
                }
                return@queryPurchasesAsync
            }
            matching.forEach { purchase ->
                handlePurchased(purchase)
            }
        }
    }

    private fun handlePurchased(purchase: Purchase) {
        if (!purchase.isAcknowledged) {
            val ack = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchase.purchaseToken)
                .build()
            client.acknowledgePurchase(ack) { ackResult ->
                if (ackResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    onVerifiedPurchase(purchase.purchaseToken, lastBasePlanId)
                } else {
                    onStatus("Purchase acknowledgement pending. Try again shortly.")
                }
            }
        } else {
            onVerifiedPurchase(purchase.purchaseToken, lastBasePlanId)
        }
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                purchases.orEmpty()
                    .filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
                    .forEach { handlePurchased(it) }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> onStatus("Purchase canceled.")
            else -> onStatus("Billing error: ${result.debugMessage.ifBlank { result.responseCode.toString() }}")
        }
    }

    fun destroy() {
        runCatching { client.endConnection() }
    }
}
