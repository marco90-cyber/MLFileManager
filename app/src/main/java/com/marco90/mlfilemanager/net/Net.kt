package com.marco90.mlfilemanager.net

import android.content.Context
import android.media.MediaScannerConnection
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

data class NetStatus(
    val running: Boolean = false,
    val ftpUrl: String? = null,
    val httpUrl: String? = null,
    val user: String = "",
    val password: String = "",
    val clients: Int = 0,
    val error: String? = null,
) {
    /** Gli stessi indirizzi visti da un'altra rete (cavo USB, Tailscale). */
    fun ftpAt(ip: String) = ftpUrl?.withHost(ip)
    fun httpAt(ip: String) = httpUrl?.withHost(ip)

    /** Gli indirizzi attivi su una riga. */
    val urls get() = listOfNotNull(ftpUrl, httpUrl).joinToString("  ·  ")
}

/** "ftp://192.168.1.5:6235" con un altro indirizzo al posto dell'IP. */
private fun String.withHost(ip: String) = "${substringBefore("://")}://$ip:${substringAfterLast(':')}"

object Net {
    private val _status = MutableStateFlow(NetStatus())
    val status: StateFlow<NetStatus> = _status
    internal fun set(s: NetStatus) { _status.value = s }
    internal fun update(f: (NetStatus) -> NetStatus) { _status.value = f(_status.value) }

    private var appCtx: Context? = null
    fun init(ctx: Context) { appCtx = ctx.applicationContext }

    /** Aggiorna la galleria dopo un file arrivato o tolto dalla rete. */
    fun scan(f: File) {
        val c = appCtx ?: return
        MediaScannerConnection.scanFile(c, arrayOf(f.absolutePath), null, null)
    }

    /** Interfaccia del tethering USB: il nome cambia da telefono a telefono. */
    private fun isUsb(n: String) = n.startsWith("rndis") || n.startsWith("ncm") || n.startsWith("usb")

    /** IP del telefono sul tethering USB, se attivo. */
    fun usbAddress(): String? = addresses().firstOrNull { isUsb(it.first) }?.second

    /** Indirizzi IPv4 della rete locale: (nome interfaccia, indirizzo). Prima il Wi-Fi, poi l'hotspot. */
    fun addresses(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        try {
            NetworkInterface.getNetworkInterfaces()?.toList()?.forEach { ni ->
                if (!ni.isUp || ni.isLoopback) return@forEach
                ni.inetAddresses.toList().filterIsInstance<Inet4Address>().forEach { a ->
                    if (a.isSiteLocalAddress) out += ni.name to (a.hostAddress ?: return@forEach)
                }
            }
        } catch (_: Exception) { }
        return out.sortedBy { (n, _) ->
            when {
                n.startsWith("wlan0") -> 0
                n.startsWith("wlan") || n.startsWith("ap") || n.startsWith("swlan") -> 1
                isUsb(n) || n.startsWith("eth") -> 2
                // Rete mobile: sempre per ultima, i dispositivi vicini non la raggiungono.
                n.startsWith("rmnet") || n.startsWith("ccmni") -> 4
                else -> 3
            }
        }
    }

    /** Testo per lo stato della rete, come in File Manager+. */
    fun networkLabel(ctx: Context): String {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val names = addresses().map { it.first }
        return when {
            wifi -> "Wi-Fi connesso"
            names.any { it.startsWith("ap") || it.startsWith("swlan") || (it.startsWith("wlan") && it != "wlan0") } -> "Hotspot attivo"
            names.any { isUsb(it) } -> "Tethering USB attivo"
            names.isNotEmpty() -> "Rete locale disponibile"
            else -> "Wi-Fi non connesso"
        }
    }
}
