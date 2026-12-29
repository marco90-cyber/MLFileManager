package com.marco90.mlfilemanager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.net.Tailscale

/** Stato di Tailscale (uso fuori casa) con il tasto per aprirlo. */
@Composable
fun TailscaleCard(address: String?, server: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val installed = remember(address) { Tailscale.installed(ctx) }
    Column(
        modifier.fillMaxWidth().background(cs.surfaceContainer, RoundedCornerShape(24.dp)).padding(16.dp)
    ) {
        Text(if (address != null) "Tailscale attivo" else "Tailscale non attivo", style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
        Text(
            when {
                address != null -> if (server) "Fuori casa sei raggiungibile come $address" else "Il tuo indirizzo fuori casa è $address"
                installed -> if (server) "Attivalo per usare il server anche fuori casa" else "Attivalo per raggiungere il server anche fuori casa"
                else -> if (server) "Installalo per usare il server anche fuori casa" else "Installalo per raggiungere il server anche fuori casa"
            },
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
        )
        TextButton(onClick = { Tailscale.open(ctx) }) {
            Text(if (installed) "Apri Tailscale" else "Installa Tailscale")
        }
        if (installed) {
            val s = AppSettings.get(ctx)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Attivazione automatica", style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
                    Text(if (server) "Si accende avviando il server" else "Si accende collegandoti da fuori", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                Switch(checked = s.tailscaleAuto, onCheckedChange = { s.tailscaleAuto = it })
            }
        }
    }
}
