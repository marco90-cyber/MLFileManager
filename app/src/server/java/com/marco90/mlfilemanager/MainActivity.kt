package com.marco90.mlfilemanager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.ui.ServerRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && AppSettings.get(this).autoUpdateCheck) {
            AppUpdate.checkQuietly(this)
        }
        enableEdgeToEdge()
        setContent { ServerRoot() }
    }
}
