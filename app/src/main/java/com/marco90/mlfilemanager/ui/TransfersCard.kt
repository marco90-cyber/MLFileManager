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

@Composable
internal fun TransfersCard(binary: Boolean, onlyActive: Boolean = false) {
    val all by com.marco90.mlfilemanager.net.Transfers.items.collectAsStateWithLifecycle()
    val items = if (onlyActive) all.filter { it.active } else all
    if (items.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val active = items.filter { it.active }
    val finished = items.filter { !it.active }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (active.isNotEmpty()) "Trasferimenti in corso (${active.size})" else "Trasferimenti recenti",
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = cs.primary,
                modifier = Modifier.weight(1f)
            )
            if (finished.isNotEmpty()) androidx.compose.material3.TextButton(onClick = { com.marco90.mlfilemanager.net.Transfers.clearFinished() }) { Text("Pulisci") }
        }
        Column(Modifier.clip(RoundedCornerShape(28.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            (active + finished).forEach { t ->
                Column(
                    Modifier.fillMaxWidth().background(if (t.active) cs.primaryContainer else cs.surfaceContainer).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val fg = if (t.active) cs.onPrimaryContainer else cs.onSurface
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(
                            when {
                                !t.active && !t.ok -> Icons.Outlined.ErrorOutline
                                !t.active -> Icons.Outlined.CheckCircle
                                t.upload -> Icons.Outlined.Download
                                else -> Icons.Outlined.Upload
                            },
                            null,
                            tint = if (!t.active && !t.ok) cs.error else if (t.active) cs.primary else cs.onSurfaceVariant
                        )
                        Column(Modifier.weight(1f)) {
                            Text(t.name, style = MaterialTheme.typography.bodyLarge, color = fg, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text(
                                "${if (t.upload) "In arrivo" else "In uscita"} · ${t.proto} · ${t.client}",
                                style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = .75f)
                            )
                        }
                        if (t.active && t.fraction >= 0f) Text("${(t.fraction * 100).toInt()}%", style = MaterialTheme.typography.labelLarge, color = cs.primary, fontWeight = FontWeight.SemiBold)
                    }
                    if (t.active) {
                        if (t.fraction >= 0f) androidx.compose.material3.LinearProgressIndicator(
                            progress = { t.fraction }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                        ) else androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
                    }
                    Text(com.marco90.mlfilemanager.net.Transfers.summary(t, binary), style = MaterialTheme.typography.bodySmall, color = fg.copy(alpha = .85f))
                }
            }
        }
    }
}
