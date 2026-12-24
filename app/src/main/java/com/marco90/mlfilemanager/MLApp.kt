package com.marco90.mlfilemanager

import android.app.Application
import com.marco90.mlfilemanager.backup.BackupJob
import com.marco90.mlfilemanager.data.AppLog
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.data.Jobs
import com.marco90.mlfilemanager.data.Volumes
import com.marco90.mlfilemanager.net.Net
import com.marco90.mlfilemanager.net.Pending

/** Preparazione comune: vale anche quando parte solo un servizio (es. all'accensione). */
class MLApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.init(this, AppSettings.get(this).verboseLog)
        Volumes.init(this)
        Jobs.init(this)
        Net.init(this)
        Pending.init(this)
        BackupJob.apply(this)
    }
}
