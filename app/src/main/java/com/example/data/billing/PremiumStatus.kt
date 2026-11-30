package com.example.data.billing

import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

/** Status premium akun yang sedang masuk, dibaca dari Firestore `entitlements/{uid}`. */
data class PremiumStatus(
    val isPremium: Boolean = false,
    val loading: Boolean = true,
    val basePlanId: String? = null,
    val expiryMillis: Long? = null,
    val autoRenewing: Boolean = false,
    /** Saldo kredit analisis AI (untuk pengguna non-premium). */
    val credits: Int = 0,
) {
    /** Boleh memakai fitur analisis AI berbayar (Dokter Tanaman) saat ini. */
    val canUseAiAnalysis: Boolean get() = isPremium || credits > 0
}

object PremiumStatusSource {
    /**
     * Dokumen ini hanya ditulis oleh Cloud Function setelah diperiksa ke Google Play,
     * jadi tidak bisa dipalsukan dari HP.
     */
    fun observe(db: FirebaseFirestore, userId: String, isDemoMode: Boolean): Flow<PremiumStatus> {
        if (isDemoMode) return flowOf(PremiumStatus(isPremium = false, loading = false))
        return combine(observeEntitlement(db, userId), observeCredits(db, userId)) { status, credits ->
            status.copy(credits = credits)
        }
    }

    private fun observeCredits(db: FirebaseFirestore, userId: String): Flow<Int> = callbackFlow {
        val registration = db.collection("credits").document(userId)
            .addSnapshotListener { snapshot, _ ->
                trySend(snapshot?.getLong("balance")?.toInt()?.coerceAtLeast(0) ?: 0)
            }
        awaitClose { registration.remove() }
    }

    private fun observeEntitlement(db: FirebaseFirestore, userId: String): Flow<PremiumStatus> {
        return callbackFlow {
            val registration = db.collection("entitlements").document(userId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null || !snapshot.exists()) {
                        trySend(PremiumStatus(isPremium = false, loading = false))
                        return@addSnapshotListener
                    }
                    val expiry = snapshot.getTimestamp("expiryTime")?.toDate()?.time
                    val active = snapshot.getBoolean("active") == true &&
                        (expiry == null || expiry > System.currentTimeMillis())
                    trySend(
                        PremiumStatus(
                            isPremium = active,
                            loading = false,
                            basePlanId = snapshot.getString("basePlanId"),
                            expiryMillis = expiry,
                            autoRenewing = snapshot.getBoolean("autoRenewing") == true,
                        ),
                    )
                }
            awaitClose { registration.remove() }
        }
    }
}
