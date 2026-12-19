package com.marketmind.ai

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

object Notifier {
    const val CH_MONITOR = "monitor"
    const val CH_ALERT = "alerts"
    const val MONITOR_ID = 1001

    fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_MONITOR, "Background monitoring", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows that Market Mind AI is watching the market for you"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERT, "Trade alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Setups, price alerts, stop-loss and target alerts"
                enableVibration(true)
            },
        )
    }

    private fun openApp(ctx: Context): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP }
        return PendingIntent.getActivity(ctx, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun monitorNotification(ctx: Context, text: String): Notification =
        NotificationCompat.Builder(ctx, CH_MONITOR)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Market Mind AI is watching")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openApp(ctx))
            .build()

    @SuppressLint("MissingPermission")
    fun updateMonitor(ctx: Context, text: String) {
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return
        nm.notify(MONITOR_ID, monitorNotification(ctx, text))
    }

    /** Heads-up alert. Returns false if notifications are blocked. */
    @SuppressLint("MissingPermission")
    fun alert(ctx: Context, title: String, text: String, big: String = text): Boolean {
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return false
        val n = NotificationCompat.Builder(ctx, CH_ALERT)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(big))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx))
            .build()
        nm.notify((System.nanoTime() % Int.MAX_VALUE).toInt().coerceAtLeast(2000), n)
        return true
    }
}
