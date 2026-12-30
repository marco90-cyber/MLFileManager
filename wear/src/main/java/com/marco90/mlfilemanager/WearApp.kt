package com.marco90.mlfilemanager

import android.app.Application
import com.marco90.mlfilemanager.data.AppLog
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.net.Net

class WearApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val s = AppSettings.get(this)
        AppLog.init(this, s.verboseLog)
        Net.init(this)
        // Al primo avvio una password a caso al posto di quella predefinita: resta la stessa, il telefono la ricorda
        val p = getSharedPreferences("wear", MODE_PRIVATE)
        if (!p.getBoolean("password_scelta", false)) {
            s.netPassword = (1000..9999).random().toString()
            p.edit().putBoolean("password_scelta", true).apply()
        }
    }
}
