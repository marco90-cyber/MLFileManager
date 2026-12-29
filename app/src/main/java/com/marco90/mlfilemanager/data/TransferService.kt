package com.marco90.mlfilemanager.data

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.marco90.mlfilemanager.R
import com.marco90.mlfilemanager.net.Net
import com.marco90.mlfilemanager.net.Transfers

/**
 * Tiene vive copie, spostamenti e trasferimenti anche a schermo spento o con l'app chiusa,
 * e mostra in notifica i totali con Pausa e Annulla.
 */
class TransferService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var locks: AwakeLocks? = null
    private var lastStart = 0

    private val ticker = object : Runnable {
        override fun run() {
            if (Jobs.list.value.isEmpty()) {
                // stopSelfResult: se nel frattempo è partita un'altra operazione, il servizio resta
                if (stopSelfResult(lastStart)) stopForeground(STOP_FOREGROUND_REMOVE)
                return
            }
            getSystemService(NotificationManager::class.java).notify(ID, build())
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createQuietChannel(CHANNEL, "Copie e trasferimenti")
        locks = AwakeLocks(this, "copy")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        goForeground(ID, build())
        when (intent?.action) {
            PAUSE -> Jobs.togglePauseAll()
            CANCEL -> Jobs.cancelAll()
        }
        handler.removeCallbacks(ticker)
        handler.postDelayed(ticker, 300)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        locks?.release()
        super.onDestroy()
    }

    private fun action(name: String, code: Int) =
        PendingIntent.getService(this, code, Intent(this, TransferService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)

    private fun build(): Notification {
        val binary = AppSettings.get(this).binaryUnits
        val jobs = Jobs.list.value
        val total = jobs.sumOf { it.total }
        val done = jobs.sumOf { it.done.coerceAtMost(it.total) }
        val speed = jobs.filter { !it.paused }.sumOf { it.speed }
        val paused = jobs.isNotEmpty() && jobs.all { it.paused }
        val percent = if (total > 0) (done * 100 / total).toInt() else null
        val title = (if (jobs.size == 1) jobs[0].title else "${jobs.size} operazioni in corso") +
            (percent?.let { " · $it%" } ?: "") + (if (paused) " · in pausa" else if (jobs.any { it.waiting }) " · in attesa del server" else "")
        val lines = ArrayList<String>()
        if (total > 0) lines += "${formatSize(done, binary)} di ${formatSize(total, binary)}"
        val files = jobs.sumOf { it.totalFiles }
        if (files > 0) lines += "${jobs.sumOf { it.files }} di $files file"
        if (speed > 0 && !paused && jobs.none { it.waiting }) lines += "${formatSize(speed, binary)}/s" +
            (if (total > 0) " · ${Transfers.etaText((total - done) / speed)} rimanenti" else "")
        jobs.firstOrNull()?.current?.takeIf { it.isNotEmpty() }?.let { lines += it }
        val server = Net.status.value
        if (server.running) lines += if (server.clients > 0) "Server collegato (${server.clients})" else "Server attivo"
        val text = lines.joinToString("\n").ifEmpty { "Preparazione…" }

        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_net)
            .setContentTitle(title)
            .setContentText(lines.take(3).joinToString(" · ").ifEmpty { "Preparazione…" })
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, if (paused) "Riprendi" else "Pausa", action(PAUSE, 2)).build())
            .addAction(Notification.Action.Builder(null, "Annulla", action(CANCEL, 3)).build())
        b.setProgress(100, percent ?: 0, percent == null)
        return b.build()
    }

    companion object {
        private const val CHANNEL = "copy"
        private const val ID = 43
        private const val PAUSE = "pause"
        private const val CANCEL = "cancel"
    }
}
