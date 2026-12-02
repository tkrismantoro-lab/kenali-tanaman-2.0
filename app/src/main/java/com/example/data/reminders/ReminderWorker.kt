package com.example.data.reminders

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** Berjalan sekali sehari (sekitar pukul 07.00) dan menampilkan pengingat bila ada tugas/masa coba. */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val store = ReminderStore(ctx)
        val today = TaskDates.today()

        if (store.remindersEnabled && store.lastTaskNotificationDay != today) {
            ReminderPlanner.taskDigest(store.loadTasks(), today)?.let { digest ->
                ReminderNotifier.showTasks(ctx, digest)
                store.lastTaskNotificationDay = today
            }
        }

        val now = System.currentTimeMillis()
        if (ReminderPlanner.shouldSendTrialReminder(now, store.trialEndMillis, store.trialReminderSent)) {
            val daysLeft = ((store.trialEndMillis - now + ReminderStore.DAY_MS - 1) / ReminderStore.DAY_MS).toInt().coerceAtLeast(1)
            ReminderNotifier.showTrialEnding(ctx, daysLeft)
            store.trialReminderSent = true
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "teman_kebun_daily_reminder"
        private const val REMINDER_HOUR = 7

        /** Pasang jadwal harian (aman dipanggil berkali-kali). */
        fun schedule(context: Context) {
            ReminderNotifier.ensureChannels(context)
            val request = PeriodicWorkRequestBuilder<ReminderWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(delayUntilNext(REMINDER_HOUR), TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        private fun delayUntilNext(hour: Int): Long {
            val now = Calendar.getInstance()
            val next = (now.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (!after(now)) add(Calendar.DAY_OF_YEAR, 1)
            }
            return next.timeInMillis - now.timeInMillis
        }
    }
}
