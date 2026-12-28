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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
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
import com.marco90.mlfilemanager.data.freeName
import com.marco90.mlfilemanager.data.invalidName
import com.marco90.mlfilemanager.data.kindOf
import com.marco90.mlfilemanager.data.mimeOf
import com.marco90.mlfilemanager.data.openExternal
import com.marco90.mlfilemanager.data.sortItems
import com.marco90.mlfilemanager.net.DeviceStore
import com.marco90.mlfilemanager.net.RemoteClip
import com.marco90.mlfilemanager.net.RemoteClipData
import com.marco90.mlfilemanager.net.RemoteDevice
import com.marco90.mlfilemanager.net.RemoteFtp
import com.marco90.mlfilemanager.net.RemoteItem
import com.marco90.mlfilemanager.net.RemoteLogin
import com.marco90.mlfilemanager.net.RemoteOps
import com.marco90.mlfilemanager.net.RemoteSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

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
}

private fun RemoteItem.asFileItem() = FileItem(File(path), name, isDir, size, modified, 0)

private fun editDir(cache: File): File {
    val root = File(cache, "remote_edit").apply { deleteRecursively() }
    return File(root, "${System.currentTimeMillis()}").apply { mkdirs() }
}

private fun downloads() = File(ROOT, Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RemoteScreen(nav: Nav, device: RemoteDevice, path: String) {
    val ctx = LocalContext.current
    val s = AppSettings.get(ctx)
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val login = remember { DeviceStore.login(ctx, device) }
    if (login == null) {
        LoginDialog(device, onDismiss = { nav.pop() }) { nav.replace(Screen.Remote(device, path)) }
        return
    }
    val session = remember { RemoteCache.session(device, login) }

    var items by remember { mutableStateOf(RemoteCache.listings[path]) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val changed by RemoteOps.changed.collectAsStateWithLifecycle()

    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var typeFilter by rememberSaveable { mutableIntStateOf(0) }
    var sizeFilter by rememberSaveable { mutableIntStateOf(0) }
    var dateFilter by rememberSaveable { mutableIntStateOf(0) }
    val filtering = typeFilter + sizeFilter + dateFilter > 0
    var results by remember { mutableStateOf<List<RemoteItem>>(emptyList()) }
    var walking by remember { mutableStateOf(false) }

    val selected = remember { mutableStateListOf<String>() }
    val selectedSet by remember { derivedStateOf { selected.toHashSet() } }
    var anchor by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<RDlg?>(null) }
    var menu by remember { mutableStateOf(false) }
    var fabMenu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    fun closeSearch() { searching = false; query = ""; typeFilter = 0; sizeFilter = 0; dateFilter = 0; selected.clear() }

    LaunchedEffect(reload, changed) {
        loading = true; error = null
        try {
            val l = session.list(path)
            RemoteCache.listings[path] = l
            items = l
            selected.retainAll((l + results).map { it.path }.toSet())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Errore di collegamento"
        }
        loading = false
    }

    // Ricerca: scorre le cartelle del server una alla volta, con una connessione a parte
    LaunchedEffect(searching, query, typeFilter, sizeFilter, dateFilter, s.showHidden, reload, changed) {
        results = emptyList(); walking = false
        val q = query.trim()
        if (!searching || (q.isEmpty() && !filtering)) return@LaunchedEffect
        walking = true
        delay(400)
        val match = searchFilter(typeFilter, sizeFilter, dateFilter)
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
    val selItems = list.filter { it.path in selectedSet }
    val selecting = selected.isNotEmpty()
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
        invalidName(name) ?: if (all.any { it.name == name }) "Esiste già un elemento con questo nome" else null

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
        if (same && data.items.any { it.isDir && (path == it.path || path.startsWith(it.path + "/")) }) {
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
            Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                when {
                    selecting -> {
                        IconButton(onClick = { selected.clear() }) { Icon(Icons.Outlined.Close, "Annulla selezione") }
                        Text("${selected.size} selezionati", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        IconButton(onClick = {
                            if (selected.size == list.size) selected.clear() else { selected.clear(); selected.addAll(list.map { it.path }) }
                        }) { Icon(Icons.Outlined.SelectAll, "Seleziona tutto") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "Altre opzioni") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                MenuItem("Scarica in Download", Icons.Outlined.Download) {
                                    menu = false; RemoteOps.download(device, login, selItems, downloads()); selected.clear()
                                }
                                MenuItem(if (selItems.any { it.isDir }) "Condividi (cartelle in ZIP)" else "Condividi", Icons.Outlined.Share) {
                                    menu = false; RemoteOps.fetchFor(device, login, selItems) { FileOps.share(ctx, it) }; selected.clear()
                                }
                                val one = selItems.singleOrNull()
                                if (one != null && !one.isDir) MenuItem("Apri con", Icons.Outlined.OpenInNew) {
                                    menu = false
                                    RemoteOps.fetchFor(device, login, listOf(one)) { files -> files.firstOrNull()?.let { openExternal(ctx, it) } }
                                    selected.clear()
                                }
                                if (one != null && !one.isDir && kindOf(one.name) == Kind.ARCHIVE) MenuItem("Estrai", Icons.Outlined.Unarchive) {
                                    menu = false; dialog = RDlg.Archive(one)
                                }
                                MenuItem("Proprietà", Icons.Outlined.Info) { menu = false; dialog = RDlg.Props(selItems) }
                            }
                        }
                    }
                    searching -> {
                        IconButton(onClick = { closeSearch() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro") }
                        val focus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
                        TextField(
                            value = query, onValueChange = { query = it; selected.clear() },
                            placeholder = { Text("Cerca in ${if (path == "/") device.name else path.substringAfterLast('/')}") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = cs.surfaceContainerHigh, unfocusedContainerColor = cs.surfaceContainerHigh,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                            ),
                            shape = RoundedCornerShape(26.dp),
                            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Cancella") } },
                            modifier = Modifier.weight(1f).padding(end = 8.dp).focusRequester(focus)
                        )
                    }
                    else -> {
                        IconButton(onClick = { nav.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro") }
                        Column(Modifier.weight(1f)) {
                            Text(if (path == "/") device.name else path.substringAfterLast('/'), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${device.name} · ${if (device.fmPlus) "File Manager+" else "MLFileManager"}",
                                style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { searching = true }) { Icon(Icons.Outlined.Search, "Cerca") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "Altre opzioni") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                MenuItem("Nuova cartella", Icons.Outlined.CreateNewFolder) { menu = false; dialog = RDlg.NewFolder }
                                MenuItem("Nuovo file", Icons.Outlined.NoteAdd) { menu = false; dialog = RDlg.NewFile }
                                MenuItem("Ricarica", Icons.Outlined.Refresh) { menu = false; reload++ }
                                MenuItem(if (s.showHidden) "Nascondi file nascosti" else "Mostra file nascosti", Icons.Outlined.Visibility) {
                                    menu = false; s.showHidden = !s.showHidden
                                }
                                MenuItem("Dimentica la password", Icons.Outlined.Close) { menu = false; DeviceStore.forget(ctx, device); nav.home() }
                            }
                        }
                    }
                }
            }

            // ---------- Percorso ----------
            if (!searching) Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(Int.MAX_VALUE)).padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    Modifier.size(32.dp).clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainer)
                        .clickable { if (path != "/") nav.push(Screen.Remote(device, "/")) },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Outlined.Home, "Radice", tint = cs.primary, modifier = Modifier.size(18.dp)) }
                var acc = ""
                val segs = path.split('/').filter { it.isNotEmpty() }
                segs.forEachIndexed { i, seg ->
                    acc += "/$seg"
                    val target = acc
                    val last = i == segs.lastIndex
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    Box(
                        Modifier.height(32.dp).clip(RoundedCornerShape(16.dp))
                            .background(if (last) cs.primaryContainer else cs.surfaceContainer)
                            .clickable { if (!last) nav.push(Screen.Remote(device, target)) }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) { Text(seg, style = MaterialTheme.typography.labelLarge, color = if (last) cs.onPrimaryContainer else cs.onSurfaceVariant) }
                }
            }

            // ---------- Filtri di ricerca / ordinamento ----------
            if (searching) Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterMenu("Tipo", SEARCH_TYPES.map { it.first }, typeFilter) { typeFilter = it; selected.clear() }
                FilterMenu("Dimensione", SEARCH_SIZES.map { it.first }, sizeFilter) { sizeFilter = it; selected.clear() }
                FilterMenu("Data", SEARCH_DATES.map { it.first }, dateFilter) { dateFilter = it; selected.clear() }
            }
            if (searching && walking) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            if (!selecting) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { dialog = RDlg.Sort }) {
                    Icon(Icons.AutoMirrored.Outlined.Sort, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    val label = when (s.sortBy) { "date" -> "Data"; "size" -> "Dimensione"; "type" -> "Tipo"; else -> "Nome" }
                    Text("Ordina: $label ${if (s.sortDesc) "↓" else "↑"}")
                }
            }

            // ---------- Elenco ----------
            when {
                !searching && error != null -> Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(error ?: "", color = cs.error, style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { reload++ }) { Text("Riprova") }
                }
                !searching && items == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                list.isEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        when {
                            searching && query.isBlank() && !filtering -> "Scrivi o scegli un filtro"
                            searching && walking -> "Sto cercando…"
                            searching -> "Nessun risultato"
                            else -> "Cartella vuota"
                        },
                        color = cs.onSurfaceVariant
                    )
                }
                else -> LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 200.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(list, key = { _, it -> it.path }) { i, item ->
                        val sel = item.path in selectedSet
                        val kindSub = if (item.isDir) "Cartella" else formatSize(item.size, s.binaryUnits)
                        FileRow(
                            item.asFileItem(), sel, false, s.dateFormat, s.binaryUnits,
                            subtitle = if (searching) "$kindSub · ${RemoteFtp.parent(item.path)}" else kindSub,
                            trailing = {
                                if (item.modified > 0) Text(formatDate(item.modified, s.dateFormat), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            },
                            modifier = Modifier.clip(groupShape(i, list.size)).background(if (sel) cs.primaryContainer else cs.surfaceContainer)
                                .combinedClickable(
                                    onClick = {
                                        when {
                                            selecting -> if (sel) selected.remove(item.path) else { selected.add(item.path); anchor = item.path }
                                            else -> open(item)
                                        }
                                    },
                                    onLongClick = {
                                        val from = anchor?.takeIf { it in selectedSet }?.let { a -> list.indexOfFirst { it.path == a } } ?: -1
                                        when {
                                            // Selezione a intervallo: dal primo selezionato fino a questo
                                            selecting && !sel && from >= 0 -> {
                                                val range = if (from <= i) from..i else i..from
                                                selected.addAll(range.map { k -> list[k].path }.filter { it !in selectedSet })
                                                anchor = item.path
                                            }
                                            sel -> selected.remove(item.path)
                                            else -> { selected.add(item.path); anchor = item.path }
                                        }
                                    }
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
                        "${countLabel(remoteClip.items.size)} da ${if (remoteClip.cut) "spostare" else "copiare"}",
                        "Scegli la cartella e incolla",
                        onCancel = { RemoteClip.value = null },
                        onPaste = { pasteRemote(remoteClip, null) })
                    clip != null -> PasteBar(
                        "${countLabel(clip.files.size)} da ${if (clip.cut) "spostare" else "inviare"}", "su ${device.name}",
                        onCancel = { FileOps.clipboard = null },
                        onPaste = {
                            RemoteOps.upload(device, login, clip.files, path, deleteAfter = clip.cut)
                            FileOps.clipboard = null
                        })
                }
            }
        }
        if (!selecting && !searching && clip == null && remoteClip == null) {
            Box(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(16.dp)) {
                FloatingActionButton(onClick = { fabMenu = true }, containerColor = cs.primaryContainer) { Icon(Icons.Outlined.Add, "Nuovo") }
                DropdownMenu(expanded = fabMenu, onDismissRequest = { fabMenu = false }) {
                    MenuItem("Cartella", Icons.Outlined.CreateNewFolder) { fabMenu = false; dialog = RDlg.NewFolder }
                    MenuItem("File", Icons.Outlined.NoteAdd) { fabMenu = false; dialog = RDlg.NewFile }
                }
            }
        }
    }

    // ---------- Finestre ----------
    when (val d = dialog) {
        null -> {}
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
                    if (session.list(path).any { it.name == n }) { FileOps.post("Esiste già un elemento con questo nome"); return@newFile }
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
                invalidName(n) ?: if (parent == path && all.any { it.name == n }) "Esiste già un elemento con questo nome" else {
                    dialog = null; selected.clear()
                    act {
                        if (session.list(parent).any { it.name == n }) FileOps.post("Esiste già un elemento con questo nome")
                        else session.rename(d.item.path, RemoteFtp.join(parent, n))
                    }
                    null
                }
            }
        }
        is RDlg.Delete -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Elimina") },
            text = {
                Text("Eliminare ${if (d.items.size == 1) "«${d.items[0].name}»" else "${d.items.size} elementi"} da ${device.name}? Non si potrà recuperare.")
            },
            confirmButton = {
                TextButton(onClick = {
                    dialog = null; selected.clear()
                    act {
                        session.delete(d.items)
                        FileOps.post(if (d.items.size == 1) "Eliminato «${d.items[0].name}»" else "Eliminati ${d.items.size} elementi")
                    }
                }) { Text("Elimina", color = cs.error) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Annulla") } }
        )
        is RDlg.Props -> RemotePropertiesDialog(device, login, d.items, s) { dialog = null }
        is RDlg.Zip -> {
            val base = if (d.items.size == 1) d.items[0].name.substringBeforeLast('.', d.items[0].name)
            else path.substringAfterLast('/').ifEmpty { "archivio" }
            ZipDialog("$base.zip", onDismiss = { dialog = null }) { n, level, password, compatible ->
                val name = if (n.endsWith(".zip", true)) n else "$n.zip"
                nameError(name) ?: run {
                    RemoteOps.zip(device, login, d.items, path, name, level, password, compatible)
                    dialog = null; selected.clear(); null
                }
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
                        RemoteOps.download(device, login, listOf(d.item), downloads()); dialog = null; selected.clear()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text("Annulla") } }
        )
        is RDlg.Conflict -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(if (d.names.size == 1) "File già presente" else "${d.names.size} elementi già presenti") },
            text = {
                Text(
                    "Nella cartella esiste già ${d.names.take(3).joinToString { "«$it»" }}${if (d.names.size > 3) "…" else ""}. Cosa vuoi fare?"
                )
            },
            confirmButton = {
                Row {
                    if (d.canReplace) TextButton(onClick = { dialog = null; pasteRemote(d.data, true) }) { Text("Sostituisci") }
                    TextButton(onClick = { dialog = null; pasteRemote(d.data, false) }) { Text("Rinomina") }
                }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Annulla") } },
        )
        RDlg.Sort -> SortDialog(s) { dialog = null }
    }
}

@Composable
private fun RemotePropertiesDialog(device: RemoteDevice, login: RemoteLogin, items: List<RemoteItem>, s: AppSettings, onDismiss: () -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    val totals by produceState<Triple<Long, Int, Int>?>(null, items) {
        val walker = RemoteSession(device, login)
        try {
            var size = 0L; var files = 0; var dirs = 0
            val queue = ArrayDeque(items)
            while (queue.isNotEmpty()) {
                val it = queue.removeFirst()
                if (it.isDir) { dirs++; queue.addAll(walker.list(it.path)) } else { files++; size += it.size.coerceAtLeast(0) }
            }
            value = Triple(size, files, dirs)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message
        } finally { walker.close() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Proprietà") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                @Composable
                fun prop(label: String, value: String) = Column {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
                val one = items.singleOrNull()
                if (one != null) {
                    prop("Nome", one.name)
                    prop("Percorso", "${device.name}: ${RemoteFtp.parent(one.path)}")
                    prop("Tipo", if (one.isDir) "Cartella" else mimeOf(one.name))
                    if (one.modified > 0) prop("Modificato", formatDate(one.modified, "d MMMM yyyy, HH:mm"))
                } else prop("Elementi", "${items.size}")
                val t = totals
                prop("Dimensione", when {
                    t != null -> formatSize(t.first, s.binaryUnits)
                    error != null -> "Non calcolata: $error"
                    else -> "Calcolo…"
                })
                if (t != null && (items.size > 1 || items[0].isDir)) prop("Contenuto", "${t.second} file, ${(t.third - items.count { it.isDir }).coerceAtLeast(0)} cartelle")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Chiudi") } }
    )
}
