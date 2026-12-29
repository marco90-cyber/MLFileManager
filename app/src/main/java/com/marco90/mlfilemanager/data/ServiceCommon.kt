package com.marco90.mlfilemanager.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import com.marco90.mlfilemanager.MainActivity

/** Ciò che serve sia al server ([com.marco90.mlfilemanager.net.NetService]) sia a [TransferService]. */

/** Tiene accesi processore e Wi-Fi a schermo spento, finché non si chiama [release]. */
class AwakeLocks(ctx: Context, name: String) {
    private val tag = "MLFileManager:$name"

    @Suppress("DEPRECATION")
    private val wifi = ctx.applicationContext.getSystemService(WifiManager::class.java)
        .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, tag).apply { acquire() }
    private val cpu = ctx.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag).apply { acquire() }

    fun release() {
        try { if (wifi.isHeld) wifi.release() } catch (_: Exception) { }
        try { if (cpu.isHeld) cpu.release() } catch (_: Exception) { }
    }
}

fun Service.goForeground(id: Int, n: Notification) {
    if (Build.VERSION.SDK_INT >= 34) startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    else startForeground(id, n)
}

/** Canale di notifica senza suono. */
fun Context.createQuietChannel(id: String, name: String) =
    getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel(id, name, NotificationManager.IMPORTANCE_LOW))

/** Toccando la notifica si apre l'app. */
fun Context.openAppIntent(): PendingIntent =
    PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
