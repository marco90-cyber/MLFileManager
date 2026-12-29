package com.marco90.mlfilemanager.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.net.DeviceStore
import com.marco90.mlfilemanager.net.RemoteDevice
import com.marco90.mlfilemanager.net.Tailscale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

private fun answers(host: String, port: Int, ms: Int) =
    try { Socket().use { it.connect(InetSocketAddress(host, port), ms) }; true } catch (_: Exception) { false }

/** Server salvati con lo stato, in home e in Strumenti/Rete. Dai tre puntini (o tenendo premuto) si modificano. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SavedServers(nav: Nav, tailscaleCard: Boolean = true) {
    val ctx = LocalContext.current
    val s = AppSettings.get(ctx)
    val cs = MaterialTheme.colorScheme
    val version = DeviceStore.version
    val servers = remember(version) { DeviceStore.saved(ctx).map { it.device }.sortedBy { it.name.lowercase() } }
    var edit by remember { mutableStateOf<RemoteDevice?>(null) }
    var forget by remember { mutableStateOf<RemoteDevice?>(null) }
    if (servers.isEmpty()) return
    var tailscale by remember { mutableStateOf(Tailscale.address()) }
    // 0 = non risponde, 1 = in rete locale, 2 = via Tailscale. Per dispositivo intero: cambiando indirizzo si ricontrolla
    val online by produceState(emptyMap<RemoteDevice, Int>(), servers) {
        while (true) {
            value = withContext(Dispatchers.IO) {
                coroutineScope {
                    servers.map { d ->
                        async {
                            d to when {
                                answers(d.host, d.port, 1500) -> 1
                                d.alt.isNotEmpty() && answers(d.alt, d.port, 3000) -> 2
                                else -> 0
                            }
                        }
                    }.map { it.await() }.toMap()
                }
            }
            tailscale = Tailscale.address()
            delay(8000)
        }
    }
    SectionTitle("Server salvati")
    Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(24.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        servers.forEach { d ->
            val up = online[d]
            val state = when (up) {
                null -> "Controllo…"
                1 -> "Collegabile"
                2 -> "Collegabile con Tailscale"
                else -> if (d.alt.isNotEmpty() && tailscale == null && s.tailscaleAuto) "Tocca: provo con Tailscale" else "Non raggiungibile"
            }
            InfoRow(
                Icons.Outlined.Devices, if (up != null && up > 0) Tones.teal else Tones.slate, d.name,
                "$state · ${if (up == 2) d.alt else d.host}:${d.port}",
                Modifier.background(cs.surfaceContainer).combinedClickable(onClick = { nav.push(Screen.Remote(d)) }, onLongClick = { edit = d }),
                subLines = 2
            ) {
                OverflowMenu {
                    Item("Modifica", Icons.Outlined.Edit) { edit = d }
                    Item("Dimentica", Icons.Outlined.Delete) { forget = d }
                }
            }
        }
    }
    if (tailscaleCard && tailscale == null && servers.any { it.alt.isNotEmpty() && online[it] == 0 }) {
        TailscaleCard(null, false, Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp))
    }
    edit?.let { EditServerDialog(it) { edit = null } }
    forget?.let { d ->
        ConfirmDialog(d.name, "Dimenticare questo server e la password salvata?", "Dimentica", onDismiss = { forget = null }, danger = true) {
            forget = null
            DeviceStore.forget(ctx, d)
        }
    }
}
