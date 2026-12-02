package com.example.data.reminders

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Salinan kecil daftar tugas di HP, ditulis setiap kali aplikasi menerima data kebun terbaru.
 * Pengingat harian membaca salinan ini, sehingga notifikasi tetap muncul tanpa membuka aplikasi
 * dan tanpa akses internet (berlaku juga untuk Mode Demo).
 */
class ReminderStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("teman_kebun_reminders", Context.MODE_PRIVATE)

    data class TaskEntry(val title: String, val plantName: String, val dueDay: Long)

    var remindersEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    /** Simpan tugas yang BELUM selesai beserta harinya. */
    fun saveTasks(entries: List<TaskEntry>, enabled: Boolean) {
        val arr = JSONArray()
        entries.take(MAX_TASKS).forEach {
            arr.put(JSONObject().put("t", it.title).put("p", it.plantName).put("d", it.dueDay))
        }
        prefs.edit().putString(KEY_TASKS, arr.toString()).putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun loadTasks(): List<TaskEntry> {
        val raw = prefs.getString(KEY_TASKS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                TaskEntry(o.optString("t"), o.optString("p"), o.optLong("d"))
            }
        }.getOrDefault(emptyList())
    }

    fun clearTasks() = prefs.edit().remove(KEY_TASKS).apply()

    /** Hari terakhir notifikasi tugas dikirim, agar tidak dobel di hari yang sama. */
    var lastTaskNotificationDay: Long
        get() = prefs.getLong(KEY_LAST_DAY, Long.MIN_VALUE)
        set(value) = prefs.edit().putLong(KEY_LAST_DAY, value).apply()

    /** Masa coba Premium: dicatat saat pengguna memulai uji coba gratis. */
    fun recordTrial(startMillis: Long, trialDays: Int) {
        if (prefs.getLong(KEY_TRIAL_END, 0L) > 0L) return
        prefs.edit()
            .putLong(KEY_TRIAL_END, startMillis + trialDays * DAY_MS)
            .putBoolean(KEY_TRIAL_NOTIFIED, false)
            .apply()
    }

    val trialEndMillis: Long get() = prefs.getLong(KEY_TRIAL_END, 0L)

    var trialReminderSent: Boolean
        get() = prefs.getBoolean(KEY_TRIAL_NOTIFIED, false)
        set(value) = prefs.edit().putBoolean(KEY_TRIAL_NOTIFIED, value).apply()

    /** Izin notifikasi sudah pernah ditanyakan (Android 13+), agar tidak ditanya terus-menerus. */
    var permissionAsked: Boolean
        get() = prefs.getBoolean(KEY_PERMISSION_ASKED, false)
        set(value) = prefs.edit().putBoolean(KEY_PERMISSION_ASKED, value).apply()

    companion object {
        private const val KEY_ENABLED = "enabled"
        private const val KEY_TASKS = "tasks"
        private const val KEY_LAST_DAY = "last_task_day"
        private const val KEY_TRIAL_END = "trial_end"
        private const val KEY_TRIAL_NOTIFIED = "trial_notified"
        private const val KEY_PERMISSION_ASKED = "permission_asked"
        private const val MAX_TASKS = 200
        const val DAY_MS = 86_400_000L
        /** Pengingat masa coba dikirim sekian hari sebelum tagihan pertama. */
        const val TRIAL_REMINDER_DAYS_BEFORE = 2
    }
}
