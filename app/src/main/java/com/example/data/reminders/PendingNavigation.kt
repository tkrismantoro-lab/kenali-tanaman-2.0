package com.example.data.reminders

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Tujuan layar dari notifikasi yang ditekan; dibaca oleh navigasi lalu dikosongkan. */
object PendingNavigation {
    const val EXTRA_OPEN = "teman_kebun_open"
    const val OPEN_CALENDAR = "calendar"
    const val OPEN_PREMIUM = "premium"

    private val _target = MutableStateFlow<String?>(null)
    val target: StateFlow<String?> = _target.asStateFlow()

    fun set(target: String?) {
        if (target != null) _target.value = target
    }

    fun consume() {
        _target.value = null
    }
}
