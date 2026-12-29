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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.data.Archives
import com.marco90.mlfilemanager.data.Cat
import com.marco90.mlfilemanager.data.Clipboard
import com.marco90.mlfilemanager.data.FileItem
import com.marco90.mlfilemanager.data.FileOps
import com.marco90.mlfilemanager.data.Kind
import com.marco90.mlfilemanager.data.Media
import com.marco90.mlfilemanager.data.NAME_TAKEN
import com.marco90.mlfilemanager.data.OnConflict
import com.marco90.mlfilemanager.data.ROOT
import com.marco90.mlfilemanager.data.StorageInfo
import com.marco90.mlfilemanager.data.Volumes
import com.marco90.mlfilemanager.data.displayName
import com.marco90.mlfilemanager.data.formatDate
import com.marco90.mlfilemanager.data.formatSize
import com.marco90.mlfilemanager.data.invalidName
import com.marco90.mlfilemanager.data.isUnder
import com.marco90.mlfilemanager.data.itemsLabel
import com.marco90.mlfilemanager.data.kindOf
import com.marco90.mlfilemanager.data.listFolder
import com.marco90.mlfilemanager.data.openExternal
import com.marco90.mlfilemanager.data.sortItems
import com.marco90.mlfilemanager.data.uniqueFile
import com.marco90.mlfilemanager.net.RemoteClip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Source {
    data class Folder(val dir: File) : Source
    data class Category(val cat: Cat) : Source
    data class Search(val dir: File) : Source
}

private sealed interface Dlg {
    data object NewFolder : Dlg
    data object NewFile : Dlg
    data class Rename(val item: FileItem) : Dlg
    data class Delete(val items: List<FileItem>) : Dlg
    data class Props(val items: List<FileItem>) : Dlg
    data class Conflict(val dest: File, val names: List<String>) : Dlg
    data class Zip(val items: List<FileItem>) : Dlg
    data class Archive(val item: FileItem) : Dlg
    data class ExtractTo(val item: FileItem) : Dlg
    data object Sort : Dlg
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BrowserScreen(nav: Nav, source: Source) {
    val ctx = LocalContext.current
    val s = AppSettings.get(ctx)
    val cs = MaterialTheme.colorScheme
    val changed by FileOps.changed.collectAsStateWithLifecycle()
    val clip = FileOps.clipboard

    var searching by rememberSaveable { mutableStateOf(source is Source.Search) }
    var query by rememberSaveable { mutableStateOf("") }
    val filters = rememberSearchFilters()
    val selected = rememberSelection()
    var dialog by remember { mutableStateOf<Dlg?>(null) }
    val listState = rememberLazyListState()

    fun closeSearch() { searching = false; query = ""; filters.clear() }

    val dir: File? = when (source) {
        is Source.Folder -> source.dir
        is Source.Search -> source.dir
        else -> null
    }

    val recentDefault = source is Source.Category && source.cat == Cat.RECENT && s.sortBy == "name"
    val sortBy = if (recentDefault) "date" else s.sortBy
    val sortDesc = if (recentDefault) true else s.sortDesc

    val items by produceState<List<FileItem>?>(null, source, changed, s.sortBy, s.sortDesc, s.showHidden, s.foldersFirst, query, searching, filters.type, filters.size, filters.date) {
        val q = query.trim()
        // Ricerca: aspetta che si smetta di scrivere, così non parte una scansione a ogni lettera
        if (searching && q.isNotEmpty()) delay(300)
        value = withContext(Dispatchers.IO) {
            when {
                searching && (q.isNotEmpty() || filters.active) && dir != null -> {
                    val match = filters.matcher()
                    val out = dir.walkTopDown()
                        .onEnter { d -> ensureActive(); d == dir || s.showHidden || !d.name.startsWith(".") }
                        .filter { f -> f != dir && f.name.contains(q, ignoreCase = true) && (s.showHidden || !f.name.startsWith(".")) && match(f.name, f.isDirectory, { f.length() }, { f.lastModified() }) }
                        .take(1000) // si ferma al millesimo risultato invece di scorrere tutta la memoria
                        .map { FileItem(it) }
                        .toList()
                    sortItems(out, s.sortBy, s.sortDesc, s.foldersFirst)
                }
                source is Source.Folder -> listFolder(source.dir, s)
                source is Source.Category -> {
                    val l = Media.list(ctx, source.cat, s.showHidden)
                    val f = if (q.isNotEmpty()) l.filter { it.name.contains(q, true) } else l
                    sortItems(f, sortBy, sortDesc, false)
                }
                else -> emptyList()
            }
        }
    }
    val list = items.orEmpty()
    val selItems = list.filter { it.path in selected }
    val selecting = selected.active

    BackHandler(enabled = selecting) { selected.clear() }
    BackHandler(enabled = !selecting && searching && source !is Source.Search) { closeSearch() }

    val title = when (source) {
        is Source.Folder -> displayName(source.dir)
        is Source.Category -> source.cat.label
        is Source.Search -> "Cerca"
    }

    fun copy(cut: Boolean) {
        FileOps.clipboard = Clipboard(selItems.map { it.file }, cut)
        RemoteClip.value = null
        selected.clear()
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // ---------- Barra in alto ----------
            when {
                selecting -> ScreenBar("${selected.size} selezionati", { selected.clear() }, closing = true) {
                    IconButton(onClick = { selected.toggleAll(list.map { it.path }) }) { Icon(Icons.Outlined.SelectAll, "Seleziona tutto") }
                    OverflowMenu {
                        Item(if (selItems.any { it.isDir }) "Condividi (cartelle in ZIP)" else "Condividi", Icons.Outlined.Share) {
                            FileOps.share(ctx, selItems.map { it.file }); selected.clear()
                        }
                        val one = selItems.singleOrNull()
                        if (one != null && !one.isDir) Item("Apri con", Icons.Outlined.OpenInNew) { openExternal(ctx, one.file); selected.clear() }
                        if (one != null && one.kind == Kind.ARCHIVE) Item("Estrai", Icons.Outlined.Unarchive) { dialog = Dlg.Archive(one) }
                        Item("Proprietà", Icons.Outlined.Info) { dialog = Dlg.Props(selItems) }
                    }
                }
                searching -> Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    BackButton({ if (source is Source.Search) nav.pop() else closeSearch() })
                    SearchField(query, if (dir != null) "Cerca in ${displayName(dir)}" else "Cerca", Modifier.weight(1f)) { query = it }
                }
                else -> ScreenBar(
                    title, { nav.pop() },
                    subtitle = if (source is Source.Category && items != null) "${list.size} file · ${formatSize(list.sumOf { it.size }, s.binaryUnits)}" else null
                ) {
                    IconButton(onClick = { searching = true }) { Icon(Icons.Outlined.Search, "Cerca") }
                    OverflowMenu {
                        if (source is Source.Folder && source.dir.canWrite()) {
                            Item("Nuova cartella", Icons.Outlined.CreateNewFolder) { dialog = Dlg.NewFolder }
                            Item("Nuovo file", Icons.Outlined.NoteAdd) { dialog = Dlg.NewFile }
                        }
                        Item("Analizza", Icons.Outlined.PieChart) { nav.push(Screen.Analysis) }
                        Item("Ricarica", Icons.Outlined.Refresh) { FileOps.notifyChanged() }
                        Item(if (s.showHidden) "Nascondi file nascosti" else "Mostra file nascosti", Icons.Outlined.Visibility) { s.showHidden = !s.showHidden }
                    }
                }
            }

            if (source is Source.Folder && !searching) Breadcrumb(nav, source.dir)
            if (searching && dir != null) SearchFilterRow(filters)
            if (!selecting) SortButton(sortBy, sortDesc) { dialog = Dlg.Sort }

            // ---------- Lista ----------
            when {
                items == null -> Loading()
                list.isEmpty() -> CenterMessage(
                    when {
                        searching && query.isBlank() && !filters.active -> "Scrivi o scegli un filtro"
                        searching -> "Nessun risultato"
                        source is Source.Folder && source.dir.listFiles() == null -> "Cartella non leggibile"
                        else -> "Cartella vuota"
                    }
                )
                else -> LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 140.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(list, key = { _, it -> it.path }) { i, item ->
                        val sel = item.path in selected
                        FileRow(
                            item, sel, s.thumbnails, s.dateFormat, s.binaryUnits,
                            showPath = searching || source is Source.Category,
                            modifier = Modifier.clip(groupShape(i, list.size)).background(if (sel) cs.primaryContainer else cs.surfaceContainer)
                                .combinedClickable(
                                    onClick = { if (selecting) selected.toggle(item.path) else openItem(ctx, nav, item, list) },
                                    onLongClick = { selected.extendTo(i, list.map { it.path }) }
                                )
                        )
                    }
                }
            }
        }

        // ---------- Barre in basso ----------
        val remoteClip = RemoteClip.value
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TransfersCard(s.binaryUnits, onlyActive = true)
            when {
                selecting -> SelectionActionBar(
                    listOf(
                        BarItem("Copia", Icons.Outlined.ContentCopy) { copy(cut = false) },
                        BarItem("Taglia", Icons.Outlined.ContentCut) { copy(cut = true) },
                        BarItem("Rinomina", Icons.Outlined.DriveFileRenameOutline, enabled = selItems.size == 1) { if (selItems.size == 1) dialog = Dlg.Rename(selItems[0]) },
                        BarItem("Comprimi", Icons.Outlined.FolderZip) { dialog = Dlg.Zip(selItems) },
                        BarItem("Elimina", Icons.Outlined.Delete) {
                            if (s.confirmDelete) dialog = Dlg.Delete(selItems)
                            else { FileOps.delete(ctx, selItems.map { it.file }, s.useTrash); selected.clear() }
                        },
                    )
                )
                remoteClip != null && source is Source.Folder -> RemotePasteBar(remoteClip, source.dir)
                clip != null && source is Source.Folder -> PasteBar(
                    "${itemsLabel(clip.files.size)} da ${if (clip.cut) "spostare" else "copiare"}",
                    "Scegli la cartella e incolla",
                    onCancel = { FileOps.clipboard = null },
                    onPaste = {
                        val c = FileOps.conflicts(clip.files, source.dir)
                        if (c.isEmpty()) FileOps.paste(ctx, source.dir) else dialog = Dlg.Conflict(source.dir, c.map { it.name })
                    })
            }
        }
        if (source is Source.Folder && !selecting && clip == null && remoteClip == null && !searching && source.dir.canWrite()) {
            NewItemButton(Modifier.align(Alignment.BottomEnd), onFolder = { dialog = Dlg.NewFolder }, onFile = { dialog = Dlg.NewFile })
        }
    }

    // ---------- Finestre ----------
    when (val d = dialog) {
        null -> {}
        Dlg.NewFolder -> NameDialog("Nuova cartella", "", "Crea", onDismiss = { dialog = null }) { n ->
            FileOps.newFolder(dir ?: ROOT, n).also { if (it == null) dialog = null }
        }
        Dlg.NewFile -> NameDialog("Nuovo file", "nuovo.txt", "Crea", onDismiss = { dialog = null }) { n ->
            FileOps.newFile(dir ?: ROOT, n).also {
                if (it == null) {
                    dialog = null
                    if (kindOf(n) == Kind.TEXT) nav.push(Screen.Text(File(dir ?: ROOT, n).path))
                }
            }
        }
        is Dlg.Rename -> NameDialog("Rinomina", d.item.name, "Rinomina", onDismiss = { dialog = null }) { n ->
            FileOps.rename(d.item.file, n).also { if (it == null) { dialog = null; selected.clear() } }
        }
        is Dlg.Delete -> DeleteDialog(d.items, s.useTrash, onDismiss = { dialog = null }) { trash ->
            FileOps.delete(ctx, d.items.map { it.file }, trash); dialog = null; selected.clear()
        }
        is Dlg.Props -> PropertiesDialog(d.items, s) { dialog = null }
        is Dlg.Conflict -> ConflictDialog(
            d.names, canReplace = true, onDismiss = { dialog = null },
            onReplace = { FileOps.paste(ctx, d.dest, OnConflict.REPLACE); dialog = null },
            onRename = { FileOps.paste(ctx, d.dest, OnConflict.RENAME); dialog = null })
        is Dlg.Zip -> ZipDialog(zipName(d.items.map { it.name }, dir?.name.orEmpty()), onDismiss = { dialog = null }) { n, level, password, compatible ->
            val target = File(dir ?: d.items[0].file.parentFile ?: ROOT, withZipExtension(n))
            invalidName(target.name) ?: if (target.exists()) NAME_TAKEN else {
                FileOps.zip(ctx, d.items.map { it.file }, target, level, password, compatible); dialog = null; selected.clear(); null
            }
        }
        is Dlg.Archive -> ArchiveDialog(d.item,
            onDismiss = { dialog = null },
            onHere = { Archives.extract(ctx, d.item.file, d.item.file.parentFile ?: ROOT); dialog = null; selected.clear() },
            onFolder = {
                val parent = d.item.file.parentFile ?: ROOT
                Archives.extract(ctx, d.item.file, uniqueFile(parent, Archives.baseName(d.item.file))); dialog = null; selected.clear()
            },
            onChoose = { dialog = Dlg.ExtractTo(d.item) },
            onOpenWith = { openExternal(ctx, d.item.file); dialog = null })
        is Dlg.ExtractTo -> FolderPicker(onDismiss = { dialog = null }) { Archives.extract(ctx, d.item.file, it); dialog = null; selected.clear() }
        Dlg.Sort -> SortDialog(s) { dialog = null }
    }
}

@Composable
private fun Breadcrumb(nav: Nav, dir: File) {
    val cs = MaterialTheme.colorScheme
    val volume = remember(dir) { Volumes.of(dir) }
    val root = volume?.dir ?: ROOT
    val chain = ArrayList<File>()
    var f: File? = dir
    val base = if (isUnder(dir, root)) root else File("/")
    while (f != null) {
        chain.add(0, f)
        if (f.absolutePath == base.absolutePath) break
        f = f.parentFile
    }
    val ctx = LocalContext.current
    val percent = remember(dir) {
        if (volume == null || volume.primary) Media.storage(ctx).percent
        else StorageInfo(volume.dir.totalSpace, volume.dir.freeSpace).percent
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState(Int.MAX_VALUE)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            HomeCrumb("Home") { nav.home() }
            chain.forEachIndexed { i, c -> Crumb(displayName(c), i == chain.lastIndex) { nav.openFolder(c) } }
        }
        if (isUnder(dir, root)) {
            Spacer(Modifier.size(8.dp))
            Row(
                Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainer).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Outlined.Storage, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Text("$percent%", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun FileRow(
    item: FileItem, selected: Boolean, thumbnails: Boolean, datePattern: String, binary: Boolean,
    showPath: Boolean = false, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null, subtitle: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        FileThumb(item, thumbnails, selected)
        Column(Modifier.weight(1f)) {
            Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = subtitle ?: if (item.isDir) itemsLabel(item.children) else formatSize(item.size, binary)
            Text(
                if (showPath) "$sub · ${item.file.parent?.removePrefix(ROOT.absolutePath)?.ifEmpty { "/" } ?: ""}" else sub,
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (trailing != null) trailing()
        else Text(formatDate(item.modified, datePattern), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
    }
}
