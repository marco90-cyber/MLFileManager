package com.marco90.mlfilemanager.ui

import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateListOf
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
import com.marco90.mlfilemanager.data.FileItem
import com.marco90.mlfilemanager.data.FileOps
import com.marco90.mlfilemanager.data.Kind
import com.marco90.mlfilemanager.data.ROOT
import com.marco90.mlfilemanager.data.formatDate
import com.marco90.mlfilemanager.data.formatSize
import com.marco90.mlfilemanager.data.invalidName
import com.marco90.mlfilemanager.data.kindOf
import com.marco90.mlfilemanager.data.extOf
import com.marco90.mlfilemanager.net.DeviceStore
import com.marco90.mlfilemanager.net.Discovery
import com.marco90.mlfilemanager.net.RemoteClip
import com.marco90.mlfilemanager.net.RemoteClipData
import com.marco90.mlfilemanager.net.RemoteDevice
import com.marco90.mlfilemanager.net.RemoteFtp
import com.marco90.mlfilemanager.net.RemoteItem
import com.marco90.mlfilemanager.net.RemoteLogin
import com.marco90.mlfilemanager.net.RemoteOps
import com.marco90.mlfilemanager.net.RemoteSession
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

// =====================================================================
//  Navigazione nei file dell'altro dispositivo
// =====================================================================

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RemoteScreen(nav: Nav, device: RemoteDevice) {
    val ctx = LocalContext.current
    val s = AppSettings.get(ctx)
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val login = remember { DeviceStore.login(ctx, device) }
    if (login == null) {
        LoginDialog(device, onDismiss = { nav.pop() }) { nav.replace(Screen.Remote(device)) }
        return
    }
    val session = remember { RemoteSession(device, login) }
    DisposableEffect(Unit) { onDispose { session.close() } }

    var path by remember { mutableStateOf("/") }
    var items by remember { mutableStateOf<List<RemoteItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    val selected = remember { mutableStateListOf<String>() }
    val selectedSet by remember { derivedStateOf { selected.toHashSet() } }
    var menu by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<RemoteItem?>(null) }
    var confirmDelete by remember { mutableStateOf<List<RemoteItem>?>(null) }
    var sorting by remember { mutableStateOf(false) }
    val changed by RemoteOps.changed.collectAsStateWithLifecycle()
    val clip = FileOps.clipboard
    val selecting = selected.isNotEmpty()

    LaunchedEffect(path, reload, changed) {
        loading = true; error = null
        try { items = session.list(path) } catch (e: Exception) { error = e.message ?: "Errore di collegamento" }
        loading = false
        selected.retainAll(items.map { it.path }.toSet())
    }
    BackHandler(enabled = selecting || path != "/") {
        if (selecting) selected.clear() else path = RemoteFtp.parent(path)
    }
    val selItems = items.filter { it.path in selectedSet }
    val sorted = remember(items, s.sortBy, s.sortDesc, s.foldersFirst) {
        var cmp: Comparator<RemoteItem> = when (s.sortBy) {
            "date" -> compareBy { it.modified }
            "size" -> compareBy { it.size }
            "type" -> compareBy<RemoteItem> { extOf(it.name) }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            else -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        }
        if (s.sortDesc) cmp = cmp.reversed()
        if (s.foldersFirst) cmp = compareBy<RemoteItem> { !it.isDir }.then(cmp)
        items.sortedWith(cmp)
    }

    fun act(block: suspend () -> Unit) {
        scope.launch {
            try { block() } catch (e: Exception) { FileOps.post("Errore: ${e.message}") }
            reload++
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // ---------- Barra in alto ----------
            Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selecting) {
                    IconButton(onClick = { selected.clear() }) { Icon(Icons.Outlined.Close, "Annulla selezione") }
                    Text("${selected.size} selezionati", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = {
                        if (selected.size == items.size) selected.clear() else { selected.clear(); selected.addAll(items.map { it.path }) }
                    }) { Icon(Icons.Outlined.SelectAll, "Seleziona tutto") }
                } else {
                    IconButton(onClick = { nav.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro") }
                    Column(Modifier.weight(1f)) {
                        Text(device.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (device.fmPlus) "File Manager+ · ${device.host}" else "MLFileManager · ${device.host}",
                            style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    }
                    IconButton(onClick = { reload++ }) { Icon(Icons.Outlined.Refresh, "Ricarica") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "Altre opzioni") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Nuova cartella") }, leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, null) },
                                onClick = { menu = false; newFolder = true })
                            DropdownMenuItem(text = { Text("Dimentica la password") }, leadingIcon = { Icon(Icons.Outlined.Close, null) },
                                onClick = { menu = false; DeviceStore.forget(ctx, device); nav.pop() })
                        }
                    }
                }
            }
            // ---------- Percorso ----------
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(cs.surfaceContainer).clickable { path = "/" }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Home, "Radice", tint = cs.primary, modifier = Modifier.size(18.dp))
                }
                var acc = ""
                val segs = path.split('/').filter { it.isNotEmpty() }
                segs.forEachIndexed { i, seg ->
                    acc += "/$seg"
                    val target = acc
                    val last = i == segs.lastIndex
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    Text(
                        seg,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (last) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        modifier = Modifier.clip(RoundedCornerShape(16.dp))
                            .background(if (last) cs.primaryContainer else cs.surfaceContainer)
                            .clickable { path = target }.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { sorting = true }) {
                    val label = when (s.sortBy) { "date" -> "Data"; "size" -> "Dimensione"; "type" -> "Tipo"; else -> "Nome" }
                    Text("Ordina: $label ${if (s.sortDesc) "↓" else "↑"}")
                }
            }
            if (sorting) SortDialog(s) { sorting = false }

            // ---------- Elenco ----------
            when {
                loading && items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                error != null -> Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(error ?: "", color = cs.error, style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { reload++ }) { Text("Riprova") }
                }
                items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Cartella vuota", color = cs.onSurfaceVariant)
                }
                else -> LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 200.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(sorted, key = { _, it -> it.path }) { i, it ->
                        val sel = it.path in selectedSet
                        Row(
                            Modifier.fillMaxWidth().clip(groupShape(i, sorted.size))
                                .background(if (sel) cs.primaryContainer else cs.surfaceContainer)
                                .combinedClickable(
                                    onClick = {
                                        when {
                                            selecting -> if (sel) selected.remove(it.path) else selected.add(it.path)
                                            it.isDir -> path = it.path
                                            else -> RemoteOps.open(ctx, device, login, it) { f ->
                                                val fi = FileItem(f)
                                                openItem(ctx, nav, fi, listOf(fi))
                                            }
                                        }
                                    },
                                    onLongClick = { if (sel) selected.remove(it.path) else selected.add(it.path) }
                                )
                                .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            val kind = if (it.isDir) Kind.FOLDER else kindOf(it.name)
                            if (sel) SelectedMark() else ToneIcon(kind.icon(), kind.tone())
                            Column(Modifier.weight(1f)) {
                                Text(it.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (it.isDir) "Cartella" else formatSize(it.size, s.binaryUnits),
                                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                            if (it.modified > 0) Text(formatDate(it.modified, s.dateFormat), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // ---------- In basso: trasferimenti e barre ----------
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TransfersCard(s.binaryUnits, onlyActive = true)
            Box(Modifier.padding(horizontal = 12.dp)) {
                when {
                    selecting -> SelectionActionBar(
                        listOf(
                            BarItem("Copia", Icons.Outlined.ContentCopy) {
                                RemoteClip.value = RemoteClipData(device, login, selItems)
                                FileOps.post("Apri una cartella del telefono e tocca «Incolla qui»")
                                selected.clear()
                            },
                            BarItem("Scarica", Icons.Outlined.Download) {
                                val dest = File(ROOT, Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
                                RemoteOps.download(device, login, selItems, dest)
                                selected.clear()
                            },
                            BarItem("Rinomina", Icons.Outlined.DriveFileRenameOutline, enabled = selItems.size == 1) { rename = selItems.firstOrNull() },
                            BarItem("Elimina", Icons.Outlined.Delete) { confirmDelete = selItems },
                        )
                    )
                    clip != null -> PasteBar(
                        "${countLabel(clip.files.size)} da inviare", "su ${device.name}",
                        onCancel = { FileOps.clipboard = null },
                        onPaste = {
                            RemoteOps.upload(device, login, clip.files, path, deleteAfter = clip.cut)
                            FileOps.clipboard = null
                        })
                }
            }
        }
    }

    if (newFolder) NameDialog("Nuova cartella", "", "Crea", onDismiss = { newFolder = false }) { n ->
        invalidName(n) ?: run { newFolder = false; act { session.mkdir(RemoteFtp.join(path, n)) }; null }
    }
    rename?.let { r ->
        NameDialog("Rinomina", r.name, "Rinomina", onDismiss = { rename = null }) { n ->
            invalidName(n) ?: run {
                rename = null; selected.clear()
                act { session.rename(r.path, RemoteFtp.join(RemoteFtp.parent(r.path), n)) }; null
            }
        }
    }
    confirmDelete?.let { list ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Elimina") },
            text = {
                Text("Eliminare ${if (list.size == 1) "«${list[0].name}»" else "${list.size} elementi"} da ${device.name}? Non si potrà recuperare.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null; selected.clear()
                    act { session.delete(list); FileOps.post(if (list.size == 1) "Eliminato «${list[0].name}»" else "Eliminati ${list.size} elementi") }
                }) { Text("Elimina", color = cs.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Annulla") } }
        )
    }
}

/** Barra "Incolla qui" nelle cartelle del telefono per i file copiati da un altro dispositivo. */
@Composable
fun RemotePasteBar(data: RemoteClipData, dest: File) {
    PasteBar(
        "${countLabel(data.items.size)} da ${data.device.name}", "Scegli la cartella e incolla",
        onCancel = { RemoteClip.value = null },
        onPaste = {
            RemoteOps.download(data.device, data.login, data.items, dest)
            RemoteClip.value = null
        })
}
