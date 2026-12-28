package com.marco90.mlfilemanager.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.marco90.mlfilemanager.MainActivity
import com.marco90.mlfilemanager.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicInteger

/** Stato di un'operazione (copia, spostamento, invio...) con i totali di tutti i file. */
data class JobState(
    val id: Int,
    val title: String,
    val current: String = "",
    val done: Long = 0,
    val total: Long = 0,
    val files: Int = 0,
    val totalFiles: Int = 0,
    val currentDone: Long = 0,
    val currentTotal: Long = 0,
    /** byte al secondo */
    val speed: Long = 0,
    val paused: Boolean = false,
    val preparing: Boolean = true,
    /** Il server non risponde: si aspetta che torni. */
    val waiting: Boolean = false,
) {
    val fraction get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f
    /** secondi rimanenti per tutti i file, -1 se non calcolabile */
    val eta get() = if (total > 0 && speed > 0 && !paused && !waiting) (total - done).coerceAtLeast(0) / speed else -1L
}

/** Operazioni in corso: le mostrano il riquadro nell'app e la notifica di [TransferService]. */
object Jobs {
    private const val DONE_CHANNEL = "done"

    private val _list = MutableStateFlow<List<JobState>>(emptyList())
    val list: StateFlow<List<JobState>> = _list

    /** false = l'utente ha scelto "In background". */
    val showDialog = MutableStateFlow(true)

    private val trackers = HashMap<Int, JobTracker>()
    private val ids = AtomicInteger(0)
    internal var app: Context? = null

    fun init(ctx: Context) {
        app = ctx.applicationContext
        ctx.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(DONE_CHANNEL, "Operazioni completate", NotificationManager.IMPORTANCE_LOW))
    }

    @Synchronized
    fun begin(title: String): JobTracker {
        val t = JobTracker(ids.incrementAndGet(), title)
        trackers[t.id] = t
        _list.value = _list.value + JobState(t.id, title)
        showDialog.value = true
        app?.let {
            try { ContextCompat.startForegroundService(it, Intent(it, TransferService::class.java)) }
            catch (e: Exception) { AppLog.w("File", "Servizio trasferimenti non avviato: ${e.message}") }
        }
        return t
    }

    @Synchronized
    internal fun publish(s: JobState) {
        _list.value = _list.value.map { if (it.id == s.id) s else it }
    }

    @Synchronized
    internal fun end(id: Int) {
        trackers.remove(id)
        _list.value = _list.value.filter { it.id != id }
    }

    @Synchronized private fun tracker(id: Int) = trackers[id]

    fun togglePause(id: Int) { tracker(id)?.togglePause() }
    fun cancel(id: Int) { tracker(id)?.cancel() }

    @Synchronized private fun all() = trackers.values.toList()
    fun togglePauseAll() {
        val pause = _list.value.any { !it.paused }
        all().forEach { it.setPause(pause) }
    }
    fun cancelAll() = all().forEach { it.cancel() }

    /** Avviso finale (resta in notifica anche se l'app è chiusa). */
    internal fun notifyDone(id: Int, title: String, message: String) {
        val c = app ?: return
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        c.getSystemService(NotificationManager::class.java).notify(
            1000 + id,
            Notification.Builder(c, DONE_CHANNEL).setSmallIcon(R.drawable.ic_stat_net).setContentTitle(title)
                .setContentText(message).setStyle(Notification.BigTextStyle().bigText(message))
                .setContentIntent(open).setAutoCancel(true).build()
        )
    }
}

/** Contatore di un'operazione: byte e file totali, velocità, pausa. */
class JobTracker internal constructor(val id: Int, private val title: String) {
    @Volatile var paused = false
        private set
    /** Come annullare l'operazione (impostato da chi la avvia). */
    @Volatile var onCancel: (() -> Unit)? = null

    private var s = JobState(id, title)
    private val started = System.currentTimeMillis()
    private var lastPublish = 0L
    private var sampleTime = started
    private var sampleBytes = 0L
    private var speed = 0.0

    @Synchronized
    fun totals(bytes: Long, files: Int) {
        s = s.copy(total = bytes, totalFiles = files, preparing = false)
        sampleTime = System.currentTimeMillis()
        push(true)
    }

    /** Nuova fase della stessa operazione (es. scarica, poi invia): l'avanzamento riparte da zero. */
    @Synchronized
    fun restart(bytes: Long, files: Int) {
        s = s.copy(total = bytes, totalFiles = files, done = 0, files = 0, preparing = false)
        sampleBytes = 0
        sampleTime = System.currentTimeMillis()
        push(true)
    }

    @Synchronized
    fun file(name: String, size: Long) {
        s = s.copy(current = name, currentDone = 0, currentTotal = size, preparing = false)
        push(false)
    }

    @Synchronized
    fun bytes(n: Long) {
        s = s.copy(done = s.done + n, currentDone = s.currentDone + n)
        val now = System.currentTimeMillis()
        val dt = now - sampleTime
        if (dt >= 500) {
            val inst = (s.done - sampleBytes).coerceAtLeast(0) * 1000.0 / dt
            speed = if (speed == 0.0) inst else speed * 0.7 + inst * 0.3
            sampleTime = now
            sampleBytes = s.done
        }
        push(false)
    }

    @Synchronized
    fun fileDone() { s = s.copy(files = s.files + 1); push(false) }

    /** Il file corrente riparte da [offset] byte (ripresa, o da capo con 0). */
    @Synchronized
    fun at(offset: Long) {
        s = s.copy(done = s.done - s.currentDone + offset, currentDone = offset)
        sampleBytes = s.done
        sampleTime = System.currentTimeMillis()
        push(true)
    }

    @Synchronized
    fun waiting(on: Boolean) {
        if (s.waiting == on) return
        s = s.copy(waiting = on)
        speed = 0.0
        push(true)
    }

    /** Elementi spostati all'istante, senza copiare byte. */
    @Synchronized
    fun skip(name: String, bytes: Long, files: Int) {
        s = s.copy(current = name, done = s.done + bytes, files = s.files + files, currentDone = 0, currentTotal = 0)
        sampleBytes += bytes
        push(false)
    }

    /** Aspetta qui finché l'operazione è in pausa. */
    suspend fun gate() { while (paused) delay(200) }

    fun togglePause() = setPause(!paused)

    @Synchronized
    fun setPause(p: Boolean) {
        paused = p
        sampleTime = System.currentTimeMillis()
        sampleBytes = s.done
        push(true)
    }

    fun cancel() { paused = false; onCancel?.invoke() }

    private fun push(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastPublish < 250) return
        lastPublish = now
        s = s.copy(speed = speed.toLong(), paused = paused)
        Jobs.publish(s)
    }

    fun finish(message: String?) {
        Jobs.end(id)
        // L'avviso serve solo per le operazioni lunghe
        if (message != null && System.currentTimeMillis() - started > 4000) Jobs.notifyDone(id, title.removeSuffix(" in corso") + " terminato", message)
    }
}
