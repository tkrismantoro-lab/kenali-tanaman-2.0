package com.example.data.billing

import com.example.data.reminders.ReminderStore
import android.app.Activity
import android.content.Context
import android.util.Log
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.google.android.gms.tasks.Tasks
import com.google.firebase.functions.FirebaseFunctions
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Satu pilihan paket di layar langganan. */
data class PlanOption(
    val basePlanId: String,
    val offerToken: String,
    /** Harga berulang, mis. "Rp25.000". */
    val price: String,
    /** "bulan" atau "tahun". */
    val periodLabel: String,
    /** Lama masa coba gratis dalam hari, bila ditawarkan ke akun ini. */
    val trialDays: Int?,
    /** Harga berulang dalam mikro (1 rupiah = 1.000.000), untuk menghitung harga per bulan & hemat. */
    val priceMicros: Long = 0L,
    /** Kode mata uang, mis. "IDR". */
    val currencyCode: String = "IDR",
    internal val productDetails: ProductDetails,
)

/** Satu paket kredit (produk sekali beli) di layar Premium. */
data class CreditPack(
    val productId: String,
    val credits: Int,
    /** Harga, mis. "Rp14.900". */
    val price: String,
    internal val productDetails: ProductDetails,
    internal val offerToken: String?,
)

/**
 * Google Play Billing untuk langganan Teman Kebun Premium dan paket kredit.
 *
 * Alurnya: tampilkan paket ([loadPlans]) → [launchPurchase] → Google Play memanggil
 * [onPurchasesUpdated] → token dikirim ke Cloud Function `verifyPlaySubscription`, yang memeriksa
 * ke Google Play lalu menulis `entitlements/{uid}`. Status premium dibaca dari dokumen itu
 * ([PremiumStatusSource]), bukan dari HP.
 */
class BillingRepository private constructor(context: Context) : PurchasesUpdatedListener {
    private val reminderStore = ReminderStore(context.applicationContext)

    /** Lama masa coba paket yang sedang dibeli (null = tanpa uji coba), untuk pengingat hari ke-5. */
    @Volatile
    private var pendingTrialDays: Int? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val client: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    private val _plans = MutableStateFlow<List<PlanOption>>(emptyList())
    val plans: StateFlow<List<PlanOption>> = _plans.asStateFlow()

    private val _creditPacks = MutableStateFlow<List<CreditPack>>(emptyList())
    val creditPacks: StateFlow<List<CreditPack>> = _creditPacks.asStateFlow()

    private val _plansError = MutableStateFlow<String?>(null)
    val plansError: StateFlow<String?> = _plansError.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** Pesan untuk pengguna (berhasil, dibatalkan, error). */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    @Volatile
    private var currentUserId: String? = null

    private suspend fun ensureConnected(): Boolean {
        if (client.isReady) return true
        return suspendCancellableCoroutine { cont ->
            client.startConnection(
                object : BillingClientStateListener {
                    override fun onBillingSetupFinished(billingResult: BillingResult) {
                        if (cont.isActive) cont.resume(billingResult.responseCode == BillingClient.BillingResponseCode.OK)
                    }

                    override fun onBillingServiceDisconnected() {
                        // Sambungan dipulihkan otomatis (enableAutoServiceReconnection).
                    }
                },
            )
        }
    }

    /** Memuat paket bulanan & tahunan dari Google Play beserta harga lokalnya. */
    fun loadPlans() {
        scope.launch {
            _plansError.value = null
            if (!ensureConnected()) {
                _plansError.value = "Google Play Billing tidak tersedia di perangkat ini."
                return@launch
            }
            val params = QueryProductDetailsParams.newBuilder()
                .setProductList(
                    listOf(
                        QueryProductDetailsParams.Product.newBuilder()
                            .setProductId(PremiumConfig.PRODUCT_ID)
                            .setProductType(BillingClient.ProductType.SUBS)
                            .build(),
                    ),
                )
                .build()
            val details = suspendCancellableCoroutine<List<ProductDetails>?> { cont ->
                client.queryProductDetailsAsync(params) { result, queryResult ->
                    if (!cont.isActive) return@queryProductDetailsAsync
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        cont.resume(queryResult.productDetailsList)
                    } else {
                        Log.w(TAG, "queryProductDetails failed: ${result.responseCode} ${result.debugMessage}")
                        cont.resume(null)
                    }
                }
            }
            if (details == null) {
                _plansError.value = "Gagal memuat paket langganan. Periksa koneksi lalu coba lagi."
                return@launch
            }
            val options = details.flatMap { toPlanOptions(it) }
            _plans.value = options
            _creditPacks.value = queryCreditPacks()
            if (options.isEmpty()) {
                _plansError.value = "Paket langganan belum tersedia. Aplikasi harus dipasang dari Google Play " +
                    "(jalur pengujian) dan produk \"${PremiumConfig.PRODUCT_ID}\" sudah aktif di Play Console."
            }
        }
    }

    /** Membuka layar pembayaran Google Play untuk [plan]. */
    fun launchPurchase(activity: Activity, plan: PlanOption, userId: String) {
        currentUserId = userId
        pendingTrialDays = plan.trialDays
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(plan.productDetails)
                        .setOfferToken(plan.offerToken)
                        .build(),
                ),
            )
            .setObfuscatedAccountId(PremiumConfig.accountIdFor(userId))
            .build()
        val result = client.launchBillingFlow(activity, flowParams)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            _messages.tryEmit("Tidak bisa membuka pembayaran Google Play (kode ${result.responseCode}).")
        }
    }

    private suspend fun queryCreditPacks(): List<CreditPack> {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                PremiumConfig.CREDIT_PACKS.keys.map { id ->
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(id)
                        .setProductType(BillingClient.ProductType.INAPP)
                        .build()
                },
            )
            .build()
        val details = suspendCancellableCoroutine<List<ProductDetails>> { cont ->
            client.queryProductDetailsAsync(params) { result, queryResult ->
                if (!cont.isActive) return@queryProductDetailsAsync
                cont.resume(
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) queryResult.productDetailsList else emptyList(),
                )
            }
        }
        return details.mapNotNull { d ->
            val credits = PremiumConfig.CREDIT_PACKS[d.getProductId()] ?: return@mapNotNull null
            val offer = d.getOneTimePurchaseOfferDetailsList()?.firstOrNull()
            val price = offer?.getFormattedPrice() ?: d.getOneTimePurchaseOfferDetails()?.getFormattedPrice()
                ?: return@mapNotNull null
            CreditPack(d.getProductId(), credits, price, d, offer?.getOfferToken()?.takeIf { it.isNotEmpty() })
        }.sortedBy { it.credits }
    }

    /** Membuka layar pembayaran Google Play untuk paket kredit. */
    fun launchCreditPurchase(activity: Activity, pack: CreditPack, userId: String) {
        currentUserId = userId
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(pack.productDetails)
        pack.offerToken?.let { productParams.setOfferToken(it) }
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productParams.build()))
            .setObfuscatedAccountId(PremiumConfig.accountIdFor(userId))
            .build()
        val result = client.launchBillingFlow(activity, flowParams)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            _messages.tryEmit("Tidak bisa membuka pembayaran Google Play (kode ${result.responseCode}).")
        }
    }

    /**
     * Memotong 1 kredit setelah analisis AI berhasil (pengguna non-premium).
     * Mengembalikan saldo baru, atau null bila gagal (mis. tanpa internet).
     */
    suspend fun useCredit(): Int? = withContext(Dispatchers.IO) {
        try {
            val callable = FirebaseFunctions.getInstance(PremiumConfig.FUNCTIONS_REGION)
                .getHttpsCallable(PremiumConfig.USE_CREDIT_FUNCTION)
            val data = Tasks.await(callable.call(hashMapOf<String, Any>()), 20, TimeUnit.SECONDS).data as? Map<*, *>
            (data?.get("balance") as? Number)?.toInt()
        } catch (e: Exception) {
            Log.w(TAG, "useCredit failed", e)
            null
        }
    }

    /**
     * Menghapus akun & semua data di server (Cloud Function deleteAccount).
     * Mengembalikan null bila berhasil, atau pesan error.
     */
    suspend fun deleteAccount(): String? = withContext(Dispatchers.IO) {
        try {
            val callable = FirebaseFunctions.getInstance(PremiumConfig.FUNCTIONS_REGION)
                .getHttpsCallable(PremiumConfig.DELETE_ACCOUNT_FUNCTION)
            Tasks.await(callable.call(hashMapOf<String, Any>()), 60, TimeUnit.SECONDS)
            null
        } catch (e: Exception) {
            Log.w(TAG, "deleteAccount failed", e)
            (e.cause ?: e).message ?: "Akun belum bisa dihapus. Coba lagi nanti."
        }
    }

    /** Menukar kode promo menjadi kredit. Hasilnya dikirim lewat [messages]. */
    fun redeemPromoCode(code: String) {
        scope.launch {
            _busy.value = true
            try {
                val data = withContext(Dispatchers.IO) {
                    val callable = FirebaseFunctions.getInstance(PremiumConfig.FUNCTIONS_REGION)
                        .getHttpsCallable(PremiumConfig.REDEEM_PROMO_FUNCTION)
                    Tasks.await(callable.call(hashMapOf("code" to code.trim())), 20, TimeUnit.SECONDS).data as? Map<*, *>
                }
                val credits = (data?.get("credits") as? Number)?.toInt() ?: 0
                val balance = (data?.get("balance") as? Number)?.toInt()
                _messages.tryEmit("Kode berhasil: +$credits kredit." + (balance?.let { " Saldo sekarang: $it kredit." } ?: ""))
            } catch (e: Exception) {
                Log.w(TAG, "redeemPromoCode failed", e)
                // Pesan dari Cloud Function sudah dalam Bahasa Indonesia (mis. "Kode ini sudah pernah Anda pakai.").
                _messages.tryEmit((e.cause ?: e).message ?: "Kode promo tidak bisa dipakai.")
            } finally {
                _busy.value = false
            }
        }
    }

    override fun onPurchasesUpdated(billingResult: BillingResult, purchases: List<Purchase>?) {
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val uid = currentUserId ?: return
                pendingTrialDays?.let { days ->
                    purchases.orEmpty()
                        .firstOrNull { PremiumConfig.PRODUCT_ID in it.products && it.purchaseState == Purchase.PurchaseState.PURCHASED }
                        ?.let { reminderStore.recordTrial(it.purchaseTime, days) }
                }
                pendingTrialDays = null
                scope.launch { processPurchases(purchases.orEmpty(), uid, announce = true) }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> _messages.tryEmit("Pembelian dibatalkan.")
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                _messages.tryEmit("Anda sudah berlangganan. Memulihkan langganan…")
                currentUserId?.let { restorePurchases(it) }
            }
            else -> _messages.tryEmit("Pembelian gagal (kode ${billingResult.responseCode}). Silakan coba lagi.")
        }
    }

    /** Memeriksa ulang langganan aktif di akun Google Play ini (saat aplikasi dibuka / "Pulihkan"). */
    fun restorePurchases(userId: String, announce: Boolean = true) {
        currentUserId = userId
        scope.launch {
            if (!ensureConnected()) return@launch
            val purchases = queryOwned(BillingClient.ProductType.SUBS) + queryOwned(BillingClient.ProductType.INAPP)
            if (purchases.isEmpty() && announce) {
                _messages.tryEmit("Tidak ada langganan aktif di akun Google Play ini.")
            }
            processPurchases(purchases, userId, announce)
        }
    }

    private suspend fun queryOwned(productType: String): List<Purchase> {
        val params = QueryPurchasesParams.newBuilder().setProductType(productType).build()
        return suspendCancellableCoroutine { cont ->
            client.queryPurchasesAsync(params) { result, list ->
                if (!cont.isActive) return@queryPurchasesAsync
                cont.resume(if (result.responseCode == BillingClient.BillingResponseCode.OK) list else emptyList())
            }
        }
    }

    private suspend fun processPurchases(purchases: List<Purchase>, userId: String, announce: Boolean) {
        for (purchase in purchases) {
            val creditProduct = purchase.products.firstOrNull { it in PremiumConfig.CREDIT_PACKS }
            if (creditProduct != null) {
                when (purchase.purchaseState) {
                    Purchase.PurchaseState.PENDING ->
                        if (announce) _messages.tryEmit("Pembayaran masih diproses. Kredit masuk setelah pembayaran selesai.")
                    Purchase.PurchaseState.PURCHASED -> grantCredits(purchase, creditProduct, announce)
                }
                continue
            }
            if (PremiumConfig.PRODUCT_ID !in purchase.products) continue
            when (purchase.purchaseState) {
                Purchase.PurchaseState.PENDING ->
                    if (announce) _messages.tryEmit("Pembayaran masih diproses. Premium aktif setelah pembayaran selesai.")
                Purchase.PurchaseState.PURCHASED -> verifyAndAcknowledge(purchase, userId, announce)
            }
        }
    }

    private suspend fun verifyAndAcknowledge(purchase: Purchase, userId: String, announce: Boolean) {
        _busy.value = true
        try {
            val data = withContext(Dispatchers.IO) {
                val callable = FirebaseFunctions.getInstance(PremiumConfig.FUNCTIONS_REGION)
                    .getHttpsCallable(PremiumConfig.VERIFY_FUNCTION)
                Tasks.await(
                    callable.call(hashMapOf("purchaseToken" to purchase.purchaseToken, "productId" to PremiumConfig.PRODUCT_ID)),
                    30,
                    TimeUnit.SECONDS,
                ).data as? Map<*, *>
            }
            val active = data?.get("active") == true
            if (!purchase.isAcknowledged) acknowledge(purchase)
            if (announce) {
                _messages.tryEmit(
                    if (active) "Premium aktif. Terima kasih sudah berlangganan!" else "Langganan ditemukan tetapi tidak aktif.",
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "verifyPlaySubscription failed", e)
            // Tasks.await membungkus error asli (mis. FirebaseFunctionsException) dalam ExecutionException.
            val reason: String? = (e.cause ?: e).message
            if (announce) {
                _messages.tryEmit(
                    "Pembayaran berhasil, tetapi status premium belum bisa diperiksa" +
                        (reason?.let { " ($it)" } ?: "") + ". Buka layar Premium lalu tekan \"Pulihkan pembelian\".",
                )
            }
        } finally {
            _busy.value = false
        }
    }

    /** Kirim pembelian kredit ke server (menambah saldo sekali saja), lalu "konsumsi" agar bisa dibeli lagi. */
    private suspend fun grantCredits(purchase: Purchase, productId: String, announce: Boolean) {
        _busy.value = true
        try {
            val data = withContext(Dispatchers.IO) {
                val callable = FirebaseFunctions.getInstance(PremiumConfig.FUNCTIONS_REGION)
                    .getHttpsCallable(PremiumConfig.VERIFY_CREDIT_FUNCTION)
                Tasks.await(
                    callable.call(hashMapOf("purchaseToken" to purchase.purchaseToken, "productId" to productId)),
                    30,
                    TimeUnit.SECONDS,
                ).data as? Map<*, *>
            }
            consume(purchase)
            if (announce) {
                val granted = (data?.get("granted") as? Number)?.toInt() ?: 0
                val balance = (data?.get("balance") as? Number)?.toInt()
                _messages.tryEmit("$granted kredit ditambahkan." + (balance?.let { " Saldo sekarang: $it kredit." } ?: ""))
            }
        } catch (e: Exception) {
            Log.e(TAG, "verifyCreditPurchase failed", e)
            val reason: String? = (e.cause ?: e).message
            if (announce) {
                _messages.tryEmit(
                    "Pembayaran berhasil, tetapi kredit belum bisa ditambahkan" + (reason?.let { " ($it)" } ?: "") +
                        ". Tekan \"Pulihkan pembelian\" untuk mencoba lagi.",
                )
            }
        } finally {
            _busy.value = false
        }
    }

    private suspend fun consume(purchase: Purchase) {
        val params = ConsumeParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build()
        suspendCancellableCoroutine { cont ->
            client.consumeAsync(params) { result, _ ->
                if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                    Log.w(TAG, "consumeAsync: ${result.responseCode} ${result.debugMessage}")
                }
                if (cont.isActive) cont.resume(Unit)
            }
        }
    }

    private suspend fun acknowledge(purchase: Purchase) {
        val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build()
        suspendCancellableCoroutine { cont ->
            client.acknowledgePurchase(params) { result ->
                if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                    Log.w(TAG, "acknowledgePurchase: ${result.responseCode} ${result.debugMessage}")
                }
                if (cont.isActive) cont.resume(Unit)
            }
        }
    }

    companion object {
        private const val TAG = "BillingRepository"

        @Volatile
        private var instance: BillingRepository? = null

        fun get(context: Context): BillingRepository =
            instance ?: synchronized(this) {
                instance ?: BillingRepository(context.applicationContext).also { instance = it }
            }

        /**
         * Mengubah satu produk menjadi pilihan paket. Untuk tiap base plan dipilih penawaran masa coba
         * gratis bila Google Play menawarkannya ke akun ini, kalau tidak dipakai harga normal base plan.
         */
        internal fun toPlanOptions(details: ProductDetails): List<PlanOption> {
            val offers = details.getSubscriptionOfferDetails().orEmpty()
            return offers.groupBy { it.getBasePlanId() }.mapNotNull { (basePlanId, planOffers) ->
                val trialOffer = planOffers.firstOrNull { offer ->
                    offer.getOfferId() != null &&
                        offer.getPricingPhases().getPricingPhaseList().any { it.getPriceAmountMicros() == 0L }
                }
                val chosen = trialOffer ?: planOffers.firstOrNull { it.getOfferId() == null } ?: planOffers.first()
                val phases = chosen.getPricingPhases().getPricingPhaseList()
                val recurring = phases.lastOrNull() ?: return@mapNotNull null
                val trialPhase = phases.firstOrNull { it.getPriceAmountMicros() == 0L }
                PlanOption(
                    basePlanId = basePlanId,
                    offerToken = chosen.getOfferToken(),
                    price = recurring.getFormattedPrice(),
                    periodLabel = periodLabel(recurring.getBillingPeriod()),
                    trialDays = trialPhase?.let { isoPeriodDays(it.getBillingPeriod()) },
                    priceMicros = recurring.getPriceAmountMicros(),
                    currencyCode = recurring.getPriceCurrencyCode(),
                    productDetails = details,
                )
            }.sortedBy { if (it.basePlanId == PremiumConfig.BASE_PLAN_MONTHLY) 0 else 1 }
        }

        /** "P1M" → "bulan", "P1Y" → "tahun", "P3M" → "3 bulan". */
        internal fun periodLabel(iso: String): String {
            val match = Regex("""P(\d+)([DWMY])""").matchEntire(iso) ?: return iso
            val n = match.groupValues[1].toInt()
            val unit = when (match.groupValues[2]) {
                "D" -> "hari"
                "W" -> "minggu"
                "M" -> "bulan"
                else -> "tahun"
            }
            return if (n == 1) unit else "$n $unit"
        }

        /** "P7D" → 7, "P1W" → 7, "P1M" → 30. */
        internal fun isoPeriodDays(iso: String): Int? {
            val match = Regex("""P(\d+)([DWMY])""").matchEntire(iso) ?: return null
            val n = match.groupValues[1].toInt()
            return when (match.groupValues[2]) {
                "D" -> n
                "W" -> n * 7
                "M" -> n * 30
                else -> n * 365
            }
        }
    }
}
