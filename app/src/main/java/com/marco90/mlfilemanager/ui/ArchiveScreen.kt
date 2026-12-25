package com.marco90.mlfilemanager.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.ensureActive
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.data.ArcEntry
import com.marco90.mlfilemanager.data.Archives
import com.marco90.mlfilemanager.data.FileItem
import com.marco90.mlfilemanager.data.FileOps
import com.marco90.mlfilemanager.data.Prompts
import com.marco90.mlfilemanager.data.ROOT
import com.marco90.mlfilemanager.data.Volumes
import com.marco90.mlfilemanager.data.displayName
import com.marco90.mlfilemanager.data.formatSize
import com.marco90.mlfilemanager.data.kindOf
import com.marco90.mlfilemanager.data.uniqueFile
import java.io.File

private class Row_(val path: String, val name: String, val isDir: Boolean, val size: Long, val entry: ArcEntry?)

/** Il contenuto di una cartella dell'archivio (anche quelle non elencate come voci a sé). */
private fun children(entries: List<ArcEntry>, folder: String): List<Row_> {
    val prefix = if (folder.isEmpty()) "" else "$folder/"
    val found = LinkedHashMap<String, Row_>()
    val sizes = HashMap<String, Long>()
    for (e in entries) {
        if (!e.path.startsWith(prefix) || e.path == folder) continue
        val rest = e.path.removePrefix(prefix)
        val name = rest.substringBefore('/')
        val path = prefix + name
        val dir = e.isDir || '/' in rest
        sizes[path] = (sizes[path] ?: 0) + e.size
        if (path !in found || !dir) found[path] = Row_(path, name, dir, 0, if (dir) null else e)
    }
    return found.values.map { Row_(it.path, it.name, it.isDir, sizes[it.path] ?: 0, it.entry) }
        .sortedWith(compareBy<Row_> { !it.isDir }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
}

/** Un archivio sfogliato come una cartella. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ArchiveScreen(nav: Nav, path: String) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val s = AppSettings.get(ctx)
    val file = remember(path) { File(path) }
    // Un archivio aperto da un'altra app è una copia temporanea: non si modifica
    val temporary = remember(path) { path.startsWith(ctx.cacheDir.path) || path.startsWith(ctx.externalCacheDir?.path ?: ctx.cacheDir.path) }
    val editable = !temporary && Archives.isZip(file) && file.canWrite()

    var reload by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<ArcEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var folder by rememberSaveable(path) { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>() }
    var extracting by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var replacing by remember { mutableStateOf<List<File>?>(null) }
    var removing by remember { mutableStateOf(false) }

    LaunchedEffect(path, reload) {
        error = null
        try { entries = Archives.list(ctx, file) }
        catch (e: kotlinx.coroutines.CancellationException) {
            ensureActive() // si sta uscendo dalla schermata: niente altro da fare
            nav.pop()        // password annullata
        }
        catch (e: Exception) { error = e.message ?: "Impossibile aprire l'archivio" }
    }
    val rows = remember(entries, folder) { children(entries.orEmpty(), folder) }

    fun up() { folder = folder.substringBeforeLast('/', ""); selected.clear() }
    BackHandler(enabled = selected.isNotEmpty() || folder.isNotEmpty()) { if (selected.isNotEmpty()) selected.clear() else up() }

    fun extractTo(dest: File) {
        Archives.extract(ctx, file, dest, selected.toList(), folder)
        selected.clear()
        extracting = false
        picking = false
    }

    fun add(sources: List<File>) {
        val names = rows.map { it.name }.toSet()
        if (sources.any { it.name in names }) replacing = sources
        else Archives.add(ctx, file, folder, sources) { reload++ }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (selected.isNotEmpty()) selected.clear() else if (folder.isNotEmpty()) up() else nav.pop() }) {
                    Icon(if (selected.isEmpty()) Icons.AutoMirrored.Filled.ArrowBack else Icons.Outlined.Close, "Indietro")
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        if (selected.isEmpty()) file.name else "${selected.size} selezionati",
                        style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    if (folder.isNotEmpty()) Text("/$folder", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (selected.isNotEmpty()) IconButton(onClick = { selected.clear(); selected.addAll(rows.map { it.path }) }) { Icon(Icons.Outlined.SelectAll, "Seleziona tutto") }
            }
            val message = error
            when {
                message != null -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) { Text(message, color = cs.error) }
                entries == null -> Loading()
                rows.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Vuoto", color = cs.onSurfaceVariant) }
                else -> LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 110.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize().navigationBarsPadding()
                ) {
                    itemsIndexed(rows, key = { _, r -> r.path }) { i, r ->
                        val sel = r.path in selected
                        fun toggle() { if (sel) selected.remove(r.path) else selected.add(r.path) }
                        val kind = kindOf(r.name)
                        Row(
                            Modifier.fillMaxWidth().clip(groupShape(i, rows.size)).background(if (sel) cs.primaryContainer else cs.surfaceContainer)
                                .combinedClickable(
                                    onClick = {
                                        when {
                                            selected.isNotEmpty() -> toggle()
                                            r.isDir -> folder = r.path
                                            r.entry != null -> Archives.openEntry(ctx, file, r.entry) { out -> openItem(ctx, nav, FileItem(out), listOf(FileItem(out))) }
                                        }
                                    },
                                    onLongClick = { toggle() }
                                )
                                .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            when {
                                sel -> SelectedMark()
                                r.isDir -> ToneIcon(com.marco90.mlfilemanager.data.Kind.FOLDER.icon(), Tones.indigo)
                                else -> ToneIcon(kind.icon(), kind.tone())
                            }
                            Column(Modifier.weight(1f)) {
                                Text(r.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(formatSize(r.size, s.binaryUnits), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                            if (r.entry?.encrypted == true) Icon(Icons.Outlined.Lock, "Protetto", tint = cs.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        if (entries != null) Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.End
        ) {
            val clip = FileOps.clipboard
            if (editable && selected.isEmpty()) FloatingActionButton(onClick = { adding = true }, containerColor = cs.primaryContainer) {
                Icon(Icons.Outlined.Add, "Aggiungi file")
            }
            when {
                selected.isNotEmpty() -> SelectionActionBar(
                    listOfNotNull(
                        BarItem("Estrai", Icons.Outlined.Unarchive) { extracting = true },
                        if (editable) BarItem("Togli dallo ZIP", Icons.Outlined.Delete) { removing = true } else null,
                    )
                )
                editable && clip != null -> PasteBar(
                    "${countLabel(clip.files.size)} da aggiungere", "Nella cartella aperta dello ZIP",
                    onCancel = { FileOps.clipboard = null },
                    onPaste = { add(clip.files); FileOps.clipboard = null }
                )
                else -> SelectionActionBar(listOf(BarItem("Estrai tutto", Icons.Outlined.Unarchive) { extracting = true }))
            }
        }
    }

    if (extracting) {
        val parent = if (temporary) File(ROOT, "Download") else file.parentFile ?: ROOT
        AlertDialog(
            onDismissRequest = { extracting = false },
            title = { Text(if (selected.isEmpty()) "Estrai tutto" else "Estrai ${countLabel(selected.size)}") },
            text = {
                Column {
                    ChoiceLine("Estrai qui", displayName(parent)) { extractTo(parent) }
                    ChoiceLine("Estrai in «${Archives.baseName(file)}»", "In una nuova cartella") { extractTo(uniqueFile(parent, Archives.baseName(file))) }
                    ChoiceLine("Scegli la cartella…", "Anche su micro SD o USB") { extracting = false; picking = true }
                }
            },
            confirmButton = { TextButton(onClick = { extracting = false }) { Text("Annulla") } }
        )
    }
    if (picking) FolderPicker(onDismiss = { picking = false }) { extractTo(it) }
    if (adding) FilePicker(onDismiss = { adding = false }) { adding = false; add(it) }
    replacing?.let { sources ->
        AlertDialog(
            onDismissRequest = { replacing = null },
            title = { Text("Già presenti nello ZIP") },
            text = { Text("Alcuni nomi esistono già in questa cartella. Sostituire i file?") },
            confirmButton = { TextButton(onClick = { replacing = null; Archives.add(ctx, file, folder, sources) { reload++ } }) { Text("Sostituisci") } },
            dismissButton = { TextButton(onClick = { replacing = null }) { Text("Annulla") } }
        )
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("Togliere ${countLabel(selected.size)}?") },
        text = { Text("Vengono cancellati dallo ZIP e non vanno nel cestino.") },
        confirmButton = {
            TextButton(onClick = {
                removing = false
                Archives.remove(ctx, file, selected.toList()) { reload++ }
                selected.clear()
            }) { Text("Togli") }
        },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("Annulla") } }
    )
}

/** Scelta di uno o più file e cartelle da aggiungere. */
@Composable
private fun FilePicker(onDismiss: () -> Unit, onPick: (List<File>) -> Unit) {
    var dir by remember { mutableStateOf<File?>(ROOT) }
    val chosen = remember { mutableStateListOf<File>() }
    val current = dir
    val list = remember(current) {
        current?.listFiles()?.filter { !it.name.startsWith(".") }?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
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
                list.forEach { f ->
                    Row(Modifier.fillMaxWidth().clickable { if (f.isDirectory) dir = f else if (!chosen.remove(f)) chosen.add(f) }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = f in chosen, onCheckedChange = { if (it) chosen.add(f) else chosen.remove(f) }, enabled = current != null)
                        Text(displayName(f) + if (f.isDirectory) "/" else "", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = chosen.isNotEmpty(), onClick = { onPick(chosen.toList()) }) { Text("Aggiungi (${chosen.size})") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } }
    )
}

/** Le domande delle operazioni in corso: file già presente, password. */
@Composable
fun PromptDialogs() {
    val request by Prompts.current.collectAsStateWithLifecycle()
    when (val r = request) {
        null -> {}
        is Prompts.Request.Conflict -> {
            var forAll by remember(r) { mutableStateOf(false) }
            fun answer(c: Prompts.Choice) { r.answer.complete(c to forAll) }
            AlertDialog(
                onDismissRequest = { r.answer.complete(null) },
                title = { Text("File già presente") },
                text = {
                    Column {
                        Text("«${r.name}» esiste già.")
                        ChoiceLine("Sostituisci", "Il vecchio file viene cancellato") { answer(Prompts.Choice.REPLACE) }
                        ChoiceLine("Salta", "Resta il file che c'è") { answer(Prompts.Choice.SKIP) }
                        ChoiceLine("Tieni entrambi", "Il nuovo prende un numero nel nome") { answer(Prompts.Choice.BOTH) }
                        Row(Modifier.fillMaxWidth().clickable { forAll = !forAll }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = forAll, onCheckedChange = { forAll = it })
                            Text("Fai lo stesso per tutti")
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { r.answer.complete(null) }) { Text("Annulla tutto") } }
            )
        }
        is Prompts.Request.Password -> {
            var text by remember(r) { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { r.answer.complete(null) },
                title = { Text("Archivio protetto") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(r.archive, style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation())
                        if (r.wrong) Text("Password errata", color = MaterialTheme.colorScheme.error)
                    }
                },
                confirmButton = { TextButton(enabled = text.isNotEmpty(), onClick = { r.answer.complete(text) }) { Text("OK") } },
                dismissButton = { TextButton(onClick = { r.answer.complete(null) }) { Text("Annulla") } }
            )
        }
    }
}
