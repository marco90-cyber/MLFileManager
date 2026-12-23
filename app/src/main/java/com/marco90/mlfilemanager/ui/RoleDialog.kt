package com.marco90.mlfilemanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.net.Net
import com.marco90.mlfilemanager.net.Tailscale

/** Per riaprire la domanda dalla scheda Tailscale. */
val askRole = mutableStateOf(false)

/** Con Tailscale installato chiede una volta se questo dispositivo è il server o il client. */
@Composable
fun RoleDialog(nav: Nav, resumed: Int) {
    val ctx = LocalContext.current
    val s = remember { AppSettings.get(ctx) }
    var reopened by askRole
    var asked by remember { mutableStateOf(s.tailscaleRoleAsked) }
    val installed = remember(resumed) { Tailscale.installed(ctx) }
    if (!reopened && (asked || !installed)) return

    fun close() { s.tailscaleRoleAsked = true; asked = true; reopened = false }

    AlertDialog(
        onDismissRequest = { close() },
        title = { Text("Server o client?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Ho trovato Tailscale. Come vuoi usare questo dispositivo?")
                Button(onClick = {
                    close()
                    s.tailscaleAuto = true
                    s.netFtp = true
                    s.netAutoStart = true
                    Net.start(ctx) // accende anche Tailscale
                    nav.home()
                    nav.push(Screen.Network)
                }, modifier = Modifier.fillMaxWidth()) { Text("Server") }
                Text(
                    "Conserva i file: il server parte subito e anche all'accensione.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(onClick = {
                    close()
                    s.tailscaleAuto = true
                    s.netAutoStart = false
                    Net.stop(ctx)
                    Tailscale.requestConnect(ctx)
                    nav.home()
                    nav.push(Screen.Tools)
                }, modifier = Modifier.fillMaxWidth()) { Text("Client") }
                Text(
                    "Si collega al server: cercalo da casa una volta, oppure aggiungi il suo indirizzo Tailscale (100.…).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = { TextButton(onClick = { close() }) { Text("Non ora") } }
    )
}
