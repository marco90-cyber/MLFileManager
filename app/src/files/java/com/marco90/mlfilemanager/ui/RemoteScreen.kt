package com.marco90.mlfilemanager.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.net.DeviceStore
import com.marco90.mlfilemanager.net.Discovery
import com.marco90.mlfilemanager.net.RemoteClip
import com.marco90.mlfilemanager.net.RemoteClipData
import com.marco90.mlfilemanager.net.RemoteDevice
import com.marco90.mlfilemanager.net.RemoteFtp
import com.marco90.mlfilemanager.net.RemoteLogin
import com.marco90.mlfilemanager.net.RemoteOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// =====================================================================
//  Home: sezione "Dispositivi in rete"
// =====================================================================

@Composable
fun DevicesSection(nav: Nav) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val settings = AppSettings.get(ctx)
    val net by com.marco90.mlfilemanager.net.Net.status.collectAsStateWithLifecycle()
    // La ricerca gira solo se è accesa e se l'Accesso da rete di questo telefono è spento
    val searching = settings.discoverDevices && !net.running
    DisposableEffect(searching) {
        if (searching) Discovery.start(ctx) { DeviceStore.saved(ctx).map { it.device } }
        onDispose { if (searching) Discovery.stop() }
    }
    val foundNow by Discovery.devices.collectAsStateWithLifecycle()
    val found = if (searching) foundNow else emptyList()
    var savedTick by remember { mutableStateOf(0) }
    val saved = remember(savedTick, found) { DeviceStore.saved(ctx).map { it.device } }
    // Trovati ora + salvati non trovati (in grigio)
    val all = found + saved.filter { s -> found.none { it.key == s.key } }
    var login by remember { mutableStateOf<RemoteDevice?>(null) }
    var forget by remember { mutableStateOf<RemoteDevice?>(null) }
    var adding by remember { mutableStateOf(false) }

    SectionTitle("Dispositivi in rete")
    Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(24.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        // Interruttore della ricerca dentro la scheda, come "Accesso da rete"
        Row(
            Modifier.fillMaxWidth().background(cs.surfaceContainer).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ToneIcon(Icons.Outlined.WifiFind, if (searching) Tones.teal else Tones.slate, 44.dp, 16.dp, 24.dp)
            Column(Modifier.weight(1f)) {
                Text("Cerca dispositivi", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text(
                    when {
                        searching -> "Ricerca attiva sulla stessa Wi-Fi"
                        settings.discoverDevices && net.running -> "In pausa: l'Accesso da rete di questo telefono è attivo"
                        else -> "Trova gli altri dispositivi sulla stessa Wi-Fi"
                    },
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                )
            }
            Box(Modifier.width(1.dp).height(32.dp).background(cs.outlineVariant))
            com.marco.mltheme.MLSwitch(checked = settings.discoverDevices, onCheckedChange = { settings.discoverDevices = it })
        }
        if (searching && all.isEmpty()) {
            Row(
                Modifier.fillMaxWidth().background(cs.surfaceContainer).padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                ToneIcon(Icons.Outlined.WifiFind, Tones.teal, 44.dp, 16.dp, 24.dp)
                Column(Modifier.weight(1f)) {
                    Text("Ricerca in corso…", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    Text(
                        "Sugli altri dispositivi avvia l'Accesso da rete di MLFileManager (o di File Manager+)",
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                    )
                }
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
            }
        }
        all.forEach { d ->
            @OptIn(ExperimentalFoundationApi::class)
            Row(
                Modifier.fillMaxWidth().background(cs.surfaceContainer)
                    .combinedClickable(
                        onClick = {
                            val l = DeviceStore.login(ctx, d)
                            if (l != null) nav.push(Screen.Remote(d)) else login = d
                        },
                        onLongClick = { if (saved.any { it.key == d.key }) forget = d }
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                ToneIcon(Icons.Outlined.PhoneAndroid, if (d.online) Tones.teal else Tones.slate, 44.dp, 16.dp, 24.dp)
                Column(Modifier.weight(1f)) {
                    Text(d.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (d.online || d.manual) cs.onSurface else cs.onSurfaceVariant)
                    Text(
                        if (d.manual) "Aggiunto a mano · ${d.host}:${d.port}" else (if (d.fmPlus) "File Manager+" else "MLFileManager") + " · " +
                            (if (d.online) "${d.host}:${d.port}" else "Non trovato ora · ultimo ${d.host}:${d.port}"),
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
            }
        }
        Row(
            Modifier.fillMaxWidth().background(cs.surfaceContainer).clickable { adding = true }.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ToneIcon(Icons.Outlined.Add, Tones.teal, 44.dp, 16.dp, 24.dp)
            Column(Modifier.weight(1f)) {
                Text("Aggiungi dispositivo", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                Text("Con indirizzo IP e porta, se la ricerca non lo trova", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
    }

    if (adding) AddDeviceDialog(onDismiss = { adding = false }) { d ->
        adding = false
        savedTick++
        nav.push(Screen.Remote(d))
    }

    login?.let { d ->
        LoginDialog(d, onDismiss = { login = null }) {
            login = null
            savedTick++
            nav.push(Screen.Remote(d))
        }
    }
    forget?.let { d ->
        AlertDialog(
            onDismissRequest = { forget = null },
            title = { Text(d.name) },
            text = { Text("Dimenticare questo dispositivo e la password salvata?") },
            confirmButton = { TextButton(onClick = { DeviceStore.forget(ctx, d); forget = null; savedTick++ }) { Text("Dimentica") } },
            dismissButton = { TextButton(onClick = { forget = null }) { Text("Annulla") } }
        )
    }
}

/** Chiede nome utente e password, prova a collegarsi e, se va, li ricorda. */
@Composable
fun LoginDialog(d: RemoteDevice, onDismiss: () -> Unit, onOk: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prev = remember { DeviceStore.login(ctx, d) }
    var user by remember { mutableStateOf(prev?.user ?: if (d.fmPlus) "" else "mlapps") }
    var pass by remember { mutableStateOf(prev?.password ?: "") }
    var save by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(d.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (d.fmPlus) "File Manager+ · inserisci la password mostrata nel suo Accesso da rete (nome utente: lascia vuoto se non lo chiede)"
                    else "Inserisci il nome utente e la password mostrati nell'Accesso da rete dell'altro dispositivo",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(user, { user = it; error = null }, label = { Text("Nome utente") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    pass, { pass = it; error = null }, label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { save = !save }) {
                    Checkbox(save, { save = it })
                    Text("Ricorda la password")
                }
                if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text("Collegamento…")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true; error = null
                val l = RemoteLogin(user.trim(), pass)
                scope.launch {
                    val err = withContext(Dispatchers.IO) {
                        try { RemoteFtp.safeClose(RemoteFtp.connect(d, l)); null } catch (e: Exception) { e.message ?: "Collegamento non riuscito" }
                    }
                    busy = false
                    if (err == null) { DeviceStore.remember(ctx, d, l, save); onOk() } else error = err
                }
            }) { Text("Collega") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Annulla") } }
    )
}

/** Aggiunge un dispositivo scrivendo IP e porta (es. attraverso un modem, dove la ricerca non arriva). */
@Composable
private fun AddDeviceDialog(onDismiss: () -> Unit, onOk: (RemoteDevice) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var alt by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(AppSettings.get(ctx).netPort.toString()) }
    var user by remember { mutableStateOf("mlapps") }
    var pass by remember { mutableStateOf("") }
    var save by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Aggiungi dispositivo") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Sull'altro dispositivo avvia l'Accesso da rete con il Server FTP e copia qui i dati che mostra.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    host, { host = it; error = null }, label = { Text("Indirizzo IP") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    alt, { alt = it; error = null }, label = { Text("IP Tailscale (facoltativo)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    port, { port = it; error = null }, label = { Text("Porta") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(user, { user = it; error = null }, label = { Text("Nome utente") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    pass, { pass = it; error = null }, label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(name, { name = it }, label = { Text("Nome (facoltativo)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { save = !save }) {
                    Checkbox(save, { save = it })
                    Text("Ricorda la password")
                }
                if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text("Collegamento…")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && host.isNotBlank(), onClick = {
                // Accetta anche l'indirizzo incollato per intero: ftp://192.168.1.2:2121
                val raw = host.trim().removePrefix("ftp://").trimEnd('/')
                val h = raw.substringBefore(':')
                val p = (if (':' in raw) raw.substringAfter(':') else port.trim()).toIntOrNull()?.takeIf { it in 1..65535 }
                if (p == null) { error = "Porta non valida"; return@TextButton }
                // Il secondo indirizzo usa la stessa porta
                val a = alt.trim().removePrefix("ftp://").trimEnd('/').substringBefore(':')
                val d = RemoteDevice(name.trim().ifEmpty { h }, h, p, manual = true, alt = a)
                if (a.isNotEmpty()) DeviceStore.setAlt(ctx, d.key, a)
                val l = RemoteLogin(user.trim(), pass)
                busy = true; error = null
                scope.launch {
                    val err = withContext(Dispatchers.IO) {
                        try { RemoteFtp.safeClose(RemoteFtp.connect(d, l)); null } catch (e: Exception) { e.message ?: "Collegamento non riuscito" }
                    }
                    busy = false
                    if (err == null) { DeviceStore.remember(ctx, d, l, save); onOk(d) } else error = err
                }
            }) { Text("Collega") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Annulla") } }
    )
}

/** Barra "Incolla qui" nelle cartelle del telefono per i file copiati da un altro dispositivo. */
@Composable
fun RemotePasteBar(data: RemoteClipData, dest: File) {
    PasteBar(
        "${countLabel(data.items.size)} da ${if (data.cut) "spostare" else "copiare"}", "da ${data.device.name}: scegli la cartella e incolla",
        onCancel = { RemoteClip.value = null },
        onPaste = {
            RemoteOps.download(data.device, data.login, data.items, dest, move = data.cut)
            RemoteClip.value = null
        })
}
