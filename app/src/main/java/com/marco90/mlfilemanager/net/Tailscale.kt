package com.marco90.mlfilemanager.net

import android.content.Context
import android.content.Intent
import android.net.Uri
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

    /** Apre Tailscale, o la sua pagina di installazione. */
    fun open(ctx: Context) {
        val intent = ctx.packageManager.getLaunchIntentForPackage(PACKAGE)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$PACKAGE"))
        try { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
    }
}
