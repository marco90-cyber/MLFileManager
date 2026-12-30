package com.marco90.mlfilemanager

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.marco90.mlfilemanager.wear.WearUi
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** APK da mostrare, arrivato dalla notifica o appena ricevuto. */
    private val openApk = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) openApk.value = intent.getStringExtra(EXTRA_APK)
        setContent { WearUi(openApk) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_APK)?.let { openApk.value = it }
    }

    companion object {
        const val EXTRA_APK = "apk"
    }
}
