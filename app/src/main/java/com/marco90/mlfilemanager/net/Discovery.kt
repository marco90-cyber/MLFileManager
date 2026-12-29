package com.marco90.mlfilemanager.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import com.marco90.mlfilemanager.data.AppLog
import com.marco90.mlfilemanager.data.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** Un dispositivo trovato sulla rete (o salvato). */
data class RemoteDevice(
    /** Nome mostrato (nome del telefono). */
    val name: String,
    val host: String,
    val port: Int,
    /** true = File Manager+ (altra app), false = MLFileManager. */
    val fmPlus: Boolean = false,
    /** true se trovato ora sulla rete. */
    val online: Boolean = true,
    /** true = aggiunto a mano con IP e porta. */
    val manual: Boolean = false,
    /** Secondo indirizzo (Tailscale), usato quando quello locale non risponde. */
    val alt: String = "",
) {
    val appName: String get() = if (fmPlus) "File Manager+" else "MLFileManager"
    val key: String get() = if (manual) "man:$host:$port" else (if (fmPlus) "fm+:" else "ml:") + name
}

/**
 * Ricerca automatica in rete locale (DNS-SD / mDNS, come stampanti e Chromecast).
 * - MLFileManager si annuncia come `_mlfilemanager._tcp` quando il server FTP è acceso.
 * - Cerca gli altri MLFileManager e anche i telefoni con File Manager+ (`_fmtransferftp._tcp`).
 */
object Discovery {
    const val TYPE_ML = "_mlfilemanager._tcp"
    const val TYPE_FMPLUS = "_fmtransferftp._tcp"

    private val _devices = MutableStateFlow<List<RemoteDevice>>(emptyList())
    val devices: StateFlow<List<RemoteDevice>> = _devices

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching

    /** Nome con cui questo telefono si è annunciato (per non mostrare sé stesso). */
    @Volatile var ownName: String? = null
        private set

    fun deviceName(ctx: Context): String =
        Settings.Global.getString(ctx.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() }
            ?: "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"

    /** Nome del telefono da mettere nel saluto FTP, per chi lo trova senza mDNS. */
    @Volatile var bannerName: String = ""
        private set

    // ---------- Annuncio (lato server) ----------

    private var regListener: NsdManager.RegistrationListener? = null

    fun register(ctx: Context, port: Int) {
        unregister(ctx)
        bannerName = deviceName(ctx)
        val nsd = ctx.getSystemService(NsdManager::class.java) ?: return
        val info = NsdServiceInfo().apply {
            serviceName = deviceName(ctx)
            serviceType = TYPE_ML
            setPort(port)
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(s: NsdServiceInfo) {
                ownName = s.serviceName
                AppLog.i("Rete", "Annunciato in rete come «${s.serviceName}»")
            }
            override fun onRegistrationFailed(s: NsdServiceInfo, code: Int) { AppLog.w("Rete", "Annuncio in rete non riuscito ($code)") }
            override fun onServiceUnregistered(s: NsdServiceInfo) {}
            override fun onUnregistrationFailed(s: NsdServiceInfo, code: Int) {}
        }
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
            regListener = l
        } catch (e: Exception) { AppLog.w("Rete", "Annuncio in rete non riuscito: ${e.message}") }
    }

    fun unregister(ctx: Context) {
        val l = regListener ?: return
        regListener = null
        ownName = null
        try { ctx.getSystemService(NsdManager::class.java)?.unregisterService(l) } catch (_: Exception) { }
    }

    // ---------- Ricerca (lato client) ----------

    private val listeners = ArrayList<NsdManager.DiscoveryListener>()
    private val found = LinkedHashMap<String, RemoteDevice>()
    private val pending = ArrayDeque<Pair<NsdServiceInfo, Boolean>>()
    private var resolving = false
    private var nsdRef: NsdManager? = null
    private var users = 0

    @Synchronized
    fun start(ctx: Context, known: () -> List<RemoteDevice> = { emptyList() }) {
        users++
        if (listeners.isNotEmpty()) return
        val nsd = ctx.getSystemService(NsdManager::class.java) ?: return
        nsdRef = nsd
        synchronized(found) { found.clear(); fromSaved.clear() }
        publish()
        _searching.value = true
        startModemScan(ctx.applicationContext, known)
        for ((type, fm) in listOf(TYPE_ML to false, TYPE_FMPLUS to true)) {
            val l = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(t: String) {}
                override fun onDiscoveryStopped(t: String) {}
                override fun onStartDiscoveryFailed(t: String, code: Int) { AppLog.w("Rete", "Ricerca $t non avviata ($code)") }
                override fun onStopDiscoveryFailed(t: String, code: Int) {}
                override fun onServiceFound(s: NsdServiceInfo) {
                    if (!fm && s.serviceName == ownName) return
                    enqueue(s, fm)
                }
                override fun onServiceLost(s: NsdServiceInfo) {
                    val key = (if (fm) "fm+:" else "ml:") + s.serviceName
                    synchronized(found) { found.remove(key) }
                    publish()
                }
            }
            try {
                nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l)
                listeners += l
            } catch (e: Exception) { AppLog.w("Rete", "Ricerca non avviata: ${e.message}") }
        }
    }

    @Synchronized
    fun stop() {
        users = (users - 1).coerceAtLeast(0)
        if (users > 0) return
        scanner?.interrupt()
        scanner = null
        val nsd = nsdRef ?: return
        listeners.forEach { try { nsd.stopServiceDiscovery(it) } catch (_: Exception) { } }
        listeners.clear()
        synchronized(pending) { pending.clear() }
        _searching.value = false
    }

    // ---------- Ricerca oltre il modem (es. telefono in tethering USB su un Fritzbox) ----------
    // L'mDNS non attraversa il router: si chiede al router (UPnP) il suo indirizzo esterno
    // e si cerca il server FTP di MLFileManager in quella rete.

    private var scanner: Thread? = null

    private fun startModemScan(ctx: Context, known: () -> List<RemoteDevice>) {
        val port = AppSettings.get(ctx).netPort
        scanner = thread(isDaemon = true) {
            try {
                while (true) {
                    probeSaved(known())
                    scanBehindModem(ctx, port)
                    Thread.sleep(10_000)
                }
            } catch (_: InterruptedException) { }
        }
    }

    private fun scanBehindModem(ctx: Context, port: Int) {
        val external = routerExternalIp(ctx) ?: return
        val prefix = external.substringBeforeLast('.')
        val pool = Executors.newFixedThreadPool(48)
        val results = try {
            pool.invokeAll((1..254).map { "$prefix.$it" }.filter { it != external }.map { ip ->
                Callable { probe(ip, port) }
            }).mapNotNull { try { it.get() } catch (_: ExecutionException) { null } }
        } finally { pool.shutdownNow() }
        synchronized(found) {
            results.forEach { found[it.key] = it }
        }
        if (results.isNotEmpty()) publish()
    }

    /** Chiavi dei server salvati che risultano accesi solo perché hanno risposto all'indirizzo noto. */
    private val fromSaved = HashSet<String>()

    /** Gli annunci non passano da Tailscale: i server salvati si provano ai loro indirizzi. */
    private fun probeSaved(saved: List<RemoteDevice>) {
        for (d in saved) {
            if (d.fmPlus) continue
            val up = listOf(d.host, d.alt).any { it.isNotEmpty() && probe(it, d.port, 3000) != null }
            synchronized(found) {
                if (up) {
                    if (d.key !in found) { found[d.key] = d.copy(online = true); fromSaved += d.key }
                } else if (fromSaved.remove(d.key)) found.remove(d.key)
            }
            publish()
        }
    }

    /** Indirizzo esterno del router, solo se è privato (quindi un'altra rete locale dietro di lui). */
    private fun routerExternalIp(ctx: Context): String? = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val gateway = (listOfNotNull(cm.activeNetwork) + cm.allNetworks)
            .filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == false }
            .firstNotNullOfOrNull { n ->
                cm.getLinkProperties(n)?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            }
        if (gateway == null) null else Socket().use { s ->
            s.connect(InetSocketAddress(gateway, 49000), 1500)
            s.soTimeout = 2500
            val body = "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
                "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>" +
                "<u:GetExternalIPAddress xmlns:u=\"urn:schemas-upnp-org:service:WANIPConnection:1\"/></s:Body></s:Envelope>"
            val request = "POST /igdupnp/control/WANIPConn1 HTTP/1.1\r\nHost: $gateway:49000\r\n" +
                "Content-Type: text/xml; charset=\"utf-8\"\r\n" +
                "SOAPAction: \"urn:schemas-upnp-org:service:WANIPConnection:1#GetExternalIPAddress\"\r\n" +
                "Content-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
            s.getOutputStream().write(request.toByteArray())
            s.getOutputStream().flush()
            val reply = StringBuilder()
            val reader = s.getInputStream().bufferedReader()
            val buf = CharArray(1024)
            while (reply.length < 16_000 && "</NewExternalIPAddress>" !in reply) {
                val n = reader.read(buf)
                if (n < 0) break
                reply.appendRange(buf, 0, n)
            }
            Regex("<NewExternalIPAddress>([0-9.]+)</NewExternalIPAddress>").find(reply)?.groupValues?.get(1)
                ?.takeIf { InetAddress.getByName(it).isSiteLocalAddress }
        }
    } catch (_: Exception) { null }

    /** Un server FTP di MLFileManager risponde a questo indirizzo? */
    private fun probe(ip: String, port: Int, wait: Int = 700): RemoteDevice? = try {
        Socket().use { s ->
            s.connect(InetSocketAddress(ip, port), wait)
            s.soTimeout = maxOf(1500, wait)
            val hello = s.getInputStream().bufferedReader().readLine().orEmpty()
            if (!hello.startsWith("220 MLFileManager")) null
            else RemoteDevice(hello.substringAfter('|', "").trim().ifEmpty { "Telefono $ip" }, ip, port)
        }
    } catch (_: Exception) { null }

    private fun publish() {
        _devices.value = synchronized(found) { found.values.sortedBy { it.name.lowercase() } }
    }

    // Android risolve un servizio alla volta: coda
    private fun enqueue(s: NsdServiceInfo, fm: Boolean) {
        synchronized(pending) {
            pending.addLast(s to fm)
            if (resolving) return
            resolving = true
        }
        next()
    }

    private fun next() {
        val (s, fm) = synchronized(pending) {
            val n = pending.removeFirstOrNull()
            if (n == null) { resolving = false; return }
            n
        }
        val nsd = nsdRef ?: run { synchronized(pending) { resolving = false }; return }
        @Suppress("DEPRECATION")
        try {
            nsd.resolveService(s, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, code: Int) { next() }
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = hostOf(info)
                    if (host != null && !(fm.not() && info.serviceName == ownName)) {
                        val d = RemoteDevice(info.serviceName, host, info.port, fm)
                        synchronized(found) { found[d.key] = d; fromSaved.remove(d.key) }
                        AppLog.d("Rete", "Trovato ${d.appName}: ${d.name} ($host:${d.port})")
                        publish()
                    }
                    next()
                }
            })
        } catch (_: Exception) { next() }
    }

    @Suppress("DEPRECATION")
    private fun hostOf(info: NsdServiceInfo): String? {
        if (Build.VERSION.SDK_INT >= 34) {
            info.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress?.let { return it }
            info.hostAddresses.firstOrNull()?.hostAddress?.let { return it }
        }
        return info.host?.hostAddress
    }
}
