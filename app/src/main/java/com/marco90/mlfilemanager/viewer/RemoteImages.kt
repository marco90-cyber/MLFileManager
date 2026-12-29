package com.marco90.mlfilemanager.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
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
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.data.FileOps
import com.marco90.mlfilemanager.data.downloadsDir
import com.marco90.mlfilemanager.data.extOf
import com.marco90.mlfilemanager.data.formatSize
import com.marco90.mlfilemanager.data.openExternal
import com.marco90.mlfilemanager.data.shareFiles
import com.marco90.mlfilemanager.net.RemoteDevice
import com.marco90.mlfilemanager.net.RemoteItem
import com.marco90.mlfilemanager.net.RemoteLogin
import com.marco90.mlfilemanager.net.RemoteOps
import com.marco90.mlfilemanager.net.RemoteSession
import com.marco90.mlfilemanager.ui.ConfirmDialog
import com.marco90.mlfilemanager.ui.Nav
import kotlinx.coroutines.CancellationException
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
                } catch (e: CancellationException) {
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
        PhotoBars(ui, current.name, "${pager.currentPage + 1} di ${list.size} · ${formatSize(current.size, s.binaryUnits)}", { nav.pop() }) {
            PhotoAction(Icons.Outlined.Share, "Condividi") {
                RemoteOps.fetchFor(device, login, listOf(current)) { shareFiles(ctx, it) }
            }
            PhotoAction(Icons.Outlined.OpenInNew, "Apri con") {
                RemoteOps.fetchFor(device, login, listOf(current)) { files -> files.firstOrNull()?.let { openExternal(ctx, it) } }
            }
            PhotoAction(Icons.Outlined.Download, "Scarica") {
                RemoteOps.download(device, login, listOf(current), downloadsDir())
            }
            PhotoAction(Icons.Outlined.Delete, "Elimina") { askDelete = true }
        }
    }
    if (askDelete) {
        val item = current
        ConfirmDialog(
            "Elimina", "Eliminare «${item.name}» da ${device.name}? Non si potrà recuperare.", "Elimina",
            onDismiss = { askDelete = false }, danger = true
        ) {
            askDelete = false
            scope.launch {
                try {
                    session.delete(listOf(item))
                    list.remove(item)
                    RemoteOps.notifyChanged()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) { FileOps.post("Errore: ${e.message}") }
            }
        }
    }
}
