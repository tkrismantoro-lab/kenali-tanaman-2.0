package com.example.data.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

object ReminderNotifier {
    const val CHANNEL_TASKS = "care_tasks"
    const val CHANNEL_ACCOUNT = "account"
    private const val ID_TASKS = 1001
    private const val ID_TRIAL = 1002

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_TASKS, "Pengingat perawatan", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Tugas siram, pupuk, dan cek ulang tanaman setiap pagi"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ACCOUNT, "Langganan", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Pengingat sebelum masa coba gratis Premium berakhir"
            },
        )
    }

    fun canNotify(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        return Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun openIntent(context: Context, target: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(PendingNavigation.EXTRA_OPEN, target)
        return PendingIntent.getActivity(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    @android.annotation.SuppressLint("MissingPermission")
    fun showTasks(context: Context, digest: ReminderPlanner.TaskDigest) {
        if (!canNotify(context)) return
        ensureChannels(context)
        val style = NotificationCompat.InboxStyle()
        digest.lines.forEach { style.addLine(it) }
        val n = NotificationCompat.Builder(context, CHANNEL_TASKS)
            .setSmallIcon(R.drawable.ic_stat_leaf)
            .setColor(0xFF2E7D32.toInt())
            .setContentTitle(digest.title)
            .setContentText(digest.lines.firstOrNull() ?: "Buka kalender perawatan")
            .setStyle(style)
            .setContentIntent(openIntent(context, PendingNavigation.OPEN_CALENDAR, ID_TASKS))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        NotificationManagerCompat.from(context).notify(ID_TASKS, n)
    }

    @android.annotation.SuppressLint("MissingPermission")
    fun showTrialEnding(context: Context, daysLeft: Int) {
        if (!canNotify(context)) return
        ensureChannels(context)
        val text = "Masa coba gratis Teman Kebun Premium berakhir $daysLeft hari lagi. " +
            "Tidak ingin lanjut? Batalkan di Google Play sebelum tanggalnya, tanpa biaya."
        val n = NotificationCompat.Builder(context, CHANNEL_ACCOUNT)
            .setSmallIcon(R.drawable.ic_stat_leaf)
            .setColor(0xFF2E7D32.toInt())
            .setContentTitle("Masa coba Premium segera berakhir")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openIntent(context, PendingNavigation.OPEN_PREMIUM, ID_TRIAL))
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(ID_TRIAL, n)
    }
}
