package com.marco90.mlfilemanager.viewer

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.marco90.mlfilemanager.data.openExternal
import com.marco90.mlfilemanager.ui.Loading
import com.marco90.mlfilemanager.ui.Nav
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/** Un PDF aperto. PdfRenderer permette una sola pagina alla volta, quindi tutto passa da [lock]. */
private class PdfDoc(file: File) {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try { PdfRenderer(fd) } catch (e: Exception) { fd.close(); throw e }
    private val lock = Any()
    private var closed = false

    /** Larghezza / altezza di ogni pagina. */
    val ratios: List<Float> = List(renderer.pageCount) { i ->
        renderer.openPage(i).use { p -> p.width.toFloat() / p.height.coerceAtLeast(1) }
    }

    fun render(index: Int, width: Int): Bitmap? = synchronized(lock) {
        if (closed) return null
        renderer.openPage(index).use { p ->
            // Limite di pixel, per non finire la memoria con lo zoom
            var w = width.coerceAtLeast(1)
            var h = (w.toFloat() * p.height / p.width.coerceAtLeast(1)).roundToInt().coerceAtLeast(1)
            val k = min(1f, kotlin.math.sqrt(6_000_000f / (w.toFloat() * h)))
            w = (w * k).roundToInt().coerceAtLeast(1)
            h = (h * k).roundToInt().coerceAtLeast(1)
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                it.eraseColor(android.graphics.Color.WHITE)
                p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
    }

    fun close() = synchronized(lock) {
        if (!closed) { closed = true; renderer.close(); fd.close() }
    }
}

private class Opened(val doc: PdfDoc?)

@Composable
fun PdfViewerScreen(nav: Nav, path: String) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val file = remember(path) { File(path) }
    val opened by produceState<Opened?>(null, path) {
        value = withContext(Dispatchers.IO) { Opened(try { PdfDoc(file) } catch (_: Exception) { null }) }
    }
    val doc = opened?.doc
    DisposableEffect(doc) { onDispose { if (doc != null) Thread { doc.close() }.start() } }

    var zoom by remember { mutableFloatStateOf(1f) }
    val list = rememberLazyListState()
    val page by remember { derivedStateOf { list.firstVisibleItemIndex + 1 } }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro") }
            Column(Modifier.weight(1f)) {
                Text(file.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (doc != null) Text("Pagina $page di ${doc.ratios.size}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            IconButton(onClick = { zoom = (zoom - 0.5f).coerceAtLeast(1f) }) { Icon(Icons.Outlined.ZoomOut, "Riduci") }
            IconButton(onClick = { zoom = (zoom + 0.5f).coerceAtMost(4f) }) { Icon(Icons.Outlined.ZoomIn, "Ingrandisci") }
            IconButton(onClick = { openExternal(ctx, file) }) { Icon(Icons.Outlined.OpenInNew, "Apri con") }
        }
        when {
            opened == null -> Loading()
            doc == null -> Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("PDF protetto da password o danneggiato", color = cs.onSurfaceVariant)
                TextButton(onClick = { openExternal(ctx, file) }) { Text("Apri con un'altra app") }
            }
            else -> BoxWithConstraints(
                Modifier.fillMaxSize().background(cs.surfaceContainer).pointerInput(Unit) {
                    // Zoom con due dita; con un dito si scorre
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.size > 1) {
                                zoom = (zoom * event.calculateZoom()).coerceIn(1f, 4f)
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
            ) {
                val base = maxWidth
                // La pagina si ridisegna solo a scatti di mezzo ingrandimento
                val step = (zoom * 2).roundToInt() / 2f
                val pixels = with(LocalDensity.current) { (base * step).roundToPx() }
                LazyColumn(
                    state = list,
                    modifier = Modifier.fillMaxHeight().horizontalScroll(rememberScrollState()).width(base * zoom).navigationBarsPadding(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(doc.ratios.size) { i ->
                        val bitmap by produceState<Bitmap?>(null, doc, i, pixels) {
                            value = withContext(Dispatchers.IO) {
                                try { doc.render(i, pixels) } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
                            } ?: value
                        }
                        val modifier = Modifier.fillMaxWidth().aspectRatio(doc.ratios[i]).background(Color.White)
                        val b = bitmap
                        if (b != null) Image(b.asImageBitmap(), "Pagina ${i + 1}", modifier, contentScale = ContentScale.FillWidth)
                        else androidx.compose.foundation.layout.Box(modifier)
                    }
                }
            }
        }
    }
}
