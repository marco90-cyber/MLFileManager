package com.marco90.mlfilemanager.ui

import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLNavRow
import com.marco.mltheme.MLSettingsScaffold
import com.marco.mltheme.MLTheme
import com.marco.mltheme.MLThemeSettingsGroup
import com.marco90.mlfilemanager.AppUpdateHost

private enum class Page { SERVER, SETTINGS, UPDATES, LOG }

@Composable
fun ServerRoot() {
    MLTheme {
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
            val ctx = LocalContext.current
            var resumed by remember { mutableIntStateOf(0) }
            val owner = LocalLifecycleOwner.current
            DisposableEffect(owner) {
                val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumed++ }
                owner.lifecycle.addObserver(obs)
                onDispose { owner.lifecycle.removeObserver(obs) }
            }
            val granted = remember(resumed) { Environment.isExternalStorageManager() }
            if (!granted) {
                PermissionScreen { openFilesAccess(ctx) }
                return@Surface
            }
            var page by rememberSaveable { mutableStateOf(Page.SERVER) }
            fun back() { page = if (page == Page.LOG) Page.UPDATES else if (page == Page.UPDATES) Page.SETTINGS else Page.SERVER }
            BackHandler(enabled = page != Page.SERVER) { back() }
            when (page) {
                Page.SERVER -> ServerScreen(onSettings = { page = Page.SETTINGS })
                Page.SETTINGS -> ServerSettings(::back, { page = Page.UPDATES }, { page = Page.LOG })
                Page.UPDATES -> UpdatesScreen(::back) { page = Page.LOG }
                Page.LOG -> LogScreen(::back)
            }
            AppUpdateHost()
        }
    }
}

private fun openFilesAccess(ctx: android.content.Context) {
    try {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName)))
    } catch (_: Exception) {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
    }
}

@Composable
private fun ServerSettings(onBack: () -> Unit, onUpdates: () -> Unit, onLog: () -> Unit) {
    val ctx = LocalContext.current
    val version = remember { try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (_: Exception) { "" } }
    MLSettingsScaffold(title = "Impostazioni", onBack = onBack) {
        MLThemeSettingsGroup()
        MLGroup("Avanzate") {
            MLNavRow("Accesso a tutti i file", "Consentito", icon = Icons.Outlined.Lock) { openFilesAccess(ctx) }
        }
        MLGroup("Aggiornamenti e debug") {
            MLNavRow("Aggiornamenti", updateSummary(), icon = Icons.Outlined.SystemUpdate) { onUpdates() }
            MLNavRow("Log", "Registro di quello che fa l'app", icon = Icons.Outlined.Terminal) { onLog() }
        }
        MLGroup("Info") {
            MLNavRow("MLFoto Server", "Versione $version · fa parte delle MLapps · GPL-3.0", icon = Icons.Outlined.Info, trailing = null) {}
            MLNavRow("Codice sorgente", "github.com/marco90-cyber/MLFileManager", icon = Icons.Outlined.Code) {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/marco90-cyber/MLFileManager")))
            }
        }
    }
}

@Composable
private fun PermissionScreen(onGrant: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ToneIcon(Icons.Outlined.FolderOpen, Tones.indigo, 96.dp, 32.dp, 48.dp)
        Spacer(Modifier.height(24.dp))
        Text("Benvenuto in MLFoto Server", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(
            "Per salvare le foto ricevute, l'app ha bisogno del permesso «Accesso a tutti i file».",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(28.dp))
        Button(onClick = onGrant, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Consenti l'accesso") }
    }
}
