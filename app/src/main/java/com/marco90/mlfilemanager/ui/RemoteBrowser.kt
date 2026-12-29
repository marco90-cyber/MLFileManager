package com.marco90.mlfilemanager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.data.FileItem
import com.marco90.mlfilemanager.data.FileOps
import com.marco90.mlfilemanager.data.Kind
import com.marco90.mlfilemanager.data.NAME_TAKEN
import com.marco90.mlfilemanager.data.downloadsDir
import com.marco90.mlfilemanager.data.formatDate
import com.marco90.mlfilemanager.data.formatSize
import com.marco90.mlfilemanager.data.freeName
import com.marco90.mlfilemanager.data.invalidName
import com.marco90.mlfilemanager.data.isUnder
import com.marco90.mlfilemanager.data.itemsLabel
import com.marco90.mlfilemanager.data.kindOf
import com.marco90.mlfilemanager.data.mimeOf
import com.marco90.mlfilemanager.data.openExternal
import com.marco90.mlfilemanager.data.sortItems
import com.marco90.mlfilemanager.data.whatLabel
import com.marco90.mlfilemanager.net.DeviceStore
import com.marco90.mlfilemanager.net.RemoteClip
import com.marco90.mlfilemanager.net.RemoteClipData
import com.marco90.mlfilemanager.net.RemoteDevice
import com.marco90.mlfilemanager.net.RemoteFtp
import com.marco90.mlfilemanager.net.RemoteItem
import com.marco90.mlfilemanager.net.RemoteLogin
import com.marco90.mlfilemanager.net.RemoteOps
import com.marco90.mlfilemanager.net.RemoteSession
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// =====================================================================
//  Navigazione nei file dell'altro dispositivo: come la memoria del telefono
// =====================================================================

/** Collegamento tenuto aperto ed elenchi già visti, così passando tra le cartelle non si ricomincia da capo. */
private object RemoteCache {
    private var key = ""
    private var session: RemoteSession? = null
    val listings = HashMap<String, List<RemoteItem>>()

    fun session(d: RemoteDevice, login: RemoteLogin): RemoteSession {
        val k = "${d.key}|${d.host}|${d.port}|${login.hashCode()}"
        session?.takeIf { key == k }?.let { return it }
        session?.close()
        listings.clear()
        key = k
        return RemoteSession(d, login).also { session = it }
    }
}

private sealed interface RDlg {
    data object NewFolder : RDlg
    data object NewFile : RDlg
    data class Rename(val item: RemoteItem) : RDlg
    data class Delete(val items: List<RemoteItem>) : RDlg
    data class Props(val items: List<RemoteItem>) : RDlg
    data class Zip(val items: List<RemoteItem>) : RDlg
    data class Archive(val item: RemoteItem) : RDlg
    data class Conflict(val data: RemoteClipData, val names: List<String>, val canReplace: Boolean) : RDlg
    data object Sort : RDlg
    data object Server : RDlg
}

private fun RemoteItem.asFileItem() = FileItem(File(path), name, isDir, size, modified, 0)

private fun editDir(cache: File): File {
    val root = File(cache, "remote_edit").apply { deleteRecursively() }
    return File(root, "${System.currentTimeMillis()}").apply { mkdirs() }
}

/** Apre il server com'è salvato adesso: se si cambiano indirizzo o password, la schermata si ricollega. */
@Composable
fun RemoteScreen(nav: Nav, opened: RemoteDevice, path: String) {
    val ctx = LocalContext.current
    val version = DeviceStore.version
    val device = remember(version) { DeviceStore.current(ctx, opened) }
    val login = remember(version) { DeviceStore.login(ctx, device) }
    if (login == null) LoginDialog(device, onDismiss = { nav.pop() }) {}
    else key(device.host, device.port, login) { RemoteFolder(nav, device, login, path) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteFolder(nav: Nav, device: RemoteDevice, login: RemoteLogin, path: String) {
    val ctx = LocalContext.current
    val s = AppSettings.get(ctx)
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val session = remember { RemoteCache.session(device, login) }

    var items by remember { mutableStateOf(RemoteCache.listings[path]) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val changed by RemoteOps.changed.collectAsStateWithLifecycle()

    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val filters = rememberSearchFilters()
    var results by remember { mutableStateOf<List<RemoteItem>>(emptyList()) }
    var walking by remember { mutableStateOf(false) }

    val selected = rememberSelection()
    var dialog by remember { mutableStateOf<RDlg?>(null) }
    val listState = rememberLazyListState()

    fun closeSearch() { searching = false; query = ""; filters.clear(); selected.clear() }

    LaunchedEffect(reload, changed) {
        loading = true; error = null
        try {
            val l = session.list(path)
            RemoteCache.listings[path] = l
            items = l
            selected.retain((l + results).mapTo(HashSet()) { it.path })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Errore di collegamento"
        }
        loading = false
    }

    // Ricerca: scorre le cartelle del server una alla volta, con una connessione a parte
    LaunchedEffect(searching, query, filters.type, filters.size, filters.date, s.showHidden, reload, changed) {
        results = emptyList(); walking = false
        val q = query.trim()
        if (!searching || (q.isEmpty() && !filters.active)) return@LaunchedEffect
        walking = true
        delay(400)
        val match = filters.matcher()
        val walker = RemoteSession(device, login)
        try {
            val found = ArrayList<RemoteItem>()
            val queue = ArrayDeque<String>()
            queue.add(path)
            while (queue.isNotEmpty() && found.size < 1000) {
                val dir = queue.removeFirst()
                val children = try { walker.list(dir) } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (dir == path) FileOps.post("Errore: ${e.message}")
                    continue
                }
                val before = found.size
                children.filter { s.showHidden || !it.name.startsWith(".") }.forEach { c ->
                    if (c.isDir) queue.add(c.path)
                    if (found.size < 1000 && c.name.contains(q, ignoreCase = true) && match(c.name, c.isDir, { c.size }, { c.modified })) found.add(c)
                }
                if (found.size != before) results = found.toList()
            }
        } finally {
            walker.close()
        }
        walking = false
    }

    val all = items.orEmpty()
    // Quello che si vede: selezione e operazioni lavorano solo su questo
    val list = remember(all, results, searching, s.showHidden, s.sortBy, s.sortDesc, s.foldersFirst) {
        val source = if (searching) results else all.filter { s.showHidden || !it.name.startsWith(".") }
        val byPath = source.associateBy { it.path }
        sortItems(source.map { it.asFileItem() }, s.sortBy, s.sortDesc, s.foldersFirst).mapNotNull { byPath[it.path] }
    }
    val selItems = list.filter { it.path in selected }
    val selecting = selected.active
    val remoteClip = RemoteClip.value
    val clip = FileOps.clipboard

    BackHandler(enabled = selecting) { selected.clear() }
    BackHandler(enabled = !selecting && searching) { closeSearch() }

    fun act(block: suspend () -> Unit) {
        scope.launch {
            try { block() } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { FileOps.post("Errore: ${e.message}") }
            reload++
        }
    }

    fun nameError(name: String): String? =
        invalidName(name) ?: if (all.any { it.name == name }) NAME_TAKEN else null

    fun editText(item: RemoteItem) {
        val dir = editDir(ctx.cacheDir)
        RemoteOps.download(device, login, listOf(item), dir) { files ->
            files.firstOrNull()?.let { nav.push(Screen.RemoteText(device, item.path, it.path)) }
        }
    }

    fun open(item: RemoteItem) {
        if (item.isDir) { nav.push(Screen.Remote(device, item.path)); return }
        when (kindOf(item.name)) {
            Kind.IMAGE -> {
                val images = list.filter { !it.isDir && kindOf(it.name) == Kind.IMAGE }
                nav.push(Screen.RemoteImages(device, images, images.indexOfFirst { it.path == item.path }.coerceAtLeast(0)))
            }
            Kind.VIDEO -> nav.push(Screen.RemoteVideo(device, item))
            Kind.AUDIO -> {
                val songs = list.filter { !it.isDir && kindOf(it.name) == Kind.AUDIO }
                nav.push(Screen.RemoteAudio(device, songs, songs.indexOfFirst { it.path == item.path }.coerceAtLeast(0)))
            }
            Kind.TEXT -> editText(item)
            else -> RemoteOps.open(ctx, device, login, item) { f ->
                val fi = FileItem(f)
                openItem(ctx, nav, fi, listOf(fi))
            }
        }
    }

    /** Incolla elementi di un server nella cartella aperta. [replace] null = chiedere se ci sono doppioni. */
    fun pasteRemote(data: RemoteClipData, replace: Boolean?) {
        if (items == null || loading || error != null) { FileOps.post("Aspetta che la cartella sia caricata"); return }
        val same = data.device.key == device.key
        if (same && data.items.any { it.isDir && isUnder(path, it.path) }) {
            FileOps.post("Non puoi incollare una cartella dentro sé stessa"); return
        }
        fun here(i: RemoteItem) = same && RemoteFtp.parent(i.path) == path
        val wanted = data.items.filter { !(data.cut && here(it)) }
        if (wanted.isEmpty()) { RemoteClip.value = null; return }
        val existing = all.associateBy { it.name }
        val doubles = wanted.filter { !here(it) && it.name in existing }
        if (replace == null && doubles.isNotEmpty()) {
            dialog = RDlg.Conflict(data, doubles.map { it.name }, doubles.none { it.isDir || existing[it.name]?.isDir == true })
            return
        }
        val old = if (replace == true) doubles.mapNotNull { existing[it.name] } else emptyList()
        // Con due elementi omonimi solo il primo prende il posto del vecchio
        val replaced = old.map { it.name }.toMutableSet()
        val used = existing.keys.toMutableSet()
        val names = wanted.map { i ->
            if (replaced.remove(i.name)) i.name else freeName(i.name) { it in used }.also { used += it }
        }
        if (same && data.cut) RemoteOps.moveOnServer(device, login, wanted, path, names, old)
        else RemoteOps.transfer(data.device, data.login, wanted, device, login, path, names, data.cut, old)
        RemoteClip.value = null
    }

    fun copy(cut: Boolean) {
        RemoteClip.value = RemoteClipData(device, login, selItems, cut)
        FileOps.clipboard = null
        FileOps.post("Apri la cartella di destinazione, sul server o sul telefono, e tocca «Incolla»")
        selected.clear()
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // ---------- Barra in alto ----------
            val here = if (path == "/") device.name else path.substringAfterLast('/')
            when {
                selecting -> ScreenBar("${selected.size} selezionati", { selected.clear() }, closing = true) {
                    IconButton(onClick = { selected.toggleAll(list.map { it.path }) }) { Icon(Icons.Outlined.SelectAll, "Seleziona tutto") }
                    OverflowMenu {
                        Item("Scarica in Download", Icons.Outlined.Download) {
                            RemoteOps.download(device, login, selItems, downloadsDir()); selected.clear()
                        }
                        Item(if (selItems.any { it.isDir }) "Condividi (cartelle in ZIP)" else "Condividi", Icons.Outlined.Share) {
                            RemoteOps.fetchFor(device, login, selItems) { FileOps.share(ctx, it) }; selected.clear()
                        }
                        val one = selItems.singleOrNull()?.takeIf { !it.isDir }
                        if (one != null) Item("Apri con", Icons.Outlined.OpenInNew) {
                            RemoteOps.fetchFor(device, login, listOf(one)) { files -> files.firstOrNull()?.let { openExternal(ctx, it) } }
                            selected.clear()
                        }
                        if (one != null && kindOf(one.name) == Kind.ARCHIVE) Item("Estrai", Icons.Outlined.Unarchive) { dialog = RDlg.Archive(one) }
                        Item("Proprietà", Icons.Outlined.Info) { dialog = RDlg.Props(selItems) }
                    }
                }
                searching -> Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    BackButton({ closeSearch() })
                    SearchField(query, "Cerca in $here", Modifier.weight(1f)) { query = it; selected.clear() }
                }
                else -> ScreenBar(here, { nav.pop() }, subtitle = "${device.name} · ${device.appName}") {
                    IconButton(onClick = { searching = true }) { Icon(Icons.Outlined.Search, "Cerca") }
                    OverflowMenu {
                        Item("Nuova cartella", Icons.Outlined.CreateNewFolder) { dialog = RDlg.NewFolder }
                        Item("Nuovo file", Icons.Outlined.NoteAdd) { dialog = RDlg.NewFile }
                        Item("Ricarica", Icons.Outlined.Refresh) { reload++ }
                        Item(if (s.showHidden) "Nascondi file nascosti" else "Mostra file nascosti", Icons.Outlined.Visibility) { s.showHidden = !s.showHidden }
                        Item("Modifica server", Icons.Outlined.Edit) { dialog = RDlg.Server }
                        Item("Dimentica server", Icons.Outlined.Close) { DeviceStore.forget(ctx, device); nav.home() }
                    }
                }
            }

            // ---------- Percorso ----------
            if (!searching) Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(Int.MAX_VALUE)).padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                HomeCrumb("Radice") { if (path != "/") nav.push(Screen.Remote(device, "/")) }
                val parts = path.split('/').filter { it.isNotEmpty() }
                parts.forEachIndexed { i, part ->
                    Crumb(part, i == parts.lastIndex) { nav.push(Screen.Remote(device, "/" + parts.take(i + 1).joinToString("/"))) }
                }
            }

            if (searching) SearchFilterRow(filters) { selected.clear() }
            if (searching && walking) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            if (!selecting) SortButton(s.sortBy, s.sortDesc) { dialog = RDlg.Sort }

            // ---------- Elenco ----------
            when {
                !searching && error != null -> CenterMessage(error.orEmpty(), cs.error, "Riprova", { reload++ }) {
                    TextButton(onClick = { dialog = RDlg.Server }) { Text("Modifica server") }
                }
                !searching && items == null -> Loading()
                list.isEmpty() -> CenterMessage(
                    when {
                        searching && query.isBlank() && !filters.active -> "Scrivi o scegli un filtro"
                        searching && walking -> "Sto cercando…"
                        searching -> "Nessun risultato"
                        else -> "Cartella vuota"
                    }
                )
                else -> LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 200.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(list, key = { _, it -> it.path }) { i, item ->
                        val sel = item.path in selected
                        val kindSub = if (item.isDir) "Cartella" else formatSize(item.size, s.binaryUnits)
                        FileRow(
                            item.asFileItem(), sel, false, s.dateFormat, s.binaryUnits,
                            subtitle = if (searching) "$kindSub · ${RemoteFtp.parent(item.path)}" else kindSub,
                            trailing = {
                                if (item.modified > 0) Text(formatDate(item.modified, s.dateFormat), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            },
                            modifier = Modifier.clip(groupShape(i, list.size)).background(if (sel) cs.primaryContainer else cs.surfaceContainer)
                                .combinedClickable(
                                    onClick = { if (selecting) selected.toggle(item.path) else open(item) },
                                    onLongClick = { selected.extendTo(i, list.map { it.path }) }
                                )
                        )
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
                            BarItem("Copia", Icons.Outlined.ContentCopy) { copy(cut = false) },
                            BarItem("Taglia", Icons.Outlined.ContentCut) { copy(cut = true) },
                            BarItem("Rinomina", Icons.Outlined.DriveFileRenameOutline, enabled = selItems.size == 1) { selItems.singleOrNull()?.let { dialog = RDlg.Rename(it) } },
                            BarItem("Comprimi", Icons.Outlined.FolderZip) { dialog = RDlg.Zip(selItems) },
                            BarItem("Elimina", Icons.Outlined.Delete) { dialog = RDlg.Delete(selItems) },
                        )
                    )
                    searching -> {}
                    remoteClip != null -> PasteBar(
                        "${itemsLabel(remoteClip.items.size)} da ${if (remoteClip.cut) "spostare" else "copiare"}",
                        "Scegli la cartella e incolla",
                        onCancel = { RemoteClip.value = null },
                        onPaste = { pasteRemote(remoteClip, null) })
                    clip != null -> PasteBar(
                        "${itemsLabel(clip.files.size)} da ${if (clip.cut) "spostare" else "inviare"}", "su ${device.name}",
                        onCancel = { FileOps.clipboard = null },
                        onPaste = {
                            RemoteOps.upload(device, login, clip.files, path, deleteAfter = clip.cut)
                            FileOps.clipboard = null
                        })
                }
            }
        }
        if (!selecting && !searching && clip == null && remoteClip == null) {
            NewItemButton(Modifier.align(Alignment.BottomEnd), onFolder = { dialog = RDlg.NewFolder }, onFile = { dialog = RDlg.NewFile })
        }
    }

    // ---------- Finestre ----------
    when (val d = dialog) {
        null -> {}
        RDlg.Server -> EditServerDialog(device) { dialog = null }
        RDlg.NewFolder -> NameDialog("Nuova cartella", "", "Crea", onDismiss = { dialog = null }) { n ->
            nameError(n) ?: run { dialog = null; act { session.mkdir(RemoteFtp.join(path, n)) }; null }
        }
        RDlg.NewFile -> NameDialog("Nuovo file", "nuovo.txt", "Crea", onDismiss = { dialog = null }) { n ->
            nameError(n) ?: run {
                dialog = null
                act newFile@{
                    val dir = editDir(ctx.cacheDir)
                    val local = File(dir, n).apply { writeText("") }
                    val remote = RemoteFtp.join(path, n)
                    // L'elenco a schermo può essere vecchio: si ricontrolla, per non svuotare un file che c'è già
                    if (session.list(path).any { it.name == n }) { FileOps.post(NAME_TAKEN); return@newFile }
                    session.replaceFile(local, remote)
                    if (kindOf(n) == Kind.TEXT) nav.push(Screen.RemoteText(device, remote, local.path))
                }
                null
            }
        }
        is RDlg.Rename -> NameDialog("Rinomina", d.item.name, "Rinomina", onDismiss = { dialog = null }) { n ->
            if (n == d.item.name) { dialog = null; null }
            else {
                // Nei risultati della ricerca il file può stare in un'altra cartella: decide il server
                val parent = RemoteFtp.parent(d.item.path)
                invalidName(n) ?: if (parent == path && all.any { it.name == n }) NAME_TAKEN else {
                    dialog = null; selected.clear()
                    act {
                        if (session.list(parent).any { it.name == n }) FileOps.post(NAME_TAKEN)
                        else session.rename(d.item.path, RemoteFtp.join(parent, n))
                    }
                    null
                }
            }
        }
        is RDlg.Delete -> {
            val what = whatLabel(d.items.size, d.items.firstOrNull()?.name)
            ConfirmDialog("Elimina", "Eliminare $what da ${device.name}? Non si potrà recuperare.", "Elimina", onDismiss = { dialog = null }, danger = true) {
                dialog = null; selected.clear()
                act {
                    session.delete(d.items)
                    FileOps.post(if (d.items.size == 1) "Eliminato $what" else "Eliminati $what")
                }
            }
        }
        is RDlg.Props -> RemotePropertiesDialog(device, login, d.items, s) { dialog = null }
        is RDlg.Zip -> ZipDialog(zipName(d.items.map { it.name }, path.substringAfterLast('/')), onDismiss = { dialog = null }) { n, level, password, compatible ->
            val name = withZipExtension(n)
            nameError(name) ?: run {
                RemoteOps.zip(device, login, d.items, path, name, level, password, compatible)
                dialog = null; selected.clear(); null
            }
        }
        is RDlg.Archive -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(d.item.name) },
            text = {
                Column {
                    ChoiceLine("Estrai sul server", "In una nuova cartella accanto all'archivio") {
                        RemoteOps.extractOnServer(device, login, d.item, RemoteFtp.parent(d.item.path)); dialog = null; selected.clear()
                    }
                    ChoiceLine("Scarica in Download", "Poi lo apri dal telefono") {
                        RemoteOps.download(device, login, listOf(d.item), downloadsDir()); dialog = null; selected.clear()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text("Annulla") } }
        )
        is RDlg.Conflict -> ConflictDialog(
            d.names, d.canReplace, onDismiss = { dialog = null },
            onReplace = { dialog = null; pasteRemote(d.data, true) },
            onRename = { dialog = null; pasteRemote(d.data, false) })
        RDlg.Sort -> SortDialog(s) { dialog = null }
    }
}

@Composable
private fun RemotePropertiesDialog(device: RemoteDevice, login: RemoteLogin, items: List<RemoteItem>, s: AppSettings, onDismiss: () -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    val totals by produceState<Totals?>(null, items) {
        val walker = RemoteSession(device, login)
        try {
            var size = 0L; var files = 0; var dirs = 0
            val queue = ArrayDeque(items)
            while (queue.isNotEmpty()) {
                val it = queue.removeFirst()
                if (it.isDir) { dirs++; queue.addAll(walker.list(it.path)) } else { files++; size += it.size.coerceAtLeast(0) }
            }
            value = Totals(size, files, dirs)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message
        } finally { walker.close() }
    }
    PropertiesFrame(onDismiss) {
        val one = items.singleOrNull()
        if (one != null) {
            Prop("Nome", one.name)
            Prop("Percorso", "${device.name}: ${RemoteFtp.parent(one.path)}")
            Prop("Tipo", if (one.isDir) "Cartella" else mimeOf(one.name))
            if (one.modified > 0) Prop("Modificato", formatDate(one.modified, LONG_DATE))
        } else Prop("Elementi", "${items.size}")
        val t = totals
        Prop("Dimensione", when {
            t != null -> formatSize(t.bytes, s.binaryUnits)
            error != null -> "Non calcolata: $error"
            else -> "Calcolo…"
        })
        if (t != null && (items.size > 1 || items[0].isDir)) Prop("Contenuto", t.content(items.count { it.isDir }))
    }
}
