package com.example.data.reminders

/** Logika murni pengingat (tanpa Android), supaya mudah diuji. */
object ReminderPlanner {
    data class TaskDigest(val title: String, val lines: List<String>)

    /** Ringkasan tugas yang jatuh tempo hari ini atau sudah terlewat; null bila tidak ada. */
    fun taskDigest(tasks: List<ReminderStore.TaskEntry>, today: Long): TaskDigest? {
        val due = tasks.filter { it.dueDay <= today }.sortedBy { it.dueDay }
        if (due.isEmpty()) return null
        val overdue = due.count { it.dueDay < today }
        val title = when {
            due.size == 1 -> "Tugas kebun hari ini: ${due[0].title}"
            overdue > 0 -> "${due.size} tugas kebun menunggu ($overdue terlewat)"
            else -> "${due.size} tugas kebun hari ini"
        }
        val lines = due.take(6).map { t ->
            val late = if (t.dueDay < today) " (terlewat)" else ""
            "${t.title} · ${t.plantName}$late"
        } + if (due.size > 6) listOf("dan ${due.size - 6} tugas lainnya") else emptyList()
        return TaskDigest(title, lines)
    }

    /** Apakah pengingat masa coba Premium perlu dikirim sekarang. */
    fun shouldSendTrialReminder(nowMillis: Long, trialEndMillis: Long, alreadySent: Boolean): Boolean {
        if (alreadySent || trialEndMillis <= 0L) return false
        val start = trialEndMillis - ReminderStore.TRIAL_REMINDER_DAYS_BEFORE * ReminderStore.DAY_MS
        return nowMillis in start until trialEndMillis
    }
}
