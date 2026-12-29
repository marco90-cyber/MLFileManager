package com.marco90.mlfilemanager.data

import android.content.Context
import android.os.Environment
import android.os.SystemClock
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import java.io.File

/** Una memoria collegata: interna, scheda micro SD o unità USB (OTG). */
data class Volume(val name: String, val dir: File, val primary: Boolean) {
    val usb: Boolean get() = name.contains("USB", ignoreCase = true)
}

object Volumes {
    private const val CACHE_MS = 2000L

    private var app: Context? = null
    private var cached: List<Volume>? = null
    private var cachedAt = 0L

    /** Chiamata quando una memoria viene collegata o tolta. */
    var onChange: () -> Unit = {}

    fun init(ctx: Context) {
        val c = ctx.applicationContext
        app = c
        c.getSystemService(StorageManager::class.java).registerStorageVolumeCallback(c.mainExecutor, object : StorageManager.StorageVolumeCallback() {
            override fun onStateChanged(volume: StorageVolume) {
                AppLog.i("File", "Memoria ${volume.getDescription(c)}: ${volume.state}")
                synchronized(Volumes) { cached = null }
                onChange()
            }
        })
    }

    /**
     * Tutte le memorie montate, quella principale per prima. L'elenco vale un paio di secondi:
     * gli elenchi e i server lo chiedono per ogni file, e ogni volta si interrogherebbe Android.
     */
    @Synchronized
    fun all(): List<Volume> {
        val now = SystemClock.elapsedRealtime()
        cached?.takeIf { now - cachedAt < CACHE_MS }?.let { return it }
        return read().also { cached = it; cachedAt = now }
    }

    private fun read(): List<Volume> {
        val main = Volume("Memoria principale", ROOT, true)
        val c = app ?: return listOf(main)
        val used = HashSet<String>()
        val extra = c.getSystemService(StorageManager::class.java).storageVolumes.mapNotNull { v ->
            val dir = v.directory
            if (v.isPrimary || dir == null || (v.state != Environment.MEDIA_MOUNTED && v.state != Environment.MEDIA_MOUNTED_READ_ONLY)) return@mapNotNull null
            var name = v.getDescription(c).replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().ifEmpty { dir.name }
            if (!used.add(name)) name = "$name (${dir.name})"
            Volume(name, dir, false)
        }
        return listOf(main) + extra
    }

    fun extras(): List<Volume> = all().filter { !it.primary }

    /** La memoria che contiene [f] (null se è fuori, es. cartelle di sistema). */
    fun of(f: File): Volume? = all().firstOrNull { isUnder(f, it.dir) }

    /** [f] è la cartella di partenza di una memoria. */
    fun isRoot(f: File): Boolean = all().any { it.dir.absolutePath == f.absolutePath }
}
