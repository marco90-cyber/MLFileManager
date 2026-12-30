package com.marco90.mlfilemanager.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.marco90.mlfilemanager.MainActivity
import com.marco90.mlfilemanager.R
import com.marco90.mlfilemanager.data.AppLog
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.data.AwakeLocks
import com.marco90.mlfilemanager.data.createQuietChannel
import com.marco90.mlfilemanager.data.goForeground
import com.marco90.mlfilemanager.data.openAppIntent
import com.marco90.mlfilemanager.net.Discovery
import com.marco90.mlfilemanager.net.FtpServer
import com.marco90.mlfilemanager.net.HttpServer
import com.marco90.mlfilemanager.net.Net
import com.marco90.mlfilemanager.net.NetStatus
import com.marco90.mlfilemanager.net.Transfers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Tiene accesi i server mentre si ricevono file: FTP (lo trova MLFileManager sul telefono) e browser.
 * L'orologio di solito usa il Bluetooth del telefono e spegne il Wi-Fi: qui lo si chiede e lo si tiene acceso.
 */
class ReceiveService : Service() {
    private var ftp: FtpServer? = null
    private var http: HttpServer? = null
    private var locks: AwakeLocks? = null
    private var wifi: ConnectivityManager.NetworkCallback? = null
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var ftpClients = 0
    private var lastUse = 0L
    private var lastText = ""
    /** APK già presenti: quelli nuovi si propongono da installare. */
    private var known: Set<String>? = null
    private var checkedUploads = emptySet<Long>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        createQuietChannel(CHANNEL, "Ricezione file")
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL_APK, "APK ricevuti", NotificationManager.IMPORTANCE_HIGH))
        goForeground(ID, notification("In attesa di file"))
        if (ftp == null && http == null) startAll()
        return START_NOT_STICKY
    }

    private fun startAll() {
        val s = AppSettings.get(this)
        val root = Storage.root(this)
        val user = s.netUser.trim().ifEmpty { "mlapps" }
        val pwd = s.netPassword
        val port = s.netPort
        val errors = ArrayList<String>()
        try {
            ftp = FtpServer(root, port, user, pwd, s.netShowHidden, false) { n -> ftpClients = n }.also { it.start() }
        } catch (e: Exception) { errors += "FTP: ${e.message}" }
        try {
            val page = assets.open("web.html").bufferedReader().use { it.readText() }
                .replace("del telefono", "dell'orologio").replace("sul telefono", "sull'orologio")
            http = HttpServer(port + 1, root, user, pwd, s.netShowHidden, false, page).also { it.startServer() }
        } catch (e: Exception) { errors += "Browser: ${e.message}" }
        if (ftp == null && http == null) {
            AppLog.e("Rete", errors.joinToString())
            Net.set(NetStatus(error = errors.joinToString("\n")))
            stopSelf()
            return
        }
        locks = AwakeLocks(this, "ricevi")
        lastUse = SystemClock.elapsedRealtime()
        checkedUploads = Transfers.items.value.map { it.id }.toSet()
        scope.launch { known = Storage.apks(this@ReceiveService).map { it.absolutePath }.toSet() }
        Net.set(NetStatus(running = true, user = user, password = pwd, error = errors.joinToString("\n").ifEmpty { null }))
        AppLog.i("Rete", "Ricezione avviata in ${root.absolutePath}")
        requestWifi(port)
        handler.post(ticker)
    }

    private fun requestWifi(port: Int) {
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                AppLog.i("Rete", "Wi-Fi pronto")
                handler.post { if (ftp != null) Discovery.register(this@ReceiveService, port) }
            }
        }
        try {
            // Solo rete locale: va bene anche un Wi-Fi senza Internet
            val r = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            getSystemService(ConnectivityManager::class.java).requestNetwork(r, cb)
            wifi = cb
        } catch (e: Exception) { AppLog.w("Rete", "Wi-Fi non richiesto: ${e.message}") }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (ftp == null && http == null) return
            val ip = Net.addresses().firstOrNull()?.second
            val port = AppSettings.get(this@ReceiveService).netPort
            val clients = ftpClients + (http?.recentClients() ?: 0)
            Net.update { st ->
                st.copy(
                    ftpUrl = if (ftp != null && ip != null) "ftp://$ip:$port" else null,
                    httpUrl = if (http != null && ip != null) "http://$ip:${port + 1}" else null,
                    clients = clients,
                )
            }
            val items = Transfers.items.value
            val active = items.filter { it.active }
            lookForNewApks(items)
            val now = SystemClock.elapsedRealtime()
            if (active.isNotEmpty() || clients > 0) lastUse = now
            if (now - lastUse > IDLE_MS) {
                AppLog.i("Rete", "Ricezione spenta: nessuno collegato da 15 minuti")
                stopSelf()
                return
            }
            val text = when {
                active.isNotEmpty() -> active[0].name + " · " + Transfers.summary(active[0])
                ip == null -> "In attesa del Wi-Fi"
                else -> "Pronto: $ip"
            }
            if (text != lastText) {
                lastText = text
                getSystemService(NotificationManager::class.java).notify(ID, notification(text))
            }
            handler.postDelayed(this, 1000)
        }
    }

    /** A ogni arrivo finito guarda se c'è un APK nuovo (via FTP il nome vero arriva solo dopo la rinomina). */
    private fun lookForNewApks(items: List<Transfers.Item>) {
        val ended = items.filter { it.upload && !it.active && it.ok }.map { it.id }.toSet()
        if ((ended - checkedUploads).isEmpty()) return
        checkedUploads = checkedUploads + ended
        handler.postDelayed({
            scope.launch {
                val before = known ?: return@launch
                val all = Storage.apks(this@ReceiveService)
                known = all.map { it.absolutePath }.toSet()
                val new = all.firstOrNull { it.absolutePath !in before } ?: return@launch
                received.value = new.absolutePath
                notifyApk(new)
            }
        }, 1500)
    }

    private fun notifyApk(f: File) {
        val open = PendingIntent.getActivity(
            this, 2,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_APK, f.absolutePath)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, CHANNEL_APK).setSmallIcon(R.drawable.ic_stat_net)
            .setContentTitle("APK ricevuto").setContentText(f.name).setContentIntent(open).setAutoCancel(true).build()
        getSystemService(NotificationManager::class.java).notify(ID_APK, n)
    }

    private fun notification(text: String): Notification {
        val stop = PendingIntent.getService(this, 1, Intent(this, ReceiveService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_net)
            .setContentTitle("Ricezione file").setContentText(text).setContentIntent(openAppIntent())
            .setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Spegni", stop).build()).build()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        Discovery.unregister(this)
        wifi?.let { try { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } catch (_: Exception) { } }
        ftp?.stop(); ftp = null
        http?.stop(); http = null
        locks?.release()
        scope.cancel()
        // Se il server non è partito resta scritto il motivo
        Net.update { NetStatus(error = if (it.running) null else it.error) }
        super.onDestroy()
    }

    companion object {
        private const val STOP = "stop"
        private const val CHANNEL = "ricevi"
        private const val CHANNEL_APK = "apk"
        private const val ID = 42
        const val ID_APK = 43
        private const val IDLE_MS = 15 * 60 * 1000L

        /** Ultimo APK arrivato, finché l'app non lo mostra. */
        val received = MutableStateFlow<String?>(null)

        fun start(ctx: Context) = ContextCompat.startForegroundService(ctx, Intent(ctx, ReceiveService::class.java))
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, ReceiveService::class.java)) }
    }
}
