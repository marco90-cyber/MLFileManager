package com.marco90.mlfilemanager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.marco90.mlfilemanager.net.Net
import com.marco90.mlfilemanager.net.Tailscale
import com.marco90.mlfilemanager.net.start
import com.marco90.mlfilemanager.net.stop

/** Strumenti/Rete: "Accesso da rete" e "Cerca dispositivi" (con i dispositivi trovati) in un'unica schermata. */
@Composable
fun DevicesScreen(nav: Nav) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val net by Net.status.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenBar("Strumenti/Rete", { nav.pop() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp)) {
            SectionTitle("Accesso da rete")
            InfoRow(
                Icons.Outlined.Devices, Tones.orange, "Accesso da rete",
                if (net.running) net.ftpUrl ?: net.httpUrl ?: "Attivo" else "FTP e browser · spento",
                Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainer).clickable { nav.push(Screen.Network) }
            ) { SeparatedSwitch(net.running) { on -> if (on) Net.start(ctx) else Net.stop(ctx) } }

            SavedServers(nav, tailscaleCard = false)
            DevicesSection(nav)
            TailscaleCard(Tailscale.address(), false, Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp))
        }
    }
}
