package com.marco90.mlfilemanager.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.marco.mltheme.MLChoiceRow
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLNavRow
import com.marco.mltheme.MLSettingsScaffold
import com.marco.mltheme.MLSwitchRow
import com.marco90.mlfilemanager.backup.BackupAlerts
import com.marco90.mlfilemanager.backup.BackupJob
import com.marco90.mlfilemanager.backup.BackupRunner
import com.marco90.mlfilemanager.backup.BackupStore
import com.marco90.mlfilemanager.backup.BackupTarget
import com.marco90.mlfilemanager.backup.Mobile
import com.marco90.mlfilemanager.data.FileOps
import com.marco90.mlfilemanager.data.ROOT
import com.marco90.mlfilemanager.data.Volumes
import com.marco90.mlfilemanager.data.displayName
import com.marco90.mlfilemanager.data.formatDate
import com.marco90.mlfilemanager.net.DeviceStore
import com.marco90.mlfilemanager.net.Discovery
import com.marco90.mlfilemanager.net.RemoteDevice
import com.marco90.mlfilemanager.net.RemoteFtp
import com.marco90.mlfilemanager.net.RemoteLogin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Backup automatico di foto, video e cartelle scelte. */
@SuppressLint("BatteryLife")
@Composable
fun BackupScreen(nav: Nav) {
    val ctx = LocalContext.current
    remember { BackupStore.init(ctx) }
    val c by BackupStore.config.collectAsStateWithLifecycle()
    val running by BackupRunner.running.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    var addingFolder by remember { mutableStateOf(false) }
    var editingFolder by remember { mutableStateOf(false) }
    // Si rilegge tornando nell'app (dopo la richiesta di sistema)
    var tick by remember { mutableStateOf(0) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val free = remember(tick) { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }

    MLSettingsScaffold(title = "Backup foto", onBack = { nav.pop() }) {
        MLGroup("Backup") {
            MLSwitchRow(
                "Backup automatico",
                if (c.target == null) "Scegli prima la destinazione" else "Parte da solo quando ci sono foto nuove",
                c.auto, icon = Icons.Outlined.Sync
            ) { on ->
                if (on && c.target == null) choosing = true
                else {
                    BackupStore.update { it.copy(auto = on) }
                    BackupJob.apply(ctx)
                    if (on) BackupRunner.start(ctx, manual = false)
                }
            }
            MLNavRow(
                if (running) "Backup in corso…" else "Esegui ora",
                when {
                    c.lastRun == 0L -> "Mai eseguito"
                    else -> formatDate(c.lastRun, "d MMM, HH:mm") + " · " + c.lastResult
                },
                icon = Icons.Outlined.PlayArrow
            ) {
                when {
                    c.target == null -> choosing = true
                    running -> com.marco90.mlfilemanager.data.Jobs.showDialog.value = true
                    else -> BackupRunner.start(ctx, manual = true)
                }
            }
        }

        MLGroup("Destinazione") {
            MLNavRow(
                c.target?.label ?: "Scegli destinazione",
                when (val t = c.target) {
                    is BackupTarget.Ftp -> "${t.device.host}:${t.device.port}"
                    is BackupTarget.Drive -> "Memoria collegata a questo telefono"
                    null -> "Altro dispositivo, server FTP, micro SD o USB"
                },
                icon = Icons.Outlined.Devices
            ) { choosing = true }
            MLNavRow("Cartella sulla destinazione", c.folder.ifEmpty { "/" } + " · con le stesse cartelle del telefono", icon = Icons.Outlined.Folder) { editingFolder = true }
        }

        MLGroup("Cosa salvare") {
            MLSwitchRow("Foto della fotocamera", "Cartella DCIM", c.photos, icon = Icons.Outlined.Image) { v -> BackupStore.update { it.copy(photos = v) } }
            MLSwitchRow("Video", "DCIM e Movies", c.videos, icon = Icons.Outlined.Movie) { v -> BackupStore.update { it.copy(videos = v) } }
            MLSwitchRow("Screenshot", null, c.screenshots, icon = Icons.Outlined.Screenshot) { v -> BackupStore.update { it.copy(screenshots = v) } }
            c.folders.forEach { path ->
                MLNavRow(displayName(File(path)), path, icon = Icons.Outlined.Folder, trailing = { Icon(Icons.Outlined.Close, "Togli") }) {
                    BackupStore.update { it.copy(folders = it.folders - path) }
                }
            }
            MLNavRow("Aggiungi una cartella", "Per esempio Download o WhatsApp", icon = Icons.Outlined.CreateNewFolder) { addingFolder = true }
        }

        MLGroup("Notifiche") {
            MLChoiceRow(
                "Avvisi del backup automatico",
                listOf(
                    BackupAlerts.DAILY to "Una sola, con il totale di oggi",
                    BackupAlerts.EACH to "Una a ogni backup",
                    BackupAlerts.PROBLEMS to "Solo se non riesce da un giorno",
                    BackupAlerts.OFF to "Nessuna"
                ),
                c.alerts
            ) { v -> BackupStore.update { it.copy(alerts = v) } }
        }

        MLGroup("Rete e batteria") {
            MLChoiceRow(
                "Con i dati mobili",
                listOf(Mobile.PHOTOS to "Foto sì, video su Wi-Fi", Mobile.ALL to "Tutto", Mobile.NONE to "Aspetta il Wi-Fi"),
                c.mobile
            ) { v -> BackupStore.update { it.copy(mobile = v) } }
            MLNavRow(
                "Senza limiti di batteria",
                if (free) "Attivo: i video lunghi si copiano anche in background" else "Consigliato: tocca per consentirlo",
                icon = Icons.Outlined.BatteryChargingFull
            ) {
                if (!free) try {
                    ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)))
                } catch (_: Exception) { }
            }
        }

        MLGroup("Altro") {
            MLNavRow("Ricontrolla tutto", "Ricopia anche i file che hai tolto dalla destinazione", icon = Icons.Outlined.Refresh) {
                BackupStore.forgetCopied(c)
                FileOps.post("Al prossimo backup ricontrollo tutti i file")
            }
            MLNavRow("Come funziona", "Copia solo dal telefono alla destinazione: non cancella nulla", icon = Icons.Outlined.CloudUpload, trailing = null) {}
        }
    }

    if (choosing) TargetDialog { choosing = false }
    if (addingFolder) FolderPicker(onDismiss = { addingFolder = false }) { dir ->
        addingFolder = false
        BackupStore.update { if (dir.absolutePath in it.folders) it else it.copy(folders = it.folders + dir.absolutePath) }
    }
    if (editingFolder) {
        var text by remember { mutableStateOf(c.folder) }
        AlertDialog(
            onDismissRequest = { editingFolder = false },
            title = { Text("Cartella sulla destinazione") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Percorso") }) },
            confirmButton = { TextButton(onClick = { BackupStore.update { it.copy(folder = text.trim().trim('/')) }; editingFolder = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { editingFolder = false }) { Text("Annulla") } }
        )
    }
}

/** Scelta della destinazione: dispositivi in rete, server FTP scritto a mano, micro SD e USB. */
@Composable
private fun TargetDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    DisposableEffect(Unit) {
        Discovery.start(ctx)
        onDispose { Discovery.stop() }
    }
    val found by Discovery.devices.collectAsStateWithLifecycle()
    val saved = remember { DeviceStore.saved(ctx).map { it.device } }
    val devices = found + saved.filter { s -> found.none { it.key == s.key } }
    var login by remember { mutableStateOf<RemoteDevice?>(null) }
    var manual by remember { mutableStateOf(false) }

    fun choose(t: BackupTarget) {
        BackupStore.update { it.copy(target = t) }
        BackupJob.apply(ctx)
        onDismiss()
    }

    val device = login
    if (device != null || manual) {
        LoginDialog(device, onDismiss = { login = null; manual = false }) { d, l -> choose(BackupTarget.Ftp(d, l)) }
        return
    }

    @Composable
    fun Item(title: String, subtitle: String, onClick: () -> Unit) {
        Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Destinazione") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                devices.forEach { d -> Item(d.name, (if (d.fmPlus) "File Manager+ · " else "") + "${d.host}:${d.port}") { login = d } }
                if (devices.isEmpty()) Text("Cerco dispositivi… Accendi l'Accesso da rete sull'altro.", color = cs.onSurfaceVariant)
                Volumes.extras().forEach { v -> Item(v.name, "Memoria collegata") { choose(BackupTarget.Drive(v.dir.absolutePath, v.name)) } }
                Item("Server FTP", "Scrivi indirizzo e porta a mano") { manual = true }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } }
    )
}

/** Accesso alla destinazione ([device] null = server scritto a mano). Prova il collegamento prima di salvare. */
@Composable
private fun LoginDialog(device: RemoteDevice?, onDismiss: () -> Unit, onOk: (RemoteDevice, RemoteLogin) -> Unit) {
    val ctx = LocalContext.current
    val old = remember { device?.let { DeviceStore.login(ctx, it) } }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("21") }
    var user by remember { mutableStateOf(old?.user ?: if (device != null) "mlapps" else "") }
    var password by remember { mutableStateOf(old?.password ?: "") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(device?.name ?: "Server FTP") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (device == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(host, { host = it }, Modifier.weight(2f), singleLine = true, label = { Text("Indirizzo") })
                    OutlinedTextField(
                        port, { port = it.filter(Char::isDigit) }, Modifier.weight(1f), singleLine = true, label = { Text("Porta") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                }
                OutlinedTextField(user, { user = it }, singleLine = true, label = { Text("Nome utente") })
                OutlinedTextField(password, { password = it }, singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation())
                if (busy) Text("Provo a collegarmi…")
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && (device != null || host.isNotBlank()), onClick = {
                val d = device ?: RemoteDevice(host.trim(), host.trim(), port.toIntOrNull() ?: 21, manual = true)
                val l = RemoteLogin(user.trim(), password)
                busy = true
                error = ""
                scope.launch {
                    val failure = withContext(Dispatchers.IO) {
                        try {
                            // Salvato anche tra i dispositivi: così si impara l'indirizzo Tailscale per fuori casa
                            DeviceStore.remember(ctx, d, l, true)
                            RemoteFtp.safeClose(RemoteFtp.connect(d, l))
                            null
                        } catch (e: Exception) { e.message ?: "Collegamento non riuscito" }
                    }
                    busy = false
                    if (failure == null) onOk(d, l) else error = failure
                }
            }) { Text("Collega") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } }
    )
}

/** Scelta di una cartella del telefono (anche su micro SD e USB). */
@Composable
private fun FolderPicker(onDismiss: () -> Unit, onPick: (File) -> Unit) {
    var dir by remember { mutableStateOf<File?>(ROOT) }
    val current = dir
    val children = remember(current) {
        current?.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.sortedBy { it.name.lowercase() }
            ?: Volumes.all().map { it.dir }
    }
    val isRoot = current != null && Volumes.all().any { it.dir.absolutePath == current.absolutePath }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(current?.let { displayName(it) } ?: "Memorie") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (current != null) Text(
                    "‹ Indietro", Modifier.fillMaxWidth().clickable { dir = if (isRoot) null else current.parentFile }.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.primary
                )
                children.forEach { f ->
                    Text(displayName(f), Modifier.fillMaxWidth().clickable { dir = f }.padding(vertical = 12.dp))
                }
            }
        },
        confirmButton = { TextButton(enabled = current != null && !isRoot, onClick = { current?.let(onPick) }) { Text("Scegli questa") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } }
    )
}
