package com.marco90.mlfilemanager.backup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.marco90.mlfilemanager.MainActivity
import com.marco90.mlfilemanager.R
import java.time.LocalDate

/** Quali avvisi mandare per il backup automatico. */
object BackupAlerts {
    const val DAILY = "daily"       // un solo avviso che si aggiorna con il totale del giorno
    const val EACH = "each"         // uno a ogni backup riuscito
    const val PROBLEMS = "problems" // solo se non riesce da un giorno
    const val OFF = "off"
}

object BackupNotify {
    private const val DONE = "backup"
    private const val PROBLEM = "backup_problem"
    private const val DAILY_ID = 45
    private const val PROBLEM_ID = 46
    private const val DAY = 24 * 60 * 60 * 1000L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("backup_notify", Context.MODE_PRIVATE)

    /** [copied] file appena copiati su [target] da un backup automatico. */
    fun copied(ctx: Context, mode: String, copied: Int, target: String) {
        val p = prefs(ctx)
        val today = LocalDate.now().toString()
        val total = (if (p.getString("day", "") == today) p.getInt("count", 0) else 0) + copied
        p.edit().putString("day", today).putInt("count", total).apply()
        when (mode) {
            BackupAlerts.DAILY -> show(ctx, DONE, DAILY_ID, "Backup foto", "${files(total)} oggi su $target")
            BackupAlerts.EACH -> show(ctx, DONE, (System.currentTimeMillis() % 100_000).toInt() + 10_000, "Backup foto", "${files(copied)} su $target")
        }
    }

    /** Il backup è andato bene (o non c'era niente da copiare): il problema è passato. */
    fun ok(ctx: Context) {
        prefs(ctx).edit().remove("failing").apply()
        ctx.getSystemService(NotificationManager::class.java).cancel(PROBLEM_ID)
    }

    /** Non riuscito: si avvisa solo se va avanti da più di un giorno. */
    fun failed(ctx: Context, mode: String, error: String) {
        val p = prefs(ctx)
        val now = System.currentTimeMillis()
        val since = p.getLong("failing", 0)
        if (since == 0L) p.edit().putLong("failing", now).apply()
        else if (mode != BackupAlerts.OFF && now - since >= DAY) show(ctx, PROBLEM, PROBLEM_ID, "Il backup delle foto non riesce da un giorno", error)
    }

    private fun files(n: Int) = if (n == 1) "1 file salvato" else "$n file salvati"

    private fun show(ctx: Context, channel: String, id: Int, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(DONE, "Backup foto", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(PROBLEM, "Problemi del backup", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(
            id,
            Notification.Builder(ctx, channel).setSmallIcon(R.drawable.ic_stat_net).setContentTitle(title)
                .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build()
        )
    }
}
