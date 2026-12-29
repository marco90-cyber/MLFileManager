package com.marco90.mlfilemanager.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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

@Composable
fun DevicesSection(nav: Nav) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val settings = AppSettings.get(ctx)
    val net by Net.status.collectAsStateWithLifecycle()
    // La ricerca gira solo se è accesa e se l'Accesso da rete di questo telefono è spento
    val searching = settings.discoverDevices && !net.running
    DisposableEffect(searching) {
        if (searching) Discovery.start(ctx)
        onDispose { if (searching) Discovery.stop() }
    }
    val foundNow by Discovery.devices.collectAsStateWithLifecycle()
    val version = DeviceStore.version
    val saved = remember(version) { DeviceStore.saved(ctx) }
    // I server già salvati stanno nella loro sezione: qui solo quelli nuovi o con l'indirizzo cambiato
    val found = (if (searching) foundNow else emptyList()).filter { f ->
        saved.none { (d, _) -> d.port == f.port && (d.host == f.host || d.alt == f.host) }
    }
    var login by remember { mutableStateOf<RemoteDevice?>(null) }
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
        if (searching && found.isEmpty()) InfoRow(
            Icons.Outlined.WifiFind, Tones.teal, if (foundNow.isEmpty()) "Ricerca in corso…" else "Nessun dispositivo nuovo",
            "Sugli altri dispositivi avvia l'Accesso da rete di MLFileManager (o di File Manager+)",
            Modifier.background(cs.surfaceContainer), subLines = 3
        ) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp) }
        found.forEach { d ->
            val known = saved.firstOrNull { it.device.key == d.key }
            InfoRow(
                Icons.Outlined.PhoneAndroid, Tones.teal, known?.device?.name ?: d.name,
                if (known != null) "Ora è su ${d.host}:${d.port} · tocca per aggiornare il server salvato"
                else "${d.appName} · ${d.host}:${d.port}",
                Modifier.background(cs.surfaceContainer).clickable {
                    if (known == null) login = d
                    else DeviceStore.update(
                        ctx, known.device, known.device.copy(host = d.host, port = d.port),
                        DeviceStore.login(ctx, known.device), persist = known.login != null
                    )
                },
                subLines = 2
            ) { if (known == null) Chevron() }
        }
        InfoRow(
            Icons.Outlined.Add, Tones.teal, "Aggiungi server", "Con indirizzo IP e porta, se la ricerca non lo trova",
            Modifier.background(cs.surfaceContainer).clickable { adding = true }, subLines = 2
        )
    }

    if (adding) AddDeviceDialog(onDismiss = { adding = false }) { d ->
        adding = false
        nav.push(Screen.Remote(d))
    }
    login?.let { d ->
        LoginDialog(d, onDismiss = { login = null }) {
            login = null
            nav.push(Screen.Remote(d))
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
    /** Esito buono di «Prova collegamento». */
    var works by mutableStateOf(false)

    val login get() = RemoteLogin(user.trim(), password)

    /** I dati sono cambiati: l'ultimo esito non vale più. */
    fun edited() { error = null; works = false }

    /** Prova a collegarsi, senza salvare niente. */
    suspend fun test(d: RemoteDevice): Boolean {
        val login = login
        busy = true; edited()
        error = withContext(Dispatchers.IO) {
            try { RemoteFtp.safeClose(RemoteFtp.connect(d, login)); null } catch (e: Exception) { e.message ?: "Collegamento non riuscito" }
        }
        busy = false
        works = error == null
        return works
    }

    /** Prova a collegarsi e, se va, ricorda le credenziali. */
    suspend fun connect(ctx: Context, d: RemoteDevice): Boolean =
        test(d).also { if (it) DeviceStore.remember(ctx, d, login, save) }
}

@Composable
private fun FormField(label: String, value: String, type: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true,
        trailingIcon = if (type != KeyboardType.Password) null else {
            {
                IconButton(onClick = { visible = !visible }) {
                    Icon(
                        if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        if (visible) "Nascondi la password" else "Mostra la password"
                    )
                }
            }
        },
        visualTransformation = if (type == KeyboardType.Password && !visible) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = type), modifier = Modifier.fillMaxWidth()
    )
}

/** Finestra di collegamento: istruzioni, eventuali campi in più, credenziali, attesa ed errore. */
@Composable
private fun ConnectDialog(
    title: String, hint: String, form: ConnectForm, ready: Boolean = true, onDismiss: () -> Unit, onConnect: () -> Unit,
    confirm: String = "Collega", after: @Composable () -> Unit = {}, before: @Composable () -> Unit = {},
) {
    val small = MaterialTheme.typography.bodySmall
    AlertDialog(
        onDismissRequest = { if (!form.busy) onDismiss() },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(hint, style = small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                before()
                FormField("Nome utente", form.user) { form.user = it; form.edited() }
                FormField("Password", form.password, KeyboardType.Password) { form.password = it; form.edited() }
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
        confirmButton = { TextButton(enabled = ready && !form.busy, onClick = onConnect) { Text(confirm) } },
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

private class ServerAddress(val host: String, val port: Int, val alt: String)

/** Legge i campi dell'indirizzo; la porta si può anche scrivere dopo i due punti. Se non vanno bene lancia l'errore da mostrare. */
private fun readAddress(host: String, port: String, alt: String): ServerAddress {
    val address = bareAddress(host)
    val h = address.substringBefore(':').trim()
    require(h.isNotEmpty() && h.none { it.isWhitespace() || it == '/' }) { "Indirizzo non valido" }
    val p = (if (':' in address) address.substringAfter(':') else port).trim().toIntOrNull()?.takeIf { it in 1..65535 }
    // Il secondo indirizzo usa la stessa porta
    return ServerAddress(h, requireNotNull(p) { "Porta non valida" }, bareAddress(alt).substringBefore(':').trim())
}

/** Modifica un server salvato: nome, indirizzi, porta e credenziali. Si può salvare anche se ora è spento. */
@Composable
fun EditServerDialog(d: RemoteDevice, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val known = remember { DeviceStore.login(ctx, d) }
    val form = remember {
        ConnectForm(known?.user ?: if (d.fmPlus) "" else "mlapps", known?.password ?: "").apply {
            // Password usata solo per questa sessione: non si salva senza chiederlo
            save = known == null || DeviceStore.saved(ctx).any { it.device.key == d.key && it.login != null }
        }
    }
    var name by remember { mutableStateOf(d.name) }
    var host by remember { mutableStateOf(d.host) }
    var port by remember { mutableStateOf(d.port.toString()) }
    var alt by remember { mutableStateOf(DeviceStore.alt(d)) }

    fun edited(): RemoteDevice? = try {
        val a = readAddress(host, port, alt)
        // Un nome vuoto, o che era solo il vecchio indirizzo, segue quello nuovo
        val n = name.trim().takeIf { it.isNotEmpty() && !(it == d.name && it == d.host) } ?: a.host
        val taken = (a.host != d.host || a.port != d.port) &&
            DeviceStore.saved(ctx).any { it.device.key != d.key && it.device.host == a.host && it.device.port == a.port }
        require(!taken) { "C'è già un altro server salvato con questo indirizzo" }
        d.copy(name = n, host = a.host, port = a.port, alt = a.alt)
    } catch (e: IllegalArgumentException) {
        form.edited(); form.error = e.message; null
    }

    ConnectDialog(
        "Modifica server", "Puoi salvare anche se il server ora è spento.", form, ready = host.isNotBlank(), onDismiss = onDismiss,
        confirm = "Salva",
        onConnect = {
            edited()?.let { new ->
                // Senza password (e senza una già nota) si chiederà al prossimo collegamento
                val login = form.login.takeIf { known != null || it.password.isNotEmpty() }
                DeviceStore.update(ctx, d, new, login, form.save)
                onDismiss()
            }
        },
        after = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    enabled = !form.busy && host.isNotBlank(),
                    // Chiave a parte: la prova non deve usare né cambiare i dati già salvati
                    onClick = { edited()?.let { new -> scope.launch { form.test(new.copy(id = "prova:${System.nanoTime()}")) } } }
                ) { Text("Prova collegamento") }
                if (form.works) Text("Funziona", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
            }
        }
    ) {
        FormField("Nome", name) { name = it }
        FormField("Indirizzo IP", host, KeyboardType.Uri) { host = it; form.edited() }
        FormField("Porta", port, KeyboardType.Number) { port = it; form.edited() }
        FormField("IP Tailscale (facoltativo)", alt, KeyboardType.Uri) { alt = it; form.edited() }
    }
}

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
        val a = try { readAddress(host, port, alt) } catch (e: IllegalArgumentException) { form.error = e.message; return }
        var d = RemoteDevice(name.trim().ifEmpty { a.host }, a.host, a.port, manual = true, alt = a.alt)
        val saved = DeviceStore.saved(ctx).map { it.device }
        val same = saved.firstOrNull { it.manual && it.host == a.host && it.port == a.port }
        // Stesso indirizzo = stesso server; se invece la chiave è di un server poi spostato altrove, ne serve una nuova
        if (same != null) d = d.copy(id = same.key)
        else if (saved.any { it.key == d.key }) d = d.copy(id = "${d.key}#${System.currentTimeMillis()}")
        if (a.alt.isNotEmpty()) DeviceStore.setAlt(ctx, d.key, a.alt)
        scope.launch { if (form.connect(ctx, d)) onOk(d) }
    }

    ConnectDialog(
        "Aggiungi server", "Sull'altro dispositivo avvia l'Accesso da rete con il Server FTP e copia qui i dati che mostra.",
        form, ready = host.isNotBlank(), onDismiss = onDismiss, onConnect = { connect() },
        after = { FormField("Nome (facoltativo)", name) { name = it } }
    ) {
        FormField("Indirizzo IP", host, KeyboardType.Uri) { host = it; form.edited() }
        FormField("IP Tailscale (facoltativo)", alt, KeyboardType.Uri) { alt = it; form.edited() }
        FormField("Porta", port, KeyboardType.Number) { port = it; form.edited() }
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
