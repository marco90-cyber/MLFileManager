package com.marco90.mlfilemanager

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.data.Incoming
import com.marco90.mlfilemanager.ui.AppRoot
import kotlinx.coroutines.flow.MutableStateFlow

/** Pagina chiesta da un'altra MLapp (es. MLFoto apre il backup). */
val openRequest = MutableStateFlow<String?>(null)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = AppSettings.get(this)
        if (savedInstanceState == null && settings.autoUpdateCheck) {
            AppUpdate.checkQuietly(this)
        }
        enableEdgeToEdge()
        setContent { AppRoot() }
        if (savedInstanceState == null) {
            Incoming.handle(this, intent)
            openRequest.value = intent.getStringExtra("mlapps.open")
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Incoming.handle(this, intent)
        openRequest.value = intent.getStringExtra("mlapps.open")
    }
}
