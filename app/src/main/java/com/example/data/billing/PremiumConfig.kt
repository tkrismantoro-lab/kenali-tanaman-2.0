package com.example.data.billing

import java.security.MessageDigest

/** Pengaturan langganan Kenali Tanaman Premium. Harus sama dengan yang dibuat di Play Console. */
object PremiumConfig {
    /** ID produk langganan di Play Console (Monetize → Subscriptions). */
    const val PRODUCT_ID = "premium"

    /** ID paket dasar (base plan) di dalam produk [PRODUCT_ID]. */
    const val BASE_PLAN_MONTHLY = "bulanan"
    const val BASE_PLAN_YEARLY = "tahunan"

    /**
     * Paket kredit (produk sekali beli "consumable" di Play Console → In-app products) → jumlah kredit.
     * 1 kredit = 1 analisis AI (identifikasi foto atau diagnosis Dokter Tanaman). Kredit tidak kedaluwarsa.
     * Harus sama dengan CREDIT_PACKS di functions/entitlement.js.
     */
    val CREDIT_PACKS: Map<String, Int> = linkedMapOf(
        "kredit_15" to 15,
        "kredit_40" to 40,
        "kredit_100" to 100,
    )

    /** Batas identifikasi foto per hari untuk pengguna gratis. */
    const val FREE_IDENTIFICATIONS_PER_DAY = 3

    /** Wilayah Cloud Functions (sama dengan functions/index.js). */
    const val FUNCTIONS_REGION = "asia-southeast2"
    const val VERIFY_FUNCTION = "verifyPlaySubscription"
    const val VERIFY_CREDIT_FUNCTION = "verifyCreditPurchase"
    const val USE_CREDIT_FUNCTION = "useCredit"
    const val REDEEM_PROMO_FUNCTION = "redeemPromoCode"
    const val DELETE_ACCOUNT_FUNCTION = "deleteAccount"

    /** Halaman Google Play untuk mengelola / membatalkan langganan. */
    fun manageSubscriptionUrl(packageName: String) =
        "https://play.google.com/store/account/subscriptions?sku=$PRODUCT_ID&package=$packageName"

    /** obfuscatedAccountId untuk Google Play: SHA-256 UID Firebase (hex), sama dengan functions/entitlement.js. */
    fun accountIdFor(uid: String): String =
        MessageDigest.getInstance("SHA-256").digest(uid.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
