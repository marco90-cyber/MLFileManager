package com.marco90.mlfilemanager.viewer

import android.os.Environment
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.data.FileOps
import com.marco90.mlfilemanager.data.ROOT
import com.marco90.mlfilemanager.data.extOf
import com.marco90.mlfilemanager.data.formatSize
import com.marco90.mlfilemanager.data.openExternal
import com.marco90.mlfilemanager.data.shareFiles
import com.marco90.mlfilemanager.net.RemoteDevice
import com.marco90.mlfilemanager.net.RemoteItem
import com.marco90.mlfilemanager.net.RemoteLogin
import com.marco90.mlfilemanager.net.RemoteOps
import com.marco90.mlfilemanager.net.RemoteSession
import com.marco90.mlfilemanager.ui.Nav
import kotlinx.coroutines.launch
import java.io.File

/** Le foto di una cartella del server, da scorrere: si scarica quella che si guarda e quelle accanto. */
@Composable
fun RemoteImagesScreen(nav: Nav, device: RemoteDevice, login: RemoteLogin, images: List<RemoteItem>, start: Int) {
    val ctx = LocalContext.current
    val s = AppSettings.get(ctx)
    val scope = rememberCoroutineScope()
    val list = remember { mutableStateListOf<RemoteItem>().apply { addAll(images) } }
    val pager = rememberPagerState(initialPage = start.coerceIn(0, (images.size - 1).coerceAtLeast(0))) { list.size }
    val session = remember { RemoteSession(device, login) }
    val dir = remember {
        File(ctx.cacheDir, "remote_photos").apply { deleteRecursively(); mkdirs() }
    }
    DisposableEffect(Unit) { onDispose { session.close() } }
    var ui by remember { mutableStateOf(true) }
    var askDelete by remember { mutableStateOf(false) }

    if (list.isEmpty()) { LaunchedEffect(Unit) { nav.pop() }; return }
    val current = list[pager.currentPage.coerceIn(0, list.lastIndex)]
    fun local(item: RemoteItem) =
        File(dir, "${Integer.toHexString("${item.path}|${item.size}|${item.modified}".hashCode())}.${extOf(item.name)}")

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { list[it].path }) { page ->
            val item = list[page]
            var error by remember(item.path) { mutableStateOf<String?>(null) }
            val file by produceState<File?>(null, item.path) {
                val target = local(item)
                try {
                    if (!target.isFile) session.fetch(item.path, target)
                    value = target
                } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                    throw e
                } catch (e: Exception) { error = e.message ?: "Errore di collegamento" }
            }
            val f = file
            if (f != null) ZoomImage(f) { ui = !ui }
            else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val m = error
                if (m != null) Text(m, color = Color.White) else CircularProgressIndicator()
            }
        }
        AnimatedVisibility(ui, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = .45f)).statusBarsPadding().height(64.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { nav.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(current.name, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${pager.currentPage + 1} di ${list.size} · ${formatSize(current.size, s.binaryUnits)}", color = Color.White.copy(alpha = .7f), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        AnimatedVisibility(ui, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = .45f)).navigationBarsPadding().padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                PhotoAction(Icons.Outlined.Share, "Condividi") {
                    RemoteOps.fetchFor(device, login, listOf(current)) { shareFiles(ctx, it) }
                }
                PhotoAction(Icons.Outlined.OpenInNew, "Apri con") {
                    RemoteOps.fetchFor(device, login, listOf(current)) { files -> files.firstOrNull()?.let { openExternal(ctx, it) } }
                }
                PhotoAction(Icons.Outlined.Download, "Scarica") {
                    RemoteOps.download(device, login, listOf(current), File(ROOT, Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() })
                }
                PhotoAction(Icons.Outlined.Delete, "Elimina") { askDelete = true }
            }
        }
    }
    if (askDelete) {
        val item = current
        AlertDialog(
            onDismissRequest = { askDelete = false },
            title = { Text("Elimina") },
            text = { Text("Eliminare «${item.name}» da ${device.name}? Non si potrà recuperare.") },
            confirmButton = {
                TextButton(onClick = {
                    askDelete = false
                    scope.launch {
                        try {
                            session.delete(listOf(item))
                            list.remove(item)
                            RemoteOps.notifyChanged()
                        } catch (e: Exception) { FileOps.post("Errore: ${e.message}") }
                    }
                }) { Text("Elimina", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { askDelete = false }) { Text("Annulla") } }
        )
    }
}
