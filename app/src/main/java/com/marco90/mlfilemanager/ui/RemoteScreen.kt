package com.marco90.mlfilemanager.ui

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.data.itemsLabel
import com.marco90.mlfilemanager.net.DeviceStore
import com.marco90.mlfilemanager.net.Discovery
import com.marco90.mlfilemanager.net.Net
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DevicesSection(nav: Nav) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val settings = AppSettings.get(ctx)
    val net by Net.status.collectAsStateWithLifecycle()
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
        InfoRow(
            Icons.Outlined.WifiFind, if (searching) Tones.teal else Tones.slate, "Cerca dispositivi",
            when {
                searching -> "Ricerca attiva sulla stessa Wi-Fi"
                settings.discoverDevices && net.running -> "In pausa: l'Accesso da rete di questo telefono è attivo"
                else -> "Trova gli altri dispositivi sulla stessa Wi-Fi"
            },
            Modifier.background(cs.surfaceContainer), subLines = 3
        ) { SeparatedSwitch(settings.discoverDevices) { settings.discoverDevices = it } }
        if (searching && all.isEmpty()) InfoRow(
            Icons.Outlined.WifiFind, Tones.teal, "Ricerca in corso…",
            "Sugli altri dispositivi avvia l'Accesso da rete di MLFileManager (o di File Manager+)",
            Modifier.background(cs.surfaceContainer), subLines = 3
        ) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp) }
        all.forEach { d ->
            InfoRow(
                Icons.Outlined.PhoneAndroid, if (d.online) Tones.teal else Tones.slate, d.name,
                when {
                    d.manual -> "Aggiunto a mano · ${d.host}:${d.port}"
                    d.online -> "${d.appName} · ${d.host}:${d.port}"
                    else -> "${d.appName} · Non trovato ora · ultimo ${d.host}:${d.port}"
                },
                Modifier.background(cs.surfaceContainer).combinedClickable(
                    onClick = { if (DeviceStore.login(ctx, d) != null) nav.push(Screen.Remote(d)) else login = d },
                    onLongClick = { if (saved.any { it.key == d.key }) forget = d }
                ),
                titleColor = if (d.online || d.manual) cs.onSurface else cs.onSurfaceVariant
            ) { Chevron() }
        }
        InfoRow(
            Icons.Outlined.Add, Tones.teal, "Aggiungi dispositivo", "Con indirizzo IP e porta, se la ricerca non lo trova",
            Modifier.background(cs.surfaceContainer).clickable { adding = true }, subLines = 2
        )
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
        ConfirmDialog(d.name, "Dimenticare questo dispositivo e la password salvata?", "Dimentica", onDismiss = { forget = null }) {
            DeviceStore.forget(ctx, d); forget = null; savedTick++
        }
    }
}

/** Stato delle finestre che si collegano a un dispositivo: credenziali scritte, attesa ed errore. */
private class ConnectForm(user: String, password: String) {
    var user by mutableStateOf(user)
    var password by mutableStateOf(password)
    var save by mutableStateOf(true)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    /** Prova a collegarsi e, se va, ricorda le credenziali. */
    suspend fun connect(ctx: Context, d: RemoteDevice): Boolean {
        val login = RemoteLogin(user.trim(), password)
        busy = true; error = null
        error = withContext(Dispatchers.IO) {
            try { RemoteFtp.safeClose(RemoteFtp.connect(d, login)); null } catch (e: Exception) { e.message ?: "Collegamento non riuscito" }
        }
        busy = false
        if (error == null) DeviceStore.remember(ctx, d, login, save)
        return error == null
    }
}

@Composable
private fun FormField(label: String, value: String, type: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = if (type == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = type), modifier = Modifier.fillMaxWidth()
    )
}

/** Finestra di collegamento: istruzioni, eventuali campi in più, credenziali, attesa ed errore. */
@Composable
private fun ConnectDialog(
    title: String, hint: String, form: ConnectForm, ready: Boolean = true, onDismiss: () -> Unit, onConnect: () -> Unit,
    after: @Composable () -> Unit = {}, before: @Composable () -> Unit = {},
) {
    val small = MaterialTheme.typography.bodySmall
    AlertDialog(
        onDismissRequest = { if (!form.busy) onDismiss() },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(hint, style = small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                before()
                FormField("Nome utente", form.user) { form.user = it; form.error = null }
                FormField("Password", form.password, KeyboardType.Password) { form.password = it; form.error = null }
                after()
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { form.save = !form.save }) {
                    Checkbox(form.save, { form.save = it })
                    Text("Ricorda la password")
                }
                if (form.busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text("Collegamento…")
                }
                form.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = small) }
            }
        },
        confirmButton = { TextButton(enabled = ready && !form.busy, onClick = onConnect) { Text("Collega") } },
        dismissButton = { TextButton(enabled = !form.busy, onClick = onDismiss) { Text("Annulla") } }
    )
}

/** Chiede nome utente e password, prova a collegarsi e, se va, li ricorda. */
@Composable
fun LoginDialog(d: RemoteDevice, onDismiss: () -> Unit, onOk: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val form = remember {
        val known = DeviceStore.login(ctx, d)
        ConnectForm(known?.user ?: if (d.fmPlus) "" else "mlapps", known?.password ?: "")
    }
    ConnectDialog(
        d.name,
        if (d.fmPlus) "File Manager+ · inserisci la password mostrata nel suo Accesso da rete (nome utente: lascia vuoto se non lo chiede)"
        else "Inserisci il nome utente e la password mostrati nell'Accesso da rete dell'altro dispositivo",
        form, onDismiss = onDismiss, onConnect = { scope.launch { if (form.connect(ctx, d)) onOk() } }
    )
}

/** L'indirizzo anche se incollato per intero: "ftp://192.168.1.2:2121/" -> "192.168.1.2:2121". */
private fun bareAddress(text: String) = text.trim().removePrefix("ftp://").trimEnd('/')

/** Aggiunge un dispositivo scrivendo IP e porta (es. attraverso un modem, dove la ricerca non arriva). */
@Composable
private fun AddDeviceDialog(onDismiss: () -> Unit, onOk: (RemoteDevice) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val form = remember { ConnectForm("mlapps", "") }
    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var alt by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(AppSettings.get(ctx).netPort.toString()) }

    fun connect() {
        val address = bareAddress(host)
        val h = address.substringBefore(':')
        val p = (if (':' in address) address.substringAfter(':') else port.trim()).toIntOrNull()?.takeIf { it in 1..65535 }
        if (p == null) { form.error = "Porta non valida"; return }
        // Il secondo indirizzo usa la stessa porta
        val second = bareAddress(alt).substringBefore(':')
        val d = RemoteDevice(name.trim().ifEmpty { h }, h, p, manual = true, alt = second)
        if (second.isNotEmpty()) DeviceStore.setAlt(ctx, d.key, second)
        scope.launch { if (form.connect(ctx, d)) onOk(d) }
    }

    ConnectDialog(
        "Aggiungi dispositivo", "Sull'altro dispositivo avvia l'Accesso da rete con il Server FTP e copia qui i dati che mostra.",
        form, ready = host.isNotBlank(), onDismiss = onDismiss, onConnect = { connect() },
        after = { FormField("Nome (facoltativo)", name) { name = it } }
    ) {
        FormField("Indirizzo IP", host, KeyboardType.Uri) { host = it; form.error = null }
        FormField("IP Tailscale (facoltativo)", alt, KeyboardType.Uri) { alt = it; form.error = null }
        FormField("Porta", port, KeyboardType.Number) { port = it; form.error = null }
    }
}

/** Barra "Incolla qui" nelle cartelle del telefono per i file copiati da un altro dispositivo. */
@Composable
fun RemotePasteBar(data: RemoteClipData, dest: File) {
    PasteBar(
        "${itemsLabel(data.items.size)} da ${if (data.cut) "spostare" else "copiare"}", "da ${data.device.name}: scegli la cartella e incolla",
        onCancel = { RemoteClip.value = null },
        onPaste = {
            RemoteOps.download(data.device, data.login, data.items, dest, move = data.cut)
            RemoteClip.value = null
        })
}
