package com.infinitywebapps.edith.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import com.infinitywebapps.edith.MainActivity
import com.infinitywebapps.edith.R

/**
 * Keeps the glasses link (BLE + audio server) alive while the app is in the background.
 * Started only in hardware mode after Bluetooth permissions are granted.
 */
class EdithService : LifecycleService() {
    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel_service), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("EDITH is connected")
            .setContentText("Keeping the glasses link active")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        try {
            ServiceCompat.startForeground(this, 1, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0)
        } catch (e: Exception) {
            stopSelf() // missing permission on Android 14+: the app keeps working while open
        }
    }

    companion object {
        private const val CHANNEL = "edith_link"
        fun start(context: Context) = runCatching {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(Intent(context, EdithService::class.java))
            else context.startService(Intent(context, EdithService::class.java))
        }
        fun stop(context: Context) = context.stopService(Intent(context, EdithService::class.java))
    }
}
