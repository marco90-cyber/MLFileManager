package com.marco90.mlfilemanager

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.marco90.mlfilemanager.data.AppLog
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.net.Net
import com.marco90.mlfilemanager.net.start

/** Server sempre attivo: riparte dopo il riavvio del dispositivo o un aggiornamento dell'app. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val s = AppSettings.get(context)
        if (s.netAutoStart && s.netDesired) {
            try { Net.start(context) } catch (e: Exception) { AppLog.e("Rete", "Riavvio automatico non riuscito", e) }
        }
    }
}
