package com.marco90.mlfilemanager.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import com.marco90.mlfilemanager.data.ROOT
import com.marco90.mlfilemanager.data.Volumes
import com.marco90.mlfilemanager.data.displayName
import java.io.File

/** Scelta di una cartella del telefono (anche su micro SD e USB). */
@Composable
fun FolderPicker(onDismiss: () -> Unit, onPick: (File) -> Unit) {
    var dir by remember { mutableStateOf<File?>(ROOT) }
    val current = dir
    PickerDialog(
        current, files = false, onOpen = { dir = it }, onDismiss = onDismiss,
        confirm = {
            TextButton(enabled = current != null && !Volumes.isRoot(current), onClick = { current?.let(onPick) }) { Text("Scegli questa") }
        }
    ) { f -> Text(displayName(f), Modifier.fillMaxWidth().clickable { dir = f }.padding(vertical = 12.dp)) }
}

/** Scelta di uno o più file e cartelle. */
@Composable
fun FilePicker(onDismiss: () -> Unit, onPick: (List<File>) -> Unit) {
    var dir by remember { mutableStateOf<File?>(ROOT) }
    val chosen = remember { mutableStateListOf<File>() }
    fun toggle(f: File) { if (!chosen.remove(f)) chosen.add(f) }
    PickerDialog(
        dir, files = true, onOpen = { dir = it }, onDismiss = onDismiss,
        confirm = { TextButton(enabled = chosen.isNotEmpty(), onClick = { onPick(chosen.toList()) }) { Text("Aggiungi (${chosen.size})") } }
    ) { f ->
        Row(Modifier.fillMaxWidth().clickable { if (f.isDirectory) dir = f else toggle(f) }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = f in chosen, onCheckedChange = { toggle(f) }, enabled = dir != null)
            Text(displayName(f) + if (f.isDirectory) "/" else "", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Il contenuto di [dir] in una finestra (null = l'elenco delle memorie), con «Indietro». */
@Composable
private fun PickerDialog(
    dir: File?, files: Boolean, onOpen: (File?) -> Unit, onDismiss: () -> Unit,
    confirm: @Composable () -> Unit, row: @Composable (File) -> Unit,
) {
    val list = remember(dir) {
        dir?.listFiles()?.filter { !it.name.startsWith(".") && (files || it.isDirectory) }
            ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            ?: Volumes.all().map { it.dir }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(dir?.let { displayName(it) } ?: "Memorie") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (dir != null) Text(
                    "‹ Indietro", Modifier.fillMaxWidth().clickable { onOpen(if (Volumes.isRoot(dir)) null else dir.parentFile) }.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.primary
                )
                list.forEach { row(it) }
            }
        },
        confirmButton = confirm,
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } }
    )
}
