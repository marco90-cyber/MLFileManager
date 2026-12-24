package com.marco90.mlfilemanager.backup

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import com.marco90.mlfilemanager.data.AppLog

/**
 * Backup automatico con il JobScheduler di Android:
 * - un lavoro parte quando compaiono foto o video nuovi;
 * - uno periodico (30 minuti) riprova quello che è rimasto indietro e controlla le cartelle scelte.
 */
class BackupJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        BackupStore.init(this)
        val c = BackupStore.config.value
        if (!c.auto || c.target == null) { cancel(this); return false }
        BackupRunner.start(this, manual = false) {
            Handler(Looper.getMainLooper()).post {
                jobFinished(params, false)
                // Il lavoro "foto nuove" vale una volta sola: si rimette in attesa
                if (params.jobId == CONTENT) watch(applicationContext)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        // Tempo scaduto (circa 10 minuti). Senza le restrizioni della batteria il servizio
        // dei trasferimenti tiene viva la copia; altrimenti si ferma e riprende più tardi.
        val free = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        if (!free) BackupRunner.cancel()
        return true
    }

    companion object {
        private const val CONTENT = 7001
        private const val PERIODIC = 7002

        private fun scheduler(ctx: Context) = ctx.getSystemService(JobScheduler::class.java)

        private fun builder(ctx: Context, id: Int) = JobInfo.Builder(id, ComponentName(ctx, BackupJob::class.java))

        /** Accende o spegne il backup automatico secondo le impostazioni. */
        fun apply(ctx: Context) {
            BackupStore.init(ctx)
            val c = BackupStore.config.value
            if (!c.auto || c.target == null) { cancel(ctx); return }
            val s = scheduler(ctx)
            try {
                // Riprogrammare un lavoro in corso lo fermerebbe: solo se manca
                if (s.getPendingJob(PERIODIC) == null) s.schedule(
                    builder(ctx, PERIODIC).setPeriodic(30 * 60 * 1000L).setPersisted(true).build()
                )
                if (s.getPendingJob(CONTENT) == null) watch(ctx)
            } catch (e: Exception) { AppLog.e("Backup", "Backup automatico non programmato", e) }
        }

        private fun watch(ctx: Context) {
            BackupStore.init(ctx)
            if (!BackupStore.config.value.auto) return
            try {
                val job = builder(ctx, CONTENT)
                listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).forEach {
                    job.addTriggerContentUri(JobInfo.TriggerContentUri(it, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                }
                job.setTriggerContentUpdateDelay(10_000).setTriggerContentMaxDelay(60_000)
                scheduler(ctx).schedule(job.build())
            } catch (e: Exception) { AppLog.w("Backup", "Avviso per le foto nuove non attivo: ${e.message}") }
        }

        fun cancel(ctx: Context) {
            scheduler(ctx).cancel(CONTENT)
            scheduler(ctx).cancel(PERIODIC)
        }
    }
}
