package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.example.data.preferences.UserSessionPreferences
import com.example.data.reminders.PendingNavigation
import com.example.data.reminders.ReminderWorker
import com.example.data.firebase.configureAppCheck
import com.example.ui.navigation.KenaliTanamanRoot
import com.example.ui.theme.KenaliTanamanTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        PendingNavigation.set(intent?.getStringExtra(PendingNavigation.EXTRA_OPEN))
        ReminderWorker.schedule(applicationContext)
        enableEdgeToEdge()
        setContent {
            val prefs = remember { UserSessionPreferences(applicationContext) }
            val themeMode by prefs.themeMode.collectAsState(initial = UserSessionPreferences.THEME_SYSTEM)
            val systemDark = isSystemInDarkTheme()
            val dark = when (themeMode) {
                UserSessionPreferences.THEME_LIGHT -> false
                UserSessionPreferences.THEME_DARK -> true
                else -> systemDark
            }
            // Ikon status bar & navigasi ikut tema yang dipilih (bukan hanya tema HP).
            DisposableEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            KenaliTanamanTheme(darkTheme = dark) {
                KenaliTanamanRoot()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        configureAppCheck(this, intent)
        PendingNavigation.set(intent.getStringExtra(PendingNavigation.EXTRA_OPEN))
    }
}
