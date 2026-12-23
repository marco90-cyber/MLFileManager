package com.marco90.mlfilemanager.ui

import android.net.Uri
import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.data.FileItem
import com.marco90.mlfilemanager.data.FileOps
import com.marco90.mlfilemanager.data.Incoming
import com.marco90.mlfilemanager.data.ROOT
import com.marco90.mlfilemanager.data.Volumes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.marco90.mlfilemanager.data.displayName
import com.marco90.mlfilemanager.data.listFolder
import java.io.File

/** "Salva in...": scegli la cartella dove mettere i file ricevuti da Condividi. */
@Composable
fun SaveToScreen(nav: Nav, uris: List<String>) {
    val ctx = LocalContext.current
    val settings = AppSettings.get(ctx)
    val start = remember { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath }
    var path by rememberSaveable { mutableStateOf(start) }
    var newFolder by remember { mutableStateOf(false) }
    val dir = File(path)
    val changed by FileOps.changed.collectAsStateWithLifecycle()
    val folders = remember(path, changed) { listFolder(dir, settings).filter { it.isDir } }
    val names = remember(uris) { uris.map { Incoming.displayNameOf(ctx, Uri.parse(it)) } }

    fun cancel() {
        // Le copie temporanee non servono più.
        uris.forEach { u -> Uri.parse(u).takeIf { it.scheme == "file" }?.path?.let { p ->
            if (p.startsWith(Incoming.cacheRoot(ctx).absolutePath)) File(p).delete() } }
        nav.pop()
    }
    BackHandler {
        val parent = dir.parentFile
        if (path != start && parent != null && Volumes.all().none { it.dir.absolutePath == dir.absolutePath }) path = parent.absolutePath else cancel()
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { cancel() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Annulla") }
            Column(Modifier.weight(1f)) {
                Text("Salva in…", style = MaterialTheme.typography.titleLarge)
                Text(
                    if (names.size == 1) names[0] else "${names.size} file",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = { newFolder = true }) { Icon(Icons.Outlined.CreateNewFolder, "Nuova cartella") }
        }
        Text(
            dir.absolutePath.removePrefix(ROOT.absolutePath).ifEmpty { "/" }.let { if (it == "/") displayName(ROOT) else "${displayName(ROOT)}$it" },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        val volumes = remember(changed) { Volumes.all() }
        if (volumes.size > 1) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            volumes.forEach { v -> TextButton(onClick = { path = v.dir.absolutePath }) { Text(v.name) } }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (Volumes.all().none { it.dir.absolutePath == dir.absolutePath } && dir.parentFile != null) {
                item("up") {
                    FolderRow("Cartella superiore", Icons.Outlined.ArrowUpward) { path = dir.parentFile!!.absolutePath }
                }
            }
            items(folders, key = { it.path }) { f: FileItem ->
                FolderRow(f.name, Icons.Outlined.Folder) { path = f.path }
            }
            if (folders.isEmpty()) {
                item("empty") {
                    Text("Nessuna sottocartella", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { cancel() }, modifier = Modifier.weight(1f)) { Text("Annulla") }
            Button(
                onClick = {
                    if (FileOps.saveUris(ctx, uris.map { Uri.parse(it) }, dir)) nav.replace(Screen.Folder(dir.absolutePath))
                },
                modifier = Modifier.weight(1f)
            ) { Text("Salva qui") }
        }
    }

    if (newFolder) {
        NameDialog("Nuova cartella", "", "Crea", onDismiss = { newFolder = false }) { name ->
            val err = FileOps.newFolder(dir, name.trim())
            if (err == null) { newFolder = false; path = File(dir, name.trim()).absolutePath }
            err
        }
    }
}

@Composable
private fun FolderRow(name: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
