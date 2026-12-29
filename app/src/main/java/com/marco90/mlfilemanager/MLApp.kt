package com.marco90.mlfilemanager

import android.app.Application
import com.marco90.mlfilemanager.data.AppLog
import com.marco90.mlfilemanager.data.AppSettings
import com.marco90.mlfilemanager.data.FileOps
import com.marco90.mlfilemanager.data.Jobs
import com.marco90.mlfilemanager.data.Volumes
import com.marco90.mlfilemanager.net.Net
import com.marco90.mlfilemanager.net.Pending

/** Preparazione comune: vale anche quando parte solo un servizio (es. all'accensione). */
class MLApp : Application() {
    /** Il backup foto ora è in MLFoto: si fermano i lavori e si cancellano i dati rimasti (c'era la password). */
    private fun removeOldBackup() {
        val scheduler = getSystemService(android.app.job.JobScheduler::class.java)
        scheduler.cancel(7001)
        scheduler.cancel(7002)
        deleteSharedPreferences("backup")
        deleteSharedPreferences("backup_notify")
        java.io.File(filesDir, "backup").deleteRecursively()
        val notifications = getSystemService(android.app.NotificationManager::class.java)
        notifications.deleteNotificationChannel("backup")
        notifications.deleteNotificationChannel("backup_problem")
    }

    override fun onCreate() {
        super.onCreate()
        AppLog.init(this, AppSettings.get(this).verboseLog)
        Volumes.init(this)
        Volumes.onChange = { FileOps.notifyChanged() }
        Jobs.init(this)
        Net.init(this)
        Pending.init(this)
        removeOldBackup()
    }
}
