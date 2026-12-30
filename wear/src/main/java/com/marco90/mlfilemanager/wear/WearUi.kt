package com.marco90.mlfilemanager.wear

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.marco90.mlfilemanager.net.Net
import com.marco90.mlfilemanager.net.Transfers
import kotlinx.coroutines.flow.MutableStateFlow

private val palette = Colors(
    primary = Color(0xFFA9C4FA),
    primaryVariant = Color(0xFF5B8DEF),
    onPrimary = Color(0xFF0A2560),
    secondary = Color(0xFFFFD86B),
    secondaryVariant = Color(0xFFE0B94A),
    onSecondary = Color(0xFF3A2C00),
    surface = Color(0xFF1E2636),
    onSurface = Color(0xFFE6EAF5),
    onSurfaceVariant = Color(0xFFB4BED3),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

fun NavHostController.openFile(path: String) = navigate("file/${Uri.encode(path)}")
fun NavHostController.openFolder(path: String) = navigate("cartella/${Uri.encode(path)}")

@Composable
fun WearUi(openApk: MutableStateFlow<String?>) {
    MaterialTheme(colors = palette) {
        val nav = rememberSwipeDismissableNavController()
        val fromNotification by openApk.collectAsState()
        val received by ReceiveService.received.collectAsState()
        LaunchedEffect(fromNotification) {
            fromNotification?.let { openApk.value = null; ReceiveService.received.value = null; nav.openFile(it) }
        }
        // Un APK appena arrivato si apre da solo, pronto da installare
        LaunchedEffect(received) {
            received?.let { ReceiveService.received.value = null; nav.openFile(it) }
        }
        SwipeDismissableNavHost(navController = nav, startDestination = "home") {
            composable("home") { Home(nav) }
            composable("ricevi") { Receive() }
            composable("apk") { ApkList(nav) }
            composable("cartella/{p}") { FolderScreen(nav, it.arguments?.getString("p").orEmpty()) }
            composable("file/{p}") { FileScreen(nav, it.arguments?.getString("p").orEmpty()) }
            composable("vedi/{p}") { ViewScreen(it.arguments?.getString("p").orEmpty()) }
            composable("impostazioni") { SettingsScreen(nav) }
            composable("permessi") { PermissionsScreen() }
            composable("aggiornamenti") { UpdateScreen() }
        }
    }
}

// ---------- Pezzi comuni ----------

/** Pagina a scorrimento con titolo: la ghiera e la corona scorrono l'elenco. */
@Composable
fun Page(title: String, content: ScalingLazyListScope.() -> Unit) {
    val state = rememberScalingLazyListState()
    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = state) },
        modifier = Modifier.background(Color.Black),
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item {
                Text(
                    title, style = MaterialTheme.typography.title3, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 26.dp).padding(bottom = 6.dp),
                )
            }
            content()
        }
    }
}

@Composable
fun Entry(
    text: String, detail: String? = null, icon: ImageVector? = null,
    primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit,
) {
    Chip(
        onClick = onClick,
        enabled = enabled,
        colors = if (primary) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
        modifier = Modifier.fillMaxWidth(),
        label = { Text(text, maxLines = if (detail == null) 2 else 1, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = detail?.let { d -> { Text(d, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        icon = icon?.let { i -> { Icon(i, contentDescription = null, modifier = Modifier.size(ChipDefaults.IconSize)) } },
    )
}

@Composable
fun Note(text: String, color: Color = MaterialTheme.colors.onSurfaceVariant, mono: Boolean = false) {
    Text(
        text, color = color, textAlign = TextAlign.Center,
        style = MaterialTheme.typography.caption2.let { if (mono) it.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp) else it },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
    )
}

// ---------- Home ----------

@Composable
private fun Home(nav: NavHostController) {
    val ctx = LocalContext.current
    val st by Net.status.collectAsState()
    Page("MLFileManager") {
        item {
            Entry("Ricevi file", if (st.running) "Attivo" else "Da telefono o PC", Icons.Rounded.Download, primary = true) { nav.navigate("ricevi") }
        }
        item { Entry("APK e quadranti", "Installa quelli ricevuti", Icons.Rounded.Android) { nav.navigate("apk") } }
        item { Entry("Sfoglia file", if (Storage.allFiles()) "Memoria dell'orologio" else "Cartella dell'app", Icons.Rounded.Folder) { nav.openFolder(Storage.root(ctx).absolutePath) } }
        item { Entry("Aggiornamenti", icon = Icons.Rounded.SystemUpdate) { nav.navigate("aggiornamenti") } }
        item { Entry("Impostazioni", icon = Icons.Rounded.Settings) { nav.navigate("impostazioni") } }
    }
}

// ---------- Ricevi ----------

@Composable
private fun Receive() {
    val ctx = LocalContext.current
    val st by Net.status.collectAsState()
    val items by Transfers.items.collectAsState()
    // La notifica serve a tenere acceso il server a schermo spento: se è negata funziona comunque
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ReceiveService.start(ctx) }
    val start = {
        if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else ReceiveService.start(ctx)
    }
    Page("Ricevi file") {
        if (!st.running) {
            st.error?.let { item { Note(it, MaterialTheme.colors.error) } }
            item { Entry("Accendi", "Usa il Wi-Fi dell'orologio", Icons.Rounded.Download, primary = true) { start() } }
            item { Note("Telefono o PC devono essere sullo stesso Wi-Fi. Si spegne da solo dopo 15 minuti senza nessuno collegato.") }
        } else {
            val http = st.httpUrl
            val ip = (st.ftpUrl ?: http)?.substringAfter("://")?.substringBeforeLast(':')
            if (ip == null) {
                item { Note("Collego il Wi-Fi…\nSe non parte, accendilo nelle impostazioni rapide dell'orologio.") }
            } else {
                items.firstOrNull { it.active }?.let { t ->
                    item { Note("${if (t.upload) "In arrivo" else "In uscita"}: ${t.name}\n${Transfers.summary(t)}", MaterialTheme.colors.secondary) }
                }
                item { Note("Dal telefono: MLFileManager › Dispositivi", MaterialTheme.colors.onSurface) }
                item {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Utente ${st.user}", style = MaterialTheme.typography.caption1)
                        Text("Password ${st.password}", style = MaterialTheme.typography.title2, fontWeight = FontWeight.Bold, color = MaterialTheme.colors.primary)
                    }
                }
                if (http != null) {
                    item { Note("Oppure dal browser:", MaterialTheme.colors.onSurface) }
                    item { Text(http.removePrefix("http://"), style = MaterialTheme.typography.button, color = MaterialTheme.colors.primary) }
                    item { Qr(http) }
                }
                if (st.clients > 0) item { Note(if (st.clients == 1) "1 dispositivo collegato" else "${st.clients} dispositivi collegati") }
                items.firstOrNull { !it.active }?.let { t ->
                    item { Note("Ultimo: ${t.name}\n${Transfers.summary(t)}", if (t.ok) MaterialTheme.colors.onSurfaceVariant else MaterialTheme.colors.error) }
                }
            }
            st.error?.let { item { Note(it, MaterialTheme.colors.error) } }
            item { Entry("Spegni", icon = Icons.Rounded.Stop) { ReceiveService.stop(ctx) } }
        }
    }
}

/** L'indirizzo da inquadrare con la fotocamera del telefono. */
@Composable
private fun Qr(text: String) {
    val image = remember(text) {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 1))
        val k = 8
        val px = IntArray(m.width * k * m.height * k) { i ->
            val x = i % (m.width * k) / k
            val y = i / (m.width * k) / k
            if (m.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        android.graphics.Bitmap.createBitmap(px, m.width * k, m.height * k, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Box(Modifier.padding(vertical = 6.dp).background(Color.White, RoundedCornerShape(12.dp)).padding(4.dp)) {
        Image(image, contentDescription = "Codice QR dell'indirizzo", modifier = Modifier.size(112.dp))
    }
    Spacer(Modifier.height(2.dp))
}
