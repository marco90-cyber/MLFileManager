package com.marco90.mlfilemanager.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.marco90.mlfilemanager.data.ROOT
import com.marco90.mlfilemanager.data.Volumes
import com.marco90.mlfilemanager.data.displayName
import java.io.File

/** Scelta di una cartella del telefono (anche su micro SD e USB). */
@Composable
fun FolderPicker(onDismiss: () -> Unit, onPick: (File) -> Unit) {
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
