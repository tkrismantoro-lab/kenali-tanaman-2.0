package com.example.data.billing

import android.content.Context
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Jatah identifikasi gratis per hari, disimpan di HP per akun.
 * Hanya dipakai untuk pengguna yang belum premium.
 */
class FreeQuota(context: Context, private val userId: String) {
    private val prefs = context.applicationContext.getSharedPreferences("free_quota", Context.MODE_PRIVATE)

    private val _remaining = MutableStateFlow(readRemaining())
    val remaining: StateFlow<Int> = _remaining.asStateFlow()

    private fun key() = "$userId|${LocalDate.now()}"

    private fun readRemaining(): Int =
        (PremiumConfig.FREE_IDENTIFICATIONS_PER_DAY - prefs.getInt(key(), 0)).coerceAtLeast(0)

    /** Hitung ulang (mis. sudah berganti hari). */
    fun refresh() {
        _remaining.value = readRemaining()
    }

    /** Dipanggil setelah identifikasi berhasil. */
    fun consume() {
        val k = key()
        prefs.edit().putInt(k, prefs.getInt(k, 0) + 1).apply()
        refresh()
    }
}
