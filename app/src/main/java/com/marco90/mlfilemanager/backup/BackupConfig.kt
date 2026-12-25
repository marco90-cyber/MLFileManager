package com.marco90.mlfilemanager.backup

import android.content.Context
import com.marco90.mlfilemanager.net.Discovery
import com.marco90.mlfilemanager.net.RemoteDevice
import com.marco90.mlfilemanager.net.RemoteLogin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Dove va il backup. */
sealed interface BackupTarget {
    val label: String

    /** Un altro dispositivo (MLFileManager, File Manager+ o un server FTP). */
    data class Ftp(val device: RemoteDevice, val login: RemoteLogin) : BackupTarget {
        override val label get() = device.name
    }

    /** Scheda micro SD o unità USB collegata a questo telefono. */
    data class Drive(val path: String, val name: String) : BackupTarget {
        override val label get() = name
    }
}

/** Cosa fare sulla rete dati. */
object Mobile {
    const val PHOTOS = "photos"   // foto e file sì, video solo con il Wi-Fi
    const val ALL = "all"
    const val NONE = "none"
}

data class BackupConfig(
    val auto: Boolean = false,
    val target: BackupTarget? = null,
    /** Cartella dentro la destinazione. */
    val folder: String = "",
    val photos: Boolean = true,
    val videos: Boolean = true,
    val screenshots: Boolean = true,
    /** Cartelle scelte (percorsi sul telefono): si copia tutto quello che contengono. */
    val folders: List<String> = emptyList(),
    val mobile: String = Mobile.PHOTOS,
    val alerts: String = BackupAlerts.DAILY,
    val lastRun: Long = 0,
    val lastResult: String = "",
)

/** Impostazioni del backup e diario dei file già copiati (solo su questo telefono). */
object BackupStore {
    private var app: Context? = null
    private val _config = MutableStateFlow(BackupConfig())
    val config: StateFlow<BackupConfig> = _config

    fun init(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        _config.value = read(ctx.applicationContext)
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("backup", Context.MODE_PRIVATE)

    @Synchronized
    fun update(change: (BackupConfig) -> BackupConfig) {
        val c = app ?: return
        val new = change(_config.value)
        _config.value = new
        val o = JSONObject()
            .put("auto", new.auto).put("folder", new.folder).put("photos", new.photos).put("videos", new.videos)
            .put("screenshots", new.screenshots).put("folders", JSONArray(new.folders)).put("mobile", new.mobile)
            .put("alerts", new.alerts)
            .put("lastRun", new.lastRun).put("lastResult", new.lastResult)
        when (val t = new.target) {
            is BackupTarget.Ftp -> o.put(
                "ftp", JSONObject().put("name", t.device.name).put("host", t.device.host).put("port", t.device.port)
                    .put("fm", t.device.fmPlus).put("manual", t.device.manual).put("user", t.login.user).put("pass", t.login.password)
            )
            is BackupTarget.Drive -> o.put("drive", JSONObject().put("path", t.path).put("name", t.name))
            null -> {}
        }
        prefs(c).edit().putString("config", o.toString()).apply()
    }

    private fun read(ctx: Context): BackupConfig {
        val def = BackupConfig(folder = "Backup/" + safeName(Discovery.deviceName(ctx)))
        val o = try { JSONObject(prefs(ctx).getString("config", null) ?: return def) } catch (_: Exception) { return def }
        val ftp = o.optJSONObject("ftp")
        val drive = o.optJSONObject("drive")
        val target = when {
            ftp != null -> BackupTarget.Ftp(
                RemoteDevice(ftp.optString("name"), ftp.optString("host"), ftp.optInt("port"), ftp.optBoolean("fm"), manual = ftp.optBoolean("manual")),
                RemoteLogin(ftp.optString("user"), ftp.optString("pass"))
            )
            drive != null -> BackupTarget.Drive(drive.optString("path"), drive.optString("name"))
            else -> null
        }
        val folders = o.optJSONArray("folders")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        return BackupConfig(
            o.optBoolean("auto"), target, o.optString("folder", def.folder), o.optBoolean("photos", true),
            o.optBoolean("videos", true), o.optBoolean("screenshots", true), folders,
            o.optString("mobile", Mobile.PHOTOS), o.optString("alerts", BackupAlerts.DAILY),
            o.optLong("lastRun"), o.optString("lastResult"),
        )
    }

    private fun safeName(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().ifEmpty { "Telefono" }

    // ---------- Diario dei file già copiati ----------

    /** Un diario per destinazione e cartella: cambiando destinazione si riparte da quello giusto. */
    private fun journalFile(c: BackupConfig): File? {
        val ctx = app ?: return null
        val id = when (val t = c.target) {
            is BackupTarget.Ftp -> "ftp|" + t.device.key
            is BackupTarget.Drive -> "drive|" + t.path
            null -> return null
        } + "|" + c.folder
        val dir = File(ctx.filesDir, "backup").apply { mkdirs() }
        return File(dir, Integer.toHexString(id.hashCode()) + ".log")
    }

    @Synchronized
    fun journal(c: BackupConfig): HashSet<String> {
        val f = journalFile(c) ?: return HashSet()
        return if (f.exists()) f.readLines().toHashSet() else HashSet()
    }

    @Synchronized
    fun note(c: BackupConfig, key: String) { journalFile(c)?.appendText(key + "\n") }

    /** Dimentica cosa è già stato copiato: il prossimo backup ricontrolla tutto. */
    @Synchronized
    fun forgetCopied(c: BackupConfig) { journalFile(c)?.delete() }
}
