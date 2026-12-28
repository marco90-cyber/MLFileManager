package com.marco90.mlfilemanager.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.marco.mltheme.LocalPrefEnabled
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLSwitchRow
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.net.Net
import com.marco90.mlfilemanager.net.Tailscale
import kotlinx.coroutines.delay

/** Stato di Tailscale (uso fuori casa) con il tasto per aprirlo. */
@Composable
fun TailscaleCard(address: String?, server: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val installed = remember(address) { Tailscale.installed(ctx) }
    Column(
        modifier.fillMaxWidth().background(cs.surfaceContainer, androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).padding(16.dp)
    ) {
        Text(if (address != null) "Tailscale attivo" else "Tailscale non attivo", style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
        Text(
            when {
                address != null -> if (server) "Fuori casa sei raggiungibile come $address" else "Il tuo indirizzo fuori casa è $address"
                installed -> if (server) "Attivalo per usare il server anche fuori casa" else "Attivalo per raggiungere il server anche fuori casa"
                else -> if (server) "Installalo per usare il server anche fuori casa" else "Installalo per raggiungere il server anche fuori casa"
            },
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
        )
        androidx.compose.material3.TextButton(onClick = { Tailscale.open(ctx) }) {
            Text(if (installed) "Apri Tailscale" else "Installa Tailscale")
        }
        if (installed) {
            val s = com.marco90.mlfilemanager.data.AppSettings.get(ctx)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Attivazione automatica", style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
                    Text("${if (server) "Si accende avviando il server" else "Si accende collegandoti da fuori"}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                androidx.compose.material3.Switch(checked = s.tailscaleAuto, onCheckedChange = { s.tailscaleAuto = it })
            }
        }
    }
}
