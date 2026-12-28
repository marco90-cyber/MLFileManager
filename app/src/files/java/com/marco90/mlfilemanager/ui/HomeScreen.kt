package com.marco90.mlfilemanager.ui

import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.outlined.SdCard
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.marco90.mlfilemanager.data.Volume
import com.marco90.mlfilemanager.data.Volumes
import com.marco90.mlfilemanager.net.DeviceStore
import com.marco90.mlfilemanager.net.Pending
import com.marco90.mlfilemanager.net.Tailscale
import androidx.compose.material3.OutlinedTextField
import com.marco90.mlfilemanager.net.RemoteOps
import com.marco90.mlfilemanager.net.RemoteDevice
import kotlinx.coroutines.delay
import java.net.InetSocketAddress
import java.net.Socket
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.data.Cat
import com.marco90.mlfilemanager.data.CatStat
import com.marco90.mlfilemanager.data.FileOps
import com.marco90.mlfilemanager.data.Media
import com.marco90.mlfilemanager.data.ROOT
import com.marco90.mlfilemanager.data.StorageInfo
import com.marco90.mlfilemanager.data.Trash
import com.marco90.mlfilemanager.data.formatSize
import com.marco90.mlfilemanager.net.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun HomeScreen(nav: Nav) {
    val ctx = LocalContext.current
    val s = AppSettings.get(ctx)
    val cs = MaterialTheme.colorScheme
    val changed by FileOps.changed.collectAsStateWithLifecycle()
    val net by Net.status.collectAsStateWithLifecycle()

    val storage by produceState<StorageInfo?>(null, changed) { value = withContext(Dispatchers.IO) { Media.storage(ctx) } }
    val stats = remember { mutableStateMapOf<Cat, CatStat>() }
    // Dimensioni delle categorie calcolate in parallelo (si aggiornano dopo ogni operazione)
    LaunchedEffect(changed) {
        withContext(Dispatchers.IO) {
            coroutineScope {
                listOf(Cat.IMAGES, Cat.AUDIO, Cat.VIDEO, Cat.DOCUMENTS, Cat.RECENT, Cat.APPS, Cat.DOWNLOAD, Cat.TRASH).map { c ->
                    async {
                        val st = when (c) {
                            Cat.DOWNLOAD -> Media.folderStat(File(ROOT, Environment.DIRECTORY_DOWNLOADS))
                            Cat.TRASH -> Trash.list().let { l -> CatStat(l.sumOf { it.file.walkTopDown().filter { f -> f.isFile }.sumOf { f -> f.length() } }, l.size) }
                            Cat.APPS -> Media.appsStat(ctx) // senza caricare nomi e icone di tutte le app
                            else -> Media.stat(ctx, c)
                        }
                        withContext(Dispatchers.Main) { stats[c] = st }
                    }
                }.forEach { it.await() }
            }
        }
    }

    var menu by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)
    ) {
        // Barra in alto
        Row(Modifier.fillMaxWidth().height(64.dp).padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("MLFileManager", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            IconButton(onClick = { nav.push(Screen.Search(ROOT.absolutePath)) }) { Icon(Icons.Outlined.Search, "Cerca") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "Altre opzioni") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Analisi archiviazione") }, leadingIcon = { Icon(Icons.Outlined.PieChart, null) }, onClick = { menu = false; nav.push(Screen.Analysis) })
                    DropdownMenuItem(text = { Text("Cestino") }, leadingIcon = { Icon(Icons.Outlined.Delete, null) }, onClick = { menu = false; nav.push(Screen.Trash) })
                    DropdownMenuItem(text = { Text("Impostazioni") }, leadingIcon = { Icon(Icons.Outlined.Settings, null) }, onClick = { menu = false; nav.push(Screen.Settings) })
                }
            }
        }

        // Scheda della memoria
        val st = storage
        Column(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(cs.surfaceContainer)
                .clickable { nav.openFolder(ROOT) }.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(cs.primary), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Storage, null, tint = cs.onPrimary)
                }
                Column(Modifier.weight(1f)) {
                    Text("Memoria principale", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                    Text(
                        if (st != null) "${formatSize(st.used, s.binaryUnits)} usati di ${formatSize(st.total, s.binaryUnits)}" else "Calcolo…",
                        style = MaterialTheme.typography.bodyMedium, color = cs.onSurface.copy(alpha = .8f)
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = cs.onSurface)
            }
            UsageBar(st, stats)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (st != null) "Usato al ${st.percent}% · ${formatSize(st.free, s.binaryUnits)} liberi" else "",
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = cs.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = { nav.push(Screen.Analysis) }, contentPadding = ButtonDefaults.TextButtonContentPadding) {
                    Text("Analizza", modifier = Modifier.padding(horizontal = 8.dp))
                }
            }
        }

        PendingTransfers()
        ExtraVolumes(nav, changed, s.binaryUnits)
        SavedServers(nav)

        SectionTitle("Categorie")
        val tiles = buildList<Cat?> {
            add(Cat.DOWNLOAD); add(Cat.IMAGES); add(Cat.AUDIO); add(Cat.VIDEO); add(Cat.DOCUMENTS); add(Cat.APPS); add(Cat.RECENT)
            add(null) // Strumenti/Rete
            add(Cat.TRASH)
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tiles.chunked(2).forEach { rowCats ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    rowCats.forEach { c ->
                        if (c == null) {
                            ToolsTile(if (net.running) "Attivo" else "Accesso e dispositivi", Modifier.weight(1f)) { nav.push(Screen.Devices) }
                        } else CategoryTile(c, stats[c], s.binaryUnits, Modifier.weight(1f)) {
                            when (c) {
                                Cat.DOWNLOAD -> nav.openFolder(File(ROOT, Environment.DIRECTORY_DOWNLOADS))
                                Cat.APPS -> nav.push(Screen.Apps)
                                Cat.TRASH -> nav.push(Screen.Trash)
                                else -> nav.push(Screen.Category(c))
                            }
                        }
                    }
                    repeat(2 - rowCats.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Trasferimenti rimasti a metà: si riprendono da dove erano arrivati. */
@Composable
private fun PendingTransfers() {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val all by Pending.list.collectAsStateWithLifecycle()
    val running by Pending.running.collectAsStateWithLifecycle()
    all.filter { it.id !in running }.forEach { p ->
        val count = if (p.upload) p.sources.size else p.items.size
        val first = if (p.upload) File(p.sources.firstOrNull().orEmpty()).name else p.items.firstOrNull()?.name.orEmpty()
        Column(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(cs.primaryContainer).padding(16.dp)
        ) {
            Text("${p.title} interrotto", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = cs.onPrimaryContainer)
            Text(
                (if (count == 1) "«$first»" else "$count elementi") + (if (p.upload) " verso " else " da ") + p.device.name,
                style = MaterialTheme.typography.bodySmall, color = cs.onPrimaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                Button(onClick = { RemoteOps.resume(ctx, p) }) { Text("Riprendi") }
                TextButton(onClick = { Pending.discard(p) }) { Text("Elimina") }
            }
        }
    }
}

/** Schede micro SD e unità USB collegate. */
@Composable
private fun ExtraVolumes(nav: Nav, changed: Int, binary: Boolean) {
    val cs = MaterialTheme.colorScheme
    val volumes by produceState<List<Pair<Volume, StorageInfo>>>(emptyList(), changed) {
        value = withContext(Dispatchers.IO) { Volumes.extras().map { it to StorageInfo(it.dir.totalSpace, it.dir.freeSpace) } }
    }
    volumes.forEach { (v, info) ->
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(cs.surfaceContainer).clickable { nav.openFolder(v.dir) }.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ToneIcon(if (v.usb) Icons.Outlined.Usb else Icons.Outlined.SdCard, Tones.teal, 44.dp, 16.dp, 24.dp)
            Column(Modifier.weight(1f)) {
                Text(v.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${formatSize(info.free, binary)} liberi di ${formatSize(info.total, binary)}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = cs.onSurface)
        }
    }
}

/** Server a cui ci si è collegati: restano in home, con lo stato. Tenendo premuto si dimenticano. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SavedServers(nav: Nav) {
    val ctx = LocalContext.current
    val s = AppSettings.get(ctx)
    val cs = MaterialTheme.colorScheme
    var version by remember { mutableStateOf(0) }
    val servers = remember(version) { DeviceStore.saved(ctx).map { it.device }.sortedBy { it.name.lowercase() } }
    var forget by remember { mutableStateOf<RemoteDevice?>(null) }
    if (servers.isEmpty()) return
    var tailscale by remember { mutableStateOf(Tailscale.address()) }
    // 0 = non risponde, 1 = in rete locale, 2 = via Tailscale
    val online by produceState(emptyMap<String, Int>(), servers) {
        while (true) {
            value = withContext(Dispatchers.IO) {
                coroutineScope {
                    servers.map { d ->
                        async {
                            fun answers(host: String, ms: Int) =
                                try { Socket().use { it.connect(InetSocketAddress(host, d.port), ms) }; true } catch (_: Exception) { false }
                            d.key to when {
                                answers(d.host, 1500) -> 1
                                d.alt.isNotEmpty() && answers(d.alt, 3000) -> 2
                                else -> 0
                            }
                        }
                    }.map { it.await() }.toMap()
                }
            }
            tailscale = Tailscale.address()
            delay(8000)
        }
    }
    SectionTitle("Server salvati")
    Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(24.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        servers.forEach { d ->
            val up = online[d.key]
            Row(
                Modifier.fillMaxWidth().background(cs.surfaceContainer)
                    .combinedClickable(onClick = { nav.push(Screen.Remote(d)) }, onLongClick = { forget = d })
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                ToneIcon(Icons.Outlined.Devices, if (up != null && up > 0) Tones.teal else Tones.slate, 44.dp, 16.dp, 24.dp)
                Column(Modifier.weight(1f)) {
                    Text(d.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        (when (up) { 1 -> "Collegabile"; 2 -> "Collegabile con Tailscale"; 0 -> if (d.alt.isNotEmpty() && tailscale == null && s.tailscaleAuto) "Tocca: provo con Tailscale" else "Non raggiungibile"; else -> "Controllo…" }) + " · ${if (up == 2) d.alt else d.host}:${d.port}",
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
            }
        }
    }
    if (tailscale == null && servers.any { it.alt.isNotEmpty() && online[it.key] == 0 }) {
        TailscaleCard(null, false, Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp))
    }
    forget?.let { d ->
        var alt by remember(d.key) { mutableStateOf(d.alt) }
        AlertDialog(
            onDismissRequest = { forget = null },
            title = { Text(d.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Indirizzo locale: ${d.host}:${d.port}", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(alt, { alt = it }, label = { Text("Indirizzo Tailscale (fuori casa)") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = { DeviceStore.setAlt(ctx, d.key, alt.trim()); forget = null; version++ }) { Text("Salva") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { DeviceStore.forget(ctx, d); forget = null; version++ }) { Text("Dimentica") }
                    TextButton(onClick = { forget = null }) { Text("Annulla") }
                }
            }
        )
    }
}

@Composable
private fun UsageBar(st: StorageInfo?, stats: Map<Cat, CatStat>) {
    val cs = MaterialTheme.colorScheme
    val total = (st?.total ?: 0L).coerceAtLeast(1L)
    val parts = listOf(
        (stats[Cat.IMAGES]?.size ?: 0L) to Color(0xFF6B3FD1),
        (stats[Cat.VIDEO]?.size ?: 0L) to Color(0xFFC2362F),
        (stats[Cat.AUDIO]?.size ?: 0L) to Color(0xFF138A6E),
    )
    val known = parts.sumOf { it.first }
    val other = ((st?.used ?: 0L) - known).coerceAtLeast(0L)
    val all = parts + (other to cs.primary)
    Row(
        Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(cs.surface),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        all.forEach { (size, color) ->
            val w = size.toFloat() / total
            if (w > 0.003f) Box(Modifier.weight(w).fillMaxHeight().background(color))
        }
        val free = ((st?.free ?: total).toFloat() / total).coerceAtLeast(0.001f)
        Spacer(Modifier.weight(free))
    }
}

@Composable
private fun CategoryTile(c: Cat, st: CatStat?, binary: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.heightIn(min = 112.dp).clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainer).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ToneIcon(c.icon(), c.tone(), 44.dp, 16.dp, 24.dp)
        Column {
            Text(c.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = when {
                c == Cat.TRASH && st != null && st.count == 0 -> "Vuoto"
                st == null -> "…"
                else -> "${formatSize(st.size, binary)} · ${st.count}"
            }
            Text(sub, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ToolsTile(sub: String, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.heightIn(min = 112.dp).clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainer).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ToneIcon(Icons.Outlined.Devices, Tones.orange, 44.dp, 16.dp, 24.dp)
        Column {
            Text("Strumenti/Rete", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
