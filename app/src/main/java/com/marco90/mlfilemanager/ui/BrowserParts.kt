package com.marco90.mlfilemanager.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import com.marco90.mlfilemanager.data.Kind
import com.marco90.mlfilemanager.data.kindOf

/*
 * Pezzi in comune tra chi sfoglia la memoria del telefono (BrowserScreen), i server (RemoteScreen),
 * gli archivi e il cestino.
 */

/** Elementi selezionati (per percorso). */
@Stable
class Selection {
    private val paths = mutableStateListOf<String>()
    /** Copia in un HashSet: "è selezionato?" è istantaneo anche con migliaia di file. */
    private val set by derivedStateOf { paths.toHashSet() }
    /** Ultimo elemento selezionato: tenendo premuto un altro si seleziona tutto quello che sta in mezzo. */
    private var anchor: String? = null

    val size: Int get() = paths.size
    val active: Boolean get() = paths.isNotEmpty()
    fun toList(): List<String> = paths.toList()
    operator fun contains(path: String) = path in set

    fun clear() = paths.clear()
    fun retain(existing: Set<String>) { paths.retainAll(existing) }

    fun toggle(path: String) {
        if (path in set) paths.remove(path) else { paths.add(path); anchor = path }
    }

    /** Seleziona tutto; se è già tutto selezionato, niente. */
    fun toggleAll(all: List<String>) {
        val full = paths.size == all.size
        paths.clear()
        if (!full) paths.addAll(all)
    }

    /** Pressione lunga sull'elemento [index] di [all]: dal precedente fino a questo, o solo questo. */
    fun extendTo(index: Int, all: List<String>) {
        val path = all[index]
        val from = anchor?.takeIf { it in set }?.let { all.indexOf(it) } ?: -1
        if (path in set || from < 0) { toggle(path); return }
        val range = if (from <= index) from..index else index..from
        paths.addAll(range.map { all[it] }.filter { it !in set })
        anchor = path
    }
}

@Composable
fun rememberSelection(): Selection = remember { Selection() }

private val SEARCH_TYPES = listOf(
    "Tutti" to null, "Cartelle" to Kind.FOLDER, "Immagini" to Kind.IMAGE, "Video" to Kind.VIDEO, "Audio" to Kind.AUDIO,
    "Documenti" to Kind.DOCUMENT, "Testo" to Kind.TEXT, "Archivi" to Kind.ARCHIVE, "APK" to Kind.APK
)
private val SEARCH_SIZES = listOf("Qualsiasi" to 0L, "Oltre 1 MB" to 1_000_000L, "Oltre 10 MB" to 10_000_000L, "Oltre 100 MB" to 100_000_000L, "Oltre 1 GB" to 1_000_000_000L)
/** Giorni indietro (0 = da sempre). */
private val SEARCH_DATES = listOf("Sempre" to 0, "Ultime 24 ore" to 1, "Ultimi 7 giorni" to 7, "Ultimi 30 giorni" to 30, "Ultimo anno" to 365)

/** Filtri della ricerca: posizione scelta in ciascun menu (0 = nessun filtro). */
@Stable
class SearchFilters(type: Int = 0, size: Int = 0, date: Int = 0) {
    var type by mutableIntStateOf(type)
    var size by mutableIntStateOf(size)
    var date by mutableIntStateOf(date)
    val active: Boolean get() = type + size + date > 0

    fun clear() { type = 0; size = 0; date = 0 }

    /** Il controllo da fare su ogni file, con i filtri di adesso. */
    fun matcher(): (name: String, isDir: Boolean, size: () -> Long, modified: () -> Long) -> Boolean {
        val kind = SEARCH_TYPES[type].second
        val min = SEARCH_SIZES[size].second
        val since = SEARCH_DATES[date].second.let { if (it == 0) 0L else System.currentTimeMillis() - it * 86_400_000L }
        return { name, isDir, length, modified ->
            (kind == null || (if (isDir) kind == Kind.FOLDER else kindOf(name) == kind)) &&
                (min == 0L || (!isDir && length() > min)) &&
                (since == 0L || modified() >= since)
        }
    }

    companion object {
        val Saver = listSaver<SearchFilters, Int>({ listOf(it.type, it.size, it.date) }, { SearchFilters(it[0], it[1], it[2]) })
    }
}

@Composable
fun rememberSearchFilters(): SearchFilters = rememberSaveable(saver = SearchFilters.Saver) { SearchFilters() }

/** I menu Tipo, Dimensione e Data. */
@Composable
fun SearchFilterRow(filters: SearchFilters, onChange: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterMenu("Tipo", SEARCH_TYPES.map { it.first }, filters.type) { filters.type = it; onChange() }
        FilterMenu("Dimensione", SEARCH_SIZES.map { it.first }, filters.size) { filters.size = it; onChange() }
        FilterMenu("Data", SEARCH_DATES.map { it.first }, filters.date) { filters.date = it; onChange() }
    }
}

@Composable
private fun FilterMenu(title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(selected = selected > 0, onClick = { open = true }, label = { Text(if (selected > 0) options[selected] else title) })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEachIndexed { i, o -> DropdownMenuItem(text = { Text(o) }, onClick = { open = false; onSelect(i) }) }
        }
    }
}

/** Campo di ricerca nella barra in alto; apre la tastiera se è vuoto. */
@Composable
fun SearchField(query: String, placeholder: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
    TextField(
        value = query, onValueChange = onChange,
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = cs.surfaceContainerHigh, unfocusedContainerColor = cs.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
        ),
        shape = RoundedCornerShape(26.dp),
        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Outlined.Close, "Cancella") } },
        modifier = modifier.padding(end = 8.dp).focusRequester(focus)
    )
}

/** «Ordina: Nome ↑», a destra sopra l'elenco. */
@Composable
fun SortButton(sortBy: String, desc: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onClick) {
            Icon(Icons.AutoMirrored.Outlined.Sort, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text("Ordina: ${SORT_LABELS[sortBy] ?: "Nome"} ${if (desc) "↓" else "↑"}")
        }
    }
}

/** Voci di un menu a tendina: ogni voce lo chiude prima di fare il suo lavoro. */
class MenuScope(private val close: () -> Unit) {
    @Composable
    fun Item(text: String, icon: ImageVector, onClick: () -> Unit) =
        DropdownMenuItem(text = { Text(text) }, leadingIcon = { Icon(icon, null) }, onClick = { close(); onClick() })
}

/** I tre puntini con il loro menu. */
@Composable
fun OverflowMenu(content: @Composable MenuScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Outlined.MoreVert, "Altre opzioni") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) { MenuScope { open = false }.content() }
    }
}

/** Il tasto + con «Cartella» e «File». */
@Composable
fun NewItemButton(modifier: Modifier, onFolder: () -> Unit, onFile: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier.navigationBarsPadding().padding(16.dp)) {
        FloatingActionButton(onClick = { open = true }, containerColor = MaterialTheme.colorScheme.primaryContainer) { Icon(Icons.Outlined.Add, "Nuovo") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MenuScope { open = false }.run {
                Item("Cartella", Icons.Outlined.CreateNewFolder, onFolder)
                Item("File", Icons.Outlined.NoteAdd, onFile)
            }
        }
    }
}

/** Casetta all'inizio del percorso. */
@Composable
fun HomeCrumb(description: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.size(32.dp).clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainer).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(Icons.Outlined.Home, description, tint = cs.primary, modifier = Modifier.size(18.dp)) }
}

/** Una cartella del percorso, con la freccia davanti; l'ultima è quella aperta. */
@Composable
fun Crumb(name: String, last: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
    Box(
        Modifier.height(32.dp).clip(RoundedCornerShape(16.dp))
            .background(if (last) cs.primaryContainer else cs.surfaceContainer)
            .clickable(enabled = !last, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(name, style = MaterialTheme.typography.labelLarge, color = if (last) cs.onPrimaryContainer else cs.onSurfaceVariant, maxLines = 1)
    }
}

/** Cosa fare se nella cartella ci sono già elementi con gli stessi nomi. */
@Composable
fun ConflictDialog(names: List<String>, canReplace: Boolean, onDismiss: () -> Unit, onReplace: () -> Unit, onRename: () -> Unit) {
    val shown = names.take(3).joinToString { "«$it»" } + if (names.size > 3) "…" else ""
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (names.size == 1) "File già presente" else "${names.size} elementi già presenti") },
        text = {
            Text(
                if (names.size == 1) "Nella cartella esiste già $shown. Cosa vuoi fare?"
                else "Nella cartella esistono già ${names.size} elementi con lo stesso nome ($shown). Cosa vuoi fare?"
            )
        },
        confirmButton = {
            Row {
                if (canReplace) TextButton(onClick = onReplace) { Text("Sostituisci") }
                TextButton(onClick = onRename) { Text("Rinomina") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
}

/** Nome proposto per lo ZIP di [names]: quello dell'unico elemento, o della cartella aperta. */
fun zipName(names: List<String>, folder: String): String =
    (names.singleOrNull()?.let { it.substringBeforeLast('.', it) } ?: folder.ifEmpty { "archivio" }) + ".zip"

fun withZipExtension(name: String) = if (name.endsWith(".zip", true)) name else "$name.zip"
