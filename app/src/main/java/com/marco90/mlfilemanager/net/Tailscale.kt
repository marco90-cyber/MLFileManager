package com.marco90.mlfilemanager.net

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.marco90.mlfilemanager.data.AppLog
import com.marco90.mlfilemanager.data.AppSettings
import java.net.Inet4Address
import java.net.NetworkInterface

/** Tailscale: la VPN per raggiungere il server anche fuori casa. */
object Tailscale {
    private const val PACKAGE = "com.tailscale.ipn"

    /** IP Tailscale di questo dispositivo (100.64.0.0/10 su un'interfaccia VPN), null se non è attivo. */
    fun address(): String? = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && it.name.startsWith("tun") }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
            .firstOrNull { isTailscaleIp(it) }
    } catch (_: Exception) { null }

    fun isTailscaleIp(ip: String): Boolean {
        val p = ip.split('.').mapNotNull { it.toIntOrNull() }
        return p.size == 4 && p[0] == 100 && p[1] in 64..127
    }

    fun installed(ctx: Context): Boolean = ctx.packageManager.getLaunchIntentForPackage(PACKAGE) != null

    /**
     * Chiede a Tailscale di collegarsi (serve aver già fatto l'accesso nella sua app almeno una volta).
     * false = non installato o attivazione automatica spenta.
     */
    fun requestConnect(ctx: Context): Boolean {
        if (!AppSettings.get(ctx).tailscaleAuto || !installed(ctx)) return false
        if (address() != null) return true
        AppLog.i("Rete", "Accendo Tailscale")
        return try {
            ctx.sendBroadcast(Intent("$PACKAGE.CONNECT_VPN").setClassName(PACKAGE, "$PACKAGE.IPNReceiver"))
            true
        } catch (e: Exception) {
            AppLog.w("Rete", "Tailscale non si è acceso: ${e.message}")
            false
        }
    }

    /** Come [requestConnect], ma aspetta (al massimo 8 secondi) che la VPN sia su. Non usare sul thread principale. */
    fun connectAndWait(ctx: Context) {
        if (address() != null || !requestConnect(ctx)) return
        repeat(16) {
            if (address() != null) return
            Thread.sleep(500)
        }
    }

    /** Apre Tailscale, o la sua pagina di installazione. */
    fun open(ctx: Context) {
        val intent = ctx.packageManager.getLaunchIntentForPackage(PACKAGE)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$PACKAGE"))
        try { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
    }
}
