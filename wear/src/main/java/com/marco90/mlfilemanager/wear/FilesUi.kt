package com.marco90.mlfilemanager.wear

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavHostController
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.MaterialTheme
import com.marco90.mlfilemanager.AppUpdate
import com.marco90.mlfilemanager.data.AppLog
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.data.FileItem
import com.marco90.mlfilemanager.data.Kind
import com.marco90.mlfilemanager.data.displayName
import com.marco90.mlfilemanager.data.formatDate
import com.marco90.mlfilemanager.data.formatSize
import com.marco90.mlfilemanager.data.itemsLabel
import com.marco90.mlfilemanager.data.listFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** File copiato o tagliato, in attesa di "Incolla qui". */
private class Clip(val file: File, val move: Boolean)

private var clip by mutableStateOf<Clip?>(null)
/** Cambia quando si elimina, incolla o installa: le liste aperte si rileggono. */
private var changes by mutableIntStateOf(0)

private fun iconOf(k: Kind): ImageVector = when (k) {
    Kind.FOLDER -> Icons.Rounded.Folder
    Kind.IMAGE -> Icons.Rounded.Image
    Kind.AUDIO -> Icons.Rounded.MusicNote
    Kind.APK -> Icons.Rounded.Android
    else -> Icons.AutoMirrored.Rounded.InsertDriveFile
}

/** Aumenta ogni volta che la pagina torna in primo piano. */
@Composable
private fun resumes(): Int {
    var n by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { n++; onPauseOrDispose { } }
    return n
}

// ---------- APK ----------

@Composable
fun ApkList(nav: NavHostController) {
    val ctx = LocalContext.current
    val n = resumes()
    val apks by produceState<List<FileItem>?>(null, n, changes) {
        value = withContext(Dispatchers.IO) { Storage.apks(ctx).map { FileItem(it) } }
    }
    Page("APK e quadranti") {
        val l = apks
        when {
            l == null -> item { CircularProgressIndicator() }
            l.isEmpty() -> {
                item { Note("Nessun APK sull'orologio. Mandane uno dal telefono o dal PC.") }
                item { Entry("Ricevi file", primary = true) { nav.navigate("ricevi") } }
            }
            else -> items(l) { f -> Entry(f.name, formatSize(f.size), Icons.Rounded.Android) { nav.openFile(f.path) } }
        }
    }
}

// ---------- Cartelle ----------

@Composable
fun FolderScreen(nav: NavHostController, path: String) {
    val ctx = LocalContext.current
    val dir = remember(path) { File(path) }
    val scope = rememberCoroutineScope()
    val n = resumes()
    var busy by remember { mutableStateOf(false) }
    val files by produceState<List<FileItem>?>(null, n, changes, path) {
        value = withContext(Dispatchers.IO) { listFolder(dir, AppSettings.get(ctx)) }
    }
    val title = if (dir == Storage.ownDir(ctx)) "Cartella dell'app" else displayName(dir)
    Page(title) {
        clip?.let { c ->
            item {
                Entry("Incolla qui", c.file.name, Icons.Rounded.ContentPaste, primary = true, enabled = !busy) {
                    busy = true
                    scope.launch {
                        val err = withContext(Dispatchers.IO) { attempt { Storage.paste(c.file, dir, c.move) } }
                        busy = false
                        if (err == null) clip = null else toast(ctx, err)
                        changes++
                    }
                }
            }
            item { Entry("Annulla", enabled = !busy) { clip = null } }
        }
        val l = files
        when {
            l == null || busy -> item { CircularProgressIndicator() }
            l.isEmpty() -> item { Note("Cartella vuota") }
            else -> items(l) { f ->
                Entry(f.name, if (f.isDir) itemsLabel(f.children) else formatSize(f.size), iconOf(f.kind)) {
                    if (f.isDir) nav.openFolder(f.path) else nav.openFile(f.path)
                }
            }
        }
        // Le cartelle si gestiscono dal loro interno, tranne quella di partenza
        if (dir != Storage.root(ctx) && l != null) item { Entry("Gestisci cartella", icon = Icons.Rounded.Folder) { nav.openFile(path) } }
        if (!Storage.allFiles() && dir == Storage.root(ctx)) item { Entry("Vedi tutta la memoria", "Serve un permesso") { nav.navigate("permessi") } }
    }
}

// ---------- Un file (o una cartella da gestire) ----------

@Composable
fun FileScreen(nav: NavHostController, path: String) {
    val ctx = LocalContext.current
    val file = remember(path) { File(path) }
    val scope = rememberCoroutineScope()
    val n = resumes()
    val state by Installer.state.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    val isApk = file.extension.equals("apk", true) && file.isFile
    val apk by produceState<Pair<Boolean, ApkInfo?>>(false to null, path, state) {
        if (isApk) value = true to withContext(Dispatchers.IO) { Installer.read(ctx, file) }
    }
    // L'esito di un'altra installazione non riguarda questo file
    DisposableEffect(path) { Installer.reset(); onDispose { } }
    val canInstall = remember(n) { ctx.packageManager.canRequestPackageInstalls() }
    val item = remember(path, n, changes) { FileItem(file) }

    if (confirm) {
        Page("Eliminare ${file.name}?") {
            item {
                Entry("Elimina", icon = Icons.Rounded.Delete, primary = true) {
                    scope.launch {
                        val err = withContext(Dispatchers.IO) { attempt { Storage.delete(file) } }
                        if (err != null) { toast(ctx, err); confirm = false; return@launch }
                        AppLog.i("File", "Eliminato ${file.absolutePath}")
                        changes++
                        nav.popBackStack()
                        // Eliminata la cartella in cui ci si trovava: si torna a quella sopra
                        if (item.isDir) nav.popBackStack()
                    }
                }
            }
            item { Entry("Annulla") { confirm = false } }
        }
        return
    }

    val info = apk.second
    Page(info?.label ?: file.name) {
        if (isApk) {
            info?.icon?.let { d ->
                item { Image(remember(d) { d.toBitmap(120, 120).asImageBitmap() }, null, Modifier.size(52.dp)) }
            }
            if (info != null) item {
                Note((if (info.watchFace) "Quadrante" else "App") + " · ${info.version}" + (info.installed?.let { "\nInstallata: $it" } ?: ""))
            }
            when (val s = state) {
                is Installer.State.Working -> { item { CircularProgressIndicator() }; item { Note(s.text) } }
                is Installer.State.Done -> item { Note(s.text, MaterialTheme.colors.secondary) }
                is Installer.State.Failed -> {
                    item { Note(s.text, MaterialTheme.colors.error) }
                    if (s.conflict && info != null) item { Entry("Disinstalla quella attuale", icon = Icons.Rounded.Delete) { Installer.uninstall(ctx, info.pkg, info.label) } }
                }
                else -> {}
            }
            if (apk.first && info == null) item { Note("APK non leggibile o incompleto", MaterialTheme.colors.error) }
            if (info != null && state !is Installer.State.Working) {
                item {
                    Entry(if (info.installed == null) "Installa" else "Aggiorna o reinstalla", icon = Icons.Rounded.Android, primary = true) {
                        scope.launch(Dispatchers.IO) { Installer.install(ctx.applicationContext, file, info) }
                    }
                }
                if (!canInstall) item { Entry("Permesso per installare", "Da dare una volta") { nav.navigate("permessi") } }
            }
        }
        item { Note((if (item.isDir) itemsLabel(item.children) else formatSize(item.size)) + "\n" + formatDate(item.modified, "d MMM yyyy, HH:mm")) }
        if (item.kind == Kind.IMAGE || item.kind == Kind.TEXT) item {
            Entry("Apri", icon = Icons.Rounded.Visibility, primary = true) { nav.navigate("vedi/${Uri.encode(path)}") }
        }
        item { Entry("Copia", icon = Icons.Rounded.ContentCopy) { clip = Clip(file, false); toast(ctx, "Apri una cartella e tocca Incolla qui"); nav.popBackStack() } }
        item { Entry("Sposta", icon = Icons.Rounded.ContentCut) { clip = Clip(file, true); toast(ctx, "Apri una cartella e tocca Incolla qui"); nav.popBackStack() } }
        item { Entry("Elimina", icon = Icons.Rounded.Delete) { confirm = true } }
    }
}

/** Foto e testi, in sola lettura. */
@Composable
fun ViewScreen(path: String) {
    val file = remember(path) { File(path) }
    if (com.marco90.mlfilemanager.data.kindOf(file.name) == Kind.IMAGE) {
        val image by produceState<Pair<Boolean, androidx.compose.ui.graphics.ImageBitmap?>>(false to null, path) {
            value = true to withContext(Dispatchers.IO) {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, o)
                o.inSampleSize = (maxOf(o.outWidth, o.outHeight) / 700).coerceAtLeast(1)
                o.inJustDecodeBounds = false
                BitmapFactory.decodeFile(path, o)?.asImageBitmap()
            }
        }
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            val i = image.second
            if (i != null) Image(i, file.name, Modifier.fillMaxSize())
            else if (image.first) Note("Foto non leggibile", MaterialTheme.colors.error) else CircularProgressIndicator()
        }
        return
    }
    val lines by produceState<List<String>>(emptyList(), path) {
        value = withContext(Dispatchers.IO) {
            try { file.bufferedReader().useLines { it.take(400).map { l -> l.take(500) }.toList() } } catch (e: Exception) { listOf("Impossibile leggere: ${e.message}") }
        }
    }
    Page(file.name) { items(lines) { Note(it, MaterialTheme.colors.onSurface) } }
}

private inline fun attempt(f: () -> Unit): String? = try { f(); null } catch (e: Exception) { e.message ?: "Operazione non riuscita" }

private fun toast(ctx: Context, s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()

// ---------- Impostazioni ----------

@Composable
fun SettingsScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val s = remember { AppSettings.get(ctx) }
    val n = resumes()
    val ok = remember(n) { Storage.allFiles() && ctx.packageManager.canRequestPackageInstalls() }
    Page("Impostazioni") {
        item { Entry("Permessi", if (ok) "Tutto a posto" else "Da completare") { nav.navigate("permessi") } }
        item { Entry("Nuova password", "Ora: ${s.netPassword}") { s.netPassword = (1000..9999).random().toString(); toast(ctx, "Vale dalla prossima accensione") } }
        item { Entry("File nascosti", if (s.showHidden) "Visibili" else "Non visibili") { s.showHidden = !s.showHidden; s.netShowHidden = s.showHidden } }
        item { Entry("Log", "Per capire gli errori") { nav.navigate("vedi/${Uri.encode(File(ctx.filesDir, "mlfilemanager.log").absolutePath)}") } }
        item { Note("Versione ${AppUpdate.installedName(ctx)}") }
    }
}

@Composable
fun PermissionsScreen() {
    val ctx = LocalContext.current
    val n = resumes()
    val files = remember(n) { Storage.allFiles() }
    val install = remember(n) { ctx.packageManager.canRequestPackageInstalls() }
    val pkg = ctx.packageName
    fun open(action: String) {
        try {
            ctx.startActivity(Intent(action, Uri.parse("package:$pkg")))
        } catch (_: ActivityNotFoundException) {
            toast(ctx, "Su questo orologio la schermata non c'è: usa il comando ADB")
        } catch (e: Exception) { toast(ctx, "Non si apre: ${e.message}") }
    }
    val good = Color(0xFF9BE3A8)
    Page("Permessi") {
        item { Note(if (files) "✓ Accesso a tutti i file" else "Accesso a tutti i file: manca", if (files) good else MaterialTheme.colors.secondary) }
        if (!files) {
            item { Entry("Prova dalle impostazioni") { open(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION) } }
            item { Note("Se non si apre, da ADB:") }
            item { Note("adb shell appops set --uid $pkg MANAGE_EXTERNAL_STORAGE allow", MaterialTheme.colors.onSurface, mono = true) }
        }
        item { Note(if (install) "✓ Installare app" else "Installare app: manca", if (install) good else MaterialTheme.colors.secondary) }
        if (!install) {
            item { Entry("Prova dalle impostazioni") { open(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES) } }
            item { Note("Se non si apre, da ADB:") }
            item { Note("adb shell appops set $pkg REQUEST_INSTALL_PACKAGES allow", MaterialTheme.colors.onSurface, mono = true) }
        }
    }
}

// ---------- Aggiornamenti dell'app ----------

@Composable
fun UpdateScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(AppUpdate.state) }
    val install by Installer.state.collectAsState()
    DisposableEffect(Unit) {
        val l = AppUpdate.Listener { state = AppUpdate.state }
        AppUpdate.addListener(l)
        Installer.reset()
        onDispose { AppUpdate.removeListener(l) }
    }
    LaunchedEffect(Unit) { if (AppUpdate.state is AppUpdate.State.Idle || AppUpdate.state is AppUpdate.State.UpToDate) AppUpdate.check(ctx) }
    Page("Aggiornamenti") {
        when (val s = state) {
            is AppUpdate.State.UpToDate -> { item { Note("Hai l'ultima versione (${s.installed})") }; item { Entry("Controlla ancora") { AppUpdate.check(ctx) } } }
            is AppUpdate.State.Available -> { item { Note("${s.release.name}\n${AppUpdate.mb(s.release.size)}") }; item { Entry("Scarica", primary = true) { AppUpdate.download(ctx) } } }
            is AppUpdate.State.Downloading -> { item { Note(AppUpdate.progressText(s.done, s.total, s.speed)) }; item { Entry("Pausa") { AppUpdate.pause() } } }
            is AppUpdate.State.Paused -> { item { Note("In pausa · " + AppUpdate.progressText(s.done, s.total)) }; item { Entry("Riprendi", primary = true) { AppUpdate.download(ctx) } } }
            is AppUpdate.State.Ready -> {
                item { Note("${s.release.name} è pronta") }
                item {
                    Entry("Installa", primary = true, enabled = install !is Installer.State.Working) {
                        scope.launch(Dispatchers.IO) { Installer.read(ctx, s.file)?.let { Installer.install(ctx.applicationContext, s.file, it) } }
                    }
                }
            }
            is AppUpdate.State.Failed -> {
                item { Note(s.message, MaterialTheme.colors.error) }
                item { Entry(if (s.release != null) "Riprendi" else "Riprova", primary = true) { if (s.release != null) AppUpdate.download(ctx) else AppUpdate.check(ctx) } }
            }
            else -> item { CircularProgressIndicator() }
        }
        (install as? Installer.State.Failed)?.let { f -> item { Note(f.text, MaterialTheme.colors.error) } }
    }
}
