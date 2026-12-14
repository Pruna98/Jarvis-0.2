package com.example.jarvis.receiver

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.jarvis.MainActivity

/**
 * Does not start the microphone service from BOOT_COMPLETED.
 * Android restricts microphone foreground-service launches from boot receivers.
 * It only offers a user-initiated resume path through a notification.
 */
class JarvisBootReceiver : BroadcastReceiver() {

    companion object {
        private const val PREFERENCES = "jarvis_voice_preferences"
        private const val CHANNEL_ID = "jarvis_voice_resume"
        private const val NOTIFICATION_ID = 1002
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED &&
            intent?.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (!preferences.getBoolean("enabled", false)) return

        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            preferences.edit().putBoolean("enabled", false).apply()
            return
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            // Keep the user's voice-mode preference. Opening the app manually can resume it.
            return
        }

        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Возобновление голосового режима",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Предложение включить голосовой режим Джарвиса после перезапуска"
                }
            )
        }

        val openApp = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            1002,
            openApp,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(com.example.jarvis.R.drawable.ic_jarvis_stat)
            .setContentTitle("Джарвис готов к запуску")
            .setContentText("Нажмите, чтобы восстановить голосовой режим")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Голосовой режим был включён до перезапуска устройства. " +
                        "Нажмите на уведомление, чтобы открыть Джарвис и возобновить прослушивание."
                )
            )
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }
}
