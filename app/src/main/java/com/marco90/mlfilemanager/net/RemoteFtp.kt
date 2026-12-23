package com.marco90.mlfilemanager.net

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.marco90.mlfilemanager.data.AppLog
import com.marco90.mlfilemanager.data.FileOps
import com.marco90.mlfilemanager.data.freeName
import com.marco90.mlfilemanager.data.pump
import com.marco90.mlfilemanager.data.uniqueFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply
import org.json.JSONObject
import java.io.File
import com.marco90.mlfilemanager.data.JobTracker
import com.marco90.mlfilemanager.data.Jobs
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.time.Duration
import kotlin.coroutines.coroutineContext

data class RemoteLogin(val user: String, val password: String)

data class RemoteItem(val name: String, val path: String, val isDir: Boolean, val size: Long, val modified: Long)

/** Elementi copiati da un altro dispositivo, da incollare in una cartella del telefono. */
data class RemoteClipData(val device: RemoteDevice, val login: RemoteLogin, val items: List<RemoteItem>)

object RemoteClip {
    var value by mutableStateOf<RemoteClipData?>(null)
}

/** Dispositivi salvati con le credenziali (solo su questo telefono). */
object DeviceStore {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("devices", Context.MODE_PRIVATE)
    private val session = HashMap<String, RemoteLogin>()

    data class Saved(val device: RemoteDevice, val login: RemoteLogin?)

    fun saved(ctx: Context): List<Saved> = prefs(ctx).all.mapNotNull { (_, v) ->
        try {
            val o = JSONObject(v as String)
            val d = RemoteDevice(o.getString("name"), o.getString("host"), o.getInt("port"), o.optBoolean("fm"), online = false, manual = o.optBoolean("manual"))
            val login = if (o.has("user")) RemoteLogin(o.getString("user"), o.optString("pass")) else null
            Saved(d, login)
        } catch (_: Exception) { null }
    }

    fun login(ctx: Context, d: RemoteDevice): RemoteLogin? =
        synchronized(session) { session[d.key] } ?: saved(ctx).firstOrNull { it.device.key == d.key }?.login

    fun remember(ctx: Context, d: RemoteDevice, login: RemoteLogin, persist: Boolean) {
        synchronized(session) { session[d.key] = login }
        val o = JSONObject().put("name", d.name).put("host", d.host).put("port", d.port).put("fm", d.fmPlus).put("manual", d.manual)
        if (persist) o.put("user", login.user).put("pass", login.password)
        prefs(ctx).edit().putString(d.key, o.toString()).apply()
    }

    fun forget(ctx: Context, d: RemoteDevice) {
        synchronized(session) { session.remove(d.key) }
        prefs(ctx).edit().remove(d.key).apply()
    }
}

/** Collegamento FTP verso un altro dispositivo. */
object RemoteFtp {

    fun connect(d: RemoteDevice, login: RemoteLogin): FTPClient {
        val c = FTPClient()
        c.controlEncoding = "UTF-8"
        c.connectTimeout = 8000
        c.setDataTimeout(Duration.ofSeconds(30))
        try {
            c.connect(d.host, d.port)
        } catch (e: IOException) {
            throw IOException("${d.name} non risponde. Controlla che sia sulla stessa rete e che il servizio sia attivo.")
        }
        if (!FTPReply.isPositiveCompletion(c.replyCode)) { safeClose(c); throw IOException("${d.name} ha rifiutato la connessione") }
        try { c.sendCommand("OPTS UTF8 ON") } catch (_: Exception) { }
        val user = login.user.ifBlank { "anonymous" }
        if (!c.login(user, login.password)) { safeClose(c); throw IOException("Nome utente o password errati") }
        c.soTimeout = 30000
        c.enterLocalPassiveMode()
        c.setFileType(FTP.BINARY_FILE_TYPE)
        return c
    }

    fun safeClose(c: FTPClient) {
        try { if (c.isConnected) c.logout() } catch (_: Exception) { }
        try { if (c.isConnected) c.disconnect() } catch (_: Exception) { }
    }

    fun list(c: FTPClient, path: String): List<RemoteItem> {
        val files = c.listFiles(path) ?: throw IOException("Impossibile leggere la cartella")
        if (!FTPReply.isPositiveCompletion(c.replyCode) && files.isEmpty() && c.replyCode >= 400) throw IOException("Impossibile leggere la cartella (${c.replyCode})")
        return files.filter { it != null && it.name != "." && it.name != ".." }.map {
            val p = join(path, it.name)
            RemoteItem(it.name, p, it.isDirectory, if (it.isDirectory) 0 else it.size, it.timestamp?.timeInMillis ?: 0)
        }.sortedWith(compareBy<RemoteItem> { !it.isDir }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    fun join(dir: String, name: String) = if (dir.endsWith("/")) dir + name else "$dir/$name"
    fun parent(path: String): String = path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
}

/** Sessione di navigazione: una connessione tenuta aperta, un comando alla volta. */
class RemoteSession(val device: RemoteDevice, val login: RemoteLogin) {
    private val mutex = Mutex()
    private var client: FTPClient? = null

    private suspend fun <T> use(block: (FTPClient) -> T): T = mutex.withLock {
        withContext(Dispatchers.IO) {
            val c = client?.takeIf { it.isConnected && try { it.sendNoOp() } catch (_: Exception) { false } }
                ?: RemoteFtp.connect(device, login).also { client = it }
            try { block(c) } catch (e: IOException) {
                // riprova una volta con una connessione nuova
                RemoteFtp.safeClose(c); client = null
                val c2 = RemoteFtp.connect(device, login).also { client = it }
                block(c2)
            }
        }
    }

    suspend fun list(path: String) = use { RemoteFtp.list(it, path) }
    suspend fun mkdir(path: String) = use { if (!it.makeDirectory(path)) throw IOException("Impossibile creare la cartella") }
    suspend fun rename(from: String, to: String) = use { if (!it.rename(from, to)) throw IOException("Impossibile rinominare") }
    suspend fun delete(items: List<RemoteItem>) = use { c -> items.forEach { deleteRec(c, it) } }

    private fun deleteRec(c: FTPClient, it: RemoteItem) {
        if (it.isDir) {
            RemoteFtp.list(c, it.path).forEach { ch -> deleteRec(c, ch) }
            if (!c.removeDirectory(it.path)) throw IOException("Impossibile eliminare ${it.name}")
        } else if (!c.deleteFile(it.path)) throw IOException("Impossibile eliminare ${it.name}")
    }

    fun close() {
        val c = client ?: return
        client = null
        Thread { RemoteFtp.safeClose(c) }.start()
    }
}

/** Trasferimenti tra questo telefono e un altro dispositivo, con totali in [Jobs] e file singoli in [Transfers]. */
object RemoteOps {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Aumenta quando un trasferimento finisce: la schermata remota ricarica la cartella. */
    private val _changed = MutableStateFlow(0)
    val changed: StateFlow<Int> = _changed

    private fun launch(title: String, block: suspend (JobTracker) -> String?) {
        val tracker = Jobs.begin(title)
        val j = scope.launch(start = CoroutineStart.LAZY) {
            var msg: String? = null
            try {
                msg = block(tracker)
            } catch (e: kotlinx.coroutines.CancellationException) {
                msg = "Trasferimento annullato"
            } catch (e: Exception) {
                AppLog.e("Rete", "$title non riuscito", e)
                msg = "Errore: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                tracker.finish(msg)
            }
            _changed.value++
            FileOps.notifyChanged()
            if (msg != null) FileOps.post(msg)
        }
        tracker.onCancel = { j.cancel() }
        j.start()
    }

    /** Una connessione che si può rifare se cade. */
    private class Conn(private val d: RemoteDevice, private val login: RemoteLogin) {
        private var c: FTPClient? = null
        fun get(): FTPClient = c ?: RemoteFtp.connect(d, login).also { c = it }
        fun close() { c?.let { RemoteFtp.safeClose(it) }; c = null }
    }

    /** Se il collegamento cade, ci riprova (con una connessione nuova) prima di arrendersi. */
    private suspend fun <T> retry(conn: Conn, job: JobTracker, block: suspend (FTPClient) -> T): T {
        var attempt = 1
        while (true) {
            try {
                return block(conn.get())
            } catch (e: IOException) {
                if (attempt >= 4) throw e
                AppLog.w("Rete", "Collegamento interrotto, riprovo ($attempt): ${e.message}")
                conn.close()
                job.restartFile()
                delay(2000L * attempt)
                attempt++
            }
        }
    }

    private class Entry(val item: RemoteItem, val children: List<Entry>)

    private suspend fun scan(c: FTPClient, item: RemoteItem): Entry {
        if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
        return Entry(item, if (item.isDir) RemoteFtp.list(c, item.path).map { scan(c, it) } else emptyList())
    }

    private fun bytesOf(e: Entry): Long = if (e.item.isDir) e.children.sumOf { bytesOf(it) } else e.item.size.coerceAtLeast(0)
    private fun filesOf(e: Entry): Int = if (e.item.isDir) e.children.sumOf { filesOf(it) } else 1

    /** Scarica file e cartelle dal dispositivo nella cartella [dest] del telefono. */
    fun download(d: RemoteDevice, login: RemoteLogin, items: List<RemoteItem>, dest: File, done: ((List<File>) -> Unit)? = null) =
        launch("Download in corso") { job ->
            val conn = Conn(d, login)
            val out = ArrayList<File>()
            try {
                job.file("Calcolo dei file…", 0)
                val tree = retry(conn, job) { c -> items.map { scan(c, it) } }
                job.totals(tree.sumOf { bytesOf(it) }, tree.sumOf { filesOf(it) })
                for (e in tree) out += downloadRec(conn, d, e, dest, job)
            } finally { conn.close() }
            out.forEach { Net.scan(it) }
            if (done != null) { withContext(Dispatchers.Main) { done(out) }; null }
            else if (items.size == 1) "Scaricato «${items[0].name}» da ${d.name}" else "Scaricati ${items.size} elementi da ${d.name}"
        }

    private suspend fun downloadRec(conn: Conn, d: RemoteDevice, e: Entry, dest: File, job: JobTracker): File {
        if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
        val item = e.item
        if (item.isDir) {
            val dir = uniqueFile(dest, item.name)
            if (!dir.mkdirs()) throw IOException("Impossibile creare ${item.name}")
            e.children.forEach { downloadRec(conn, d, it, dir, job) }
            return dir
        }
        val target = uniqueFile(dest, item.name)
        val part = File(dest, ".${target.name}.part")
        job.file(item.name, item.size)
        retry(conn, job) { c ->
            job.gate()
            val h = Transfers.begin(item.name, "Rete", true, d.name, item.size)
            try {
                val input = c.retrieveFileStream(item.path) ?: throw IOException("Impossibile scaricare ${item.name}")
                input.use { ins ->
                    FileOutputStream(part).use { os ->
                        ins.pump(os) { r -> coroutineContext.ensureActive(); job.gate(); h.add(r.toLong()); job.bytes(r.toLong()) }
                    }
                }
                if (!c.completePendingCommand()) throw IOException("Download di ${item.name} non completato")
                if (!part.renameTo(target)) throw IOException("Impossibile salvare ${item.name}")
                if (item.modified > 0) target.setLastModified(item.modified)
                h.end(true)
            } catch (ex: Exception) {
                part.delete()
                h.end(false)
                throw ex
            }
        }
        job.fileDone()
        return target
    }

    /** Invia file e cartelle del telefono nella cartella [remoteDir] del dispositivo. */
    fun upload(d: RemoteDevice, login: RemoteLogin, files: List<File>, remoteDir: String, deleteAfter: Boolean = false) =
        launch(if (deleteAfter) "Spostamento in corso" else "Invio in corso") { job ->
            val conn = Conn(d, login)
            try {
                var bytes = 0L
                var count = 0
                files.forEach { f -> f.walkTopDown().forEach { if (it.isFile) { bytes += it.length(); count++ } } }
                job.totals(bytes, count)
                val existing = retry(conn, job) { c -> RemoteFtp.list(c, remoteDir).map { it.name }.toMutableSet() }
                for (f in files) {
                    val name = freeName(f.name) { it in existing }
                    existing += name
                    uploadRec(conn, d, f, RemoteFtp.join(remoteDir, name), job)
                }
            } finally { conn.close() }
            if (deleteAfter) files.forEach { it.deleteRecursively(); Net.scan(it) }
            val verb = if (deleteAfter) "Spostat" else "Inviat"
            if (files.size == 1) "${verb}o «${files[0].name}» su ${d.name}" else "${verb}i ${files.size} elementi su ${d.name}"
        }

    private suspend fun uploadRec(conn: Conn, d: RemoteDevice, f: File, remote: String, job: JobTracker) {
        if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
        if (f.isDirectory) {
            retry(conn, job) { c -> c.makeDirectory(remote) }
            val children = f.listFiles() ?: throw IOException("Impossibile leggere ${f.name}")
            children.forEach { uploadRec(conn, d, it, RemoteFtp.join(remote, it.name), job) }
            return
        }
        job.file(f.name, f.length())
        retry(conn, job) { c ->
            job.gate()
            val h = Transfers.begin(f.name, "Rete", false, d.name, f.length())
            try {
                val os = c.storeFileStream(remote) ?: throw IOException("${d.name} non accetta il file ${f.name}")
                os.use { out ->
                    FileInputStream(f).use { ins ->
                        ins.pump(out) { r -> coroutineContext.ensureActive(); job.gate(); h.add(r.toLong()); job.bytes(r.toLong()) }
                    }
                }
                if (!c.completePendingCommand()) throw IOException("Invio di ${f.name} non completato")
                h.end(true)
            } catch (e: Exception) {
                h.end(false)
                throw e
            }
        }
        job.fileDone()
    }

    /** Apre un file del dispositivo: lo scarica nella cache e poi lo passa a [open]. */
    fun open(ctx: Context, d: RemoteDevice, login: RemoteLogin, item: RemoteItem, open: (File) -> Unit) {
        val dir = File(ctx.cacheDir, "remote").apply { mkdirs(); listFiles()?.forEach { it.deleteRecursively() } }
        download(d, login, listOf(item), dir) { files -> files.firstOrNull()?.let(open) }
    }
}
