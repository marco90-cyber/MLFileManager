package com.marco90.mlfilemanager.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.marco.mltheme.MLTheme
import com.marco90.mlfilemanager.AppUpdateHost
import com.marco90.mlfilemanager.data.AppLog
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.data.Cat
import com.marco90.mlfilemanager.data.FileItem
import com.marco90.mlfilemanager.data.FileOps
import com.marco90.mlfilemanager.data.Incoming
import com.marco90.mlfilemanager.data.IncomingAction
import com.marco90.mlfilemanager.data.Jobs
import com.marco90.mlfilemanager.data.Kind
import com.marco90.mlfilemanager.data.ROOT
import com.marco90.mlfilemanager.data.Trash
import com.marco90.mlfilemanager.data.formatSize
import com.marco90.mlfilemanager.data.installApk
import com.marco90.mlfilemanager.data.isUnder
import com.marco90.mlfilemanager.data.openExternal
import com.marco90.mlfilemanager.net.DeviceStore
import com.marco90.mlfilemanager.net.RemoteDevice
import com.marco90.mlfilemanager.net.RemoteItem
import com.marco90.mlfilemanager.net.RemoteLogin
import com.marco90.mlfilemanager.net.RemoteOps
import com.marco90.mlfilemanager.net.RemoteSession
import com.marco90.mlfilemanager.net.Transfers
import com.marco90.mlfilemanager.viewer.AudioPlayerScreen
import com.marco90.mlfilemanager.viewer.ImageViewerScreen
import com.marco90.mlfilemanager.viewer.PdfViewerScreen
import com.marco90.mlfilemanager.viewer.RemoteImagesScreen
import com.marco90.mlfilemanager.viewer.RemoteTracks
import com.marco90.mlfilemanager.viewer.TextEditorScreen
import com.marco90.mlfilemanager.viewer.VideoPlayerScreen
import kotlinx.coroutines.launch
import java.io.File

/** Le schermate dell'app (una pila: Indietro torna alla precedente). */
sealed interface Screen {
    data object Home : Screen
    data class Folder(val path: String) : Screen
    data class Category(val cat: Cat) : Screen
    data class Search(val path: String) : Screen
    data object Analysis : Screen
    data object Devices : Screen
    data object Network : Screen
    data object Apps : Screen
    data class Archive(val path: String) : Screen
    data class Pdf(val path: String) : Screen
    data object Settings : Screen
    data object Trash : Screen
    data object Updates : Screen
    data object Log : Screen
    data class Remote(val device: RemoteDevice, val path: String = "/") : Screen
    data class RemoteImages(val device: RemoteDevice, val items: List<RemoteItem>, val index: Int) : Screen
    data class RemoteVideo(val device: RemoteDevice, val item: RemoteItem) : Screen
    data class RemoteAudio(val device: RemoteDevice, val items: List<RemoteItem>, val index: Int) : Screen
    /** File di testo di un server: si modifica la copia [local] e a ogni salvataggio torna sul server. */
    data class RemoteText(val device: RemoteDevice, val remote: String, val local: String) : Screen
    data class Images(val paths: List<String>, val index: Int) : Screen
    data class Video(val path: String) : Screen
    data class Audio(val paths: List<String>, val index: Int) : Screen
    data class Text(val path: String) : Screen
    /** Scelta della cartella dove salvare ciò che arriva da Condividi. */
    data class SaveTo(val uris: List<String>) : Screen
}

class Nav(private val stack: MutableList<Screen>) {
    val current: Screen get() = stack.last()
    fun push(s: Screen) { AppLog.d("Nav", "Apro ${s.toString().take(200)}"); stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun replace(s: Screen) { stack[stack.lastIndex] = s }
    fun home() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun openFolder(f: File) = push(Screen.Folder(f.absolutePath))
}

@Composable
fun AppRoot() {
    MLTheme {
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
            val ctx = LocalContext.current
            var resumed by remember { mutableIntStateOf(0) }
            val owner = LocalLifecycleOwner.current
            DisposableEffect(owner) {
                val obs = LifecycleEventObserver { _, e -> 
                    if (e == Lifecycle.Event.ON_RESUME) {
                        // Al primo avvio le schermate stanno già caricando: si ricarica solo al ritorno nell'app
                        if (resumed++ > 0) FileOps.notifyChanged()
                    }
                }
                owner.lifecycle.addObserver(obs)
                onDispose { owner.lifecycle.removeObserver(obs) }
            }
            val granted = remember(resumed) { Environment.isExternalStorageManager() }
            if (!granted) {
                PermissionScreen {
                    try {
                        ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName)))
                    } catch (_: Exception) {
                        ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                }
                return@Surface
            }
            // Serve per la notifica di copie e trasferimenti
            val askNotifications = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }
            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= 33 &&
                    ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }

            val stack = remember { mutableStateListOf<Screen>(Screen.Home) }
            val nav = remember { Nav(stack) }
            val holder = rememberSaveableStateHolder()
            BackHandler(enabled = stack.size > 1) { nav.pop() }

            // "Apri con", Condividi e apri-cartella da altre app.
            val incoming by Incoming.pending.collectAsStateWithLifecycle()
            LaunchedEffect(incoming) {
                val a = incoming ?: return@LaunchedEffect
                Incoming.consume()
                nav.home()
                when (a) {
                    is IncomingAction.Folder -> nav.openFolder(a.dir)
                    is IncomingAction.Save -> nav.push(Screen.SaveTo(a.uris))
                    is IncomingAction.View -> {
                        val item = FileItem(a.file)
                        val siblings = if (isUnder(a.file, ROOT)) a.file.parentFile?.listFiles()?.map { FileItem(it) } ?: listOf(item) else listOf(item)
                        openItem(ctx, nav, item, siblings)
                    }
                }
            }

            val key = "${stack.size}:${nav.current.hashCode()}"
            holder.SaveableStateProvider(key) {
                when (val s = nav.current) {
                    Screen.Home -> HomeScreen(nav)
                    is Screen.Folder -> BrowserScreen(nav, Source.Folder(File(s.path)))
                    is Screen.Category -> BrowserScreen(nav, Source.Category(s.cat))
                    is Screen.Search -> BrowserScreen(nav, Source.Search(File(s.path)))
                    Screen.Analysis -> AnalysisScreen(nav)
                    Screen.Devices -> DevicesScreen(nav)
                    Screen.Network -> ServerScreen(onBack = { nav.pop() })
                    Screen.Apps -> AppsScreen(nav)
                    is Screen.Archive -> ArchiveScreen(nav, s.path)
                    is Screen.Pdf -> PdfViewerScreen(nav, s.path)
                    Screen.Settings -> SettingsScreen(nav)
                    Screen.Trash -> TrashScreen(nav)
                    Screen.Updates -> UpdatesScreen({ nav.pop() }, { nav.push(Screen.Log) })
                    Screen.Log -> LogScreen { nav.pop() }
                    is Screen.Remote -> RemoteScreen(nav, s.device, s.path)
                    is Screen.RemoteImages -> WithLogin(nav, s.device) { RemoteImagesScreen(nav, s.device, it, s.items, s.index) }
                    is Screen.RemoteVideo -> WithLogin(nav, s.device) {
                        VideoPlayerScreen(nav, s.item.path, RemoteTracks(s.device, it, listOf(s.item)))
                    }
                    is Screen.RemoteAudio -> WithLogin(nav, s.device) {
                        AudioPlayerScreen(nav, s.items.map { i -> i.path }, s.index, RemoteTracks(s.device, it, s.items))
                    }
                    is Screen.RemoteText -> WithLogin(nav, s.device) { login ->
                        TextEditorScreen(nav, s.local) { file ->
                            val session = RemoteSession(s.device, login)
                            try { session.replaceFile(file, s.remote); RemoteOps.notifyChanged() } finally { session.close() }
                        }
                    }
                    is Screen.Images -> ImageViewerScreen(nav, s.paths, s.index)
                    is Screen.Video -> VideoPlayerScreen(nav, s.path)
                    is Screen.Audio -> AudioPlayerScreen(nav, s.paths, s.index)
                    is Screen.Text -> TextEditorScreen(nav, s.path)
                    is Screen.SaveTo -> SaveToScreen(nav, s.uris)
                }
            }
            ProgressDialog()
            PromptDialogs()
            Messages()
            AppUpdateHost()
        }
    }
}

/** Schermate che leggono da un server: la password si chiede a DeviceStore, non viaggia nella pila (finisce nel registro). */
@Composable
private fun WithLogin(nav: Nav, device: RemoteDevice, content: @Composable (RemoteLogin) -> Unit) {
    val ctx = LocalContext.current
    val login = remember { DeviceStore.login(ctx, device) }
    if (login == null) LaunchedEffect(Unit) { nav.pop() } else content(login)
}

/** Apre un file con il visualizzatore giusto (o con un'altra app). */
fun openItem(ctx: Context, nav: Nav, item: FileItem, siblings: List<FileItem>) {
    if (item.isDir) { nav.openFolder(item.file); return }
    when (item.kind) {
        Kind.IMAGE -> {
            val imgs = siblings.filter { it.kind == Kind.IMAGE }
            nav.push(Screen.Images(imgs.map { it.path }, imgs.indexOfFirst { it.path == item.path }.coerceAtLeast(0)))
        }
        Kind.VIDEO -> nav.push(Screen.Video(item.path))
        Kind.AUDIO -> {
            val list = siblings.filter { it.kind == Kind.AUDIO }
            nav.push(Screen.Audio(list.map { it.path }, list.indexOfFirst { it.path == item.path }.coerceAtLeast(0)))
        }
        Kind.TEXT -> nav.push(Screen.Text(item.path))
        Kind.ARCHIVE -> nav.push(Screen.Archive(item.path))
        Kind.DOCUMENT -> if (item.name.endsWith(".pdf", true)) nav.push(Screen.Pdf(item.path)) else openExternal(ctx, item.file)
        Kind.APK -> if (item.name.endsWith(".apk", true)) installApk(ctx, item.file) else openExternal(ctx, item.file)
        else -> openExternal(ctx, item.file)
    }
}

@Composable
private fun PermissionScreen(onGrant: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ToneIcon(Icons.Outlined.FolderOpen, Tones.indigo, 96.dp, 32.dp, 48.dp)
        Spacer(Modifier.height(24.dp))
        Text("Benvenuto in MLFileManager", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(
            "Per mostrare e gestire tutti i tuoi file, l'app ha bisogno del permesso «Accesso a tutti i file».",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(28.dp))
        Button(onClick = onGrant, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Consenti l'accesso") }
    }
}

@Composable
private fun ProgressDialog() {
    val jobs by Jobs.list.collectAsStateWithLifecycle()
    val show by Jobs.showDialog.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val binary = AppSettings.get(ctx).binaryUnits
    if (jobs.isEmpty()) return
    if (!show) {
        // In background: un bottone piccolo per riaprire il riquadro
        val total = jobs.sumOf { it.total }
        val label = if (total > 0) "${jobs.sumOf { it.done.coerceAtMost(it.total) } * 100 / total}%" else "${jobs.size}"
        Box(Modifier.fillMaxSize().navigationBarsPadding().padding(end = 16.dp, bottom = 96.dp), contentAlignment = Alignment.BottomStart) {
            Button(onClick = { Jobs.showDialog.value = true }, modifier = Modifier.padding(start = 16.dp)) { Text("Operazione in corso · $label") }
        }
        return
    }
    val job = jobs.first()
    AlertDialog(
        onDismissRequest = { Jobs.showDialog.value = false },
        title = { Text(job.title + if (job.paused) " · in pausa" else if (job.waiting) " · in attesa" else "") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val small = MaterialTheme.typography.bodySmall
                val soft = MaterialTheme.colorScheme.onSurfaceVariant
                if (job.waiting) Text("Il server non risponde. Riparto da solo appena torna.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                if (job.preparing) Text("Preparazione…", style = MaterialTheme.typography.bodyMedium)
                if (job.total > 0) {
                    Text("Totale ${(job.fraction * 100).toInt()}%", style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(progress = { job.fraction }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                val parts = buildList {
                    if (job.total > 0) add("${formatSize(job.done, binary)} di ${formatSize(job.total, binary)}")
                    if (job.totalFiles > 0) add("${job.files} di ${job.totalFiles} file")
                }
                if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = small, color = soft)
                if (job.speed > 0 && !job.paused && !job.waiting) Text(
                    "${formatSize(job.speed, binary)}/s" + if (job.eta >= 0) " · ${Transfers.etaText(job.eta)} rimanenti in totale" else "",
                    style = small, color = soft
                )
                if (job.current.isNotEmpty()) Text(job.current, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                if (job.currentTotal > 0) LinearProgressIndicator(
                    progress = { (job.currentDone.toFloat() / job.currentTotal).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth()
                )
                if (jobs.size > 1) Text("Altre operazioni in corso: ${jobs.size - 1}", style = small, color = soft)
            }
        },
        confirmButton = { TextButton(onClick = { Jobs.showDialog.value = false }) { Text("In background") } },
        dismissButton = {
            Row {
                TextButton(onClick = { Jobs.cancel(job.id) }) { Text("Annulla") }
                TextButton(onClick = { Jobs.togglePause(job.id) }) { Text(if (job.paused) "Riprendi" else "Pausa") }
            }
        }
    )
}

@Composable
private fun Messages() {
    val ctx = LocalContext.current
    val msg by FileOps.message.collectAsStateWithLifecycle()
    LaunchedEffect(msg) {
        msg?.let { Toast.makeText(ctx, it, if (it.length > 60) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show(); FileOps.clearMessage() }
    }
}
