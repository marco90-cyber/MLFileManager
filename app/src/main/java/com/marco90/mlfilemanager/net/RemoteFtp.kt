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
import kotlinx.coroutines.coroutineScope
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.time.Duration
import kotlin.coroutines.coroutineContext

data class RemoteLogin(val user: String, val password: String)

/** Password sbagliata: inutile aspettare o riprovare. */
class LoginException(message: String) : IOException(message)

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
    /** Indirizzi Tailscale comunicati dai server in questa sessione. */
    private val learned = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Secondo indirizzo del dispositivo ("" se non c'è). */
    fun alt(d: RemoteDevice): String =
        learned[d.key] ?: Jobs.app?.let { ctx -> saved(ctx).firstOrNull { it.device.key == d.key }?.device?.alt }?.ifEmpty { null } ?: d.alt

    /** Cambia a mano il secondo indirizzo di un server salvato ("" lo toglie). */
    fun setAlt(ctx: Context, key: String, alt: String) {
        if (alt.isEmpty()) learned.remove(key) else learned[key] = alt
        val o = try { JSONObject(prefs(ctx).getString(key, null) ?: return) } catch (_: Exception) { return }
        prefs(ctx).edit().putString(key, o.put("alt", alt).toString()).apply()
    }

    /** Il server ha detto il suo IP Tailscale: si ricorda, senza toccare un nome scritto a mano. */
    fun learnAlt(d: RemoteDevice, ip: String) {
        if (ip == d.host) return
        val now = alt(d)
        if (now.isNotEmpty() && !Tailscale.isTailscaleIp(now)) return
        learned[d.key] = ip
        Jobs.app?.let { setAlt(it, d.key, ip) }
    }

    data class Saved(val device: RemoteDevice, val login: RemoteLogin?)

    fun saved(ctx: Context): List<Saved> = prefs(ctx).all.mapNotNull { (_, v) ->
        try {
            val o = JSONObject(v as String)
            val d = RemoteDevice(o.getString("name"), o.getString("host"), o.getInt("port"), o.optBoolean("fm"), online = false, manual = o.optBoolean("manual"), alt = o.optString("alt"))
            val login = if (o.has("user")) RemoteLogin(o.getString("user"), o.optString("pass")) else null
            Saved(d, login)
        } catch (_: Exception) { null }
    }

    fun login(ctx: Context, d: RemoteDevice): RemoteLogin? =
        synchronized(session) { session[d.key] } ?: saved(ctx).firstOrNull { it.device.key == d.key }?.login

    fun remember(ctx: Context, d: RemoteDevice, login: RemoteLogin, persist: Boolean) {
        synchronized(session) { session[d.key] = login }
        val o = JSONObject().put("name", d.name).put("host", d.host).put("port", d.port).put("fm", d.fmPlus).put("manual", d.manual).put("alt", alt(d))
        if (persist) o.put("user", login.user).put("pass", login.password)
        prefs(ctx).edit().putString(d.key, o.toString()).apply()
    }

    fun forget(ctx: Context, d: RemoteDevice) {
        synchronized(session) { session.remove(d.key) }
        learned.remove(d.key)
        prefs(ctx).edit().remove(d.key).apply()
    }
}

/** Collegamento FTP verso un altro dispositivo. */
object RemoteFtp {

    /**
     * Si collega al dispositivo: prima con l'indirizzo locale, poi (fuori casa) con quello Tailscale.
     */
    fun connect(d: RemoteDevice, login: RemoteLogin): FTPClient {
        // Dispositivo aggiunto direttamente con l'indirizzo Tailscale
        if (Tailscale.isTailscaleIp(d.host)) Jobs.app?.let { Tailscale.connectAndWait(it) }
        val alt = DeviceStore.alt(d).takeIf { it.isNotEmpty() && it != d.host }
            ?: return open(d, d.host, login, 8000, check = false)
        val local = try {
            // Fuori casa lo stesso IP può essere di un altro apparecchio: la password va solo a un server MLFileManager
            return open(d, d.host, login, 3000, check = !d.fmPlus)
        } catch (e: IOException) { e }
        Jobs.app?.let { Tailscale.connectAndWait(it) }
        return try {
            open(d, alt, login, 10_000, check = false)
        } catch (e: LoginException) {
            throw e
        } catch (e: IOException) {
            if (local is LoginException) throw local
            throw IOException("${d.name} non risponde, né in rete locale né con Tailscale. Controlla che Tailscale sia attivo su entrambi.")
        }
    }

    private fun open(d: RemoteDevice, host: String, login: RemoteLogin, timeout: Int, check: Boolean): FTPClient {
        val c = FTPClient()
        c.controlEncoding = "UTF-8"
        c.connectTimeout = timeout
        c.defaultTimeout = timeout
        c.setDataTimeout(Duration.ofSeconds(30))
        try {
            c.connect(host, d.port)
        } catch (e: IOException) {
            throw IOException("${d.name} non risponde. Controlla che sia sulla stessa rete e che il servizio sia attivo.")
        }
        if (!FTPReply.isPositiveCompletion(c.replyCode) || (check && !c.replyString.startsWith("220 MLFileManager"))) {
            safeClose(c); throw IOException("${d.name} ha rifiutato la connessione")
        }
        c.soTimeout = 30000
        try { c.sendCommand("OPTS UTF8 ON") } catch (_: Exception) { }
        val user = login.user.ifBlank { "anonymous" }
        if (!c.login(user, login.password)) { safeClose(c); throw LoginException("Nome utente o password errati") }
        c.enterLocalPassiveMode()
        c.setFileType(FTP.BINARY_FILE_TYPE)
        if (!d.fmPlus) try {
            if (c.sendCommand("SITE", "TAILSCALE") == 200) {
                val ip = c.replyString.trim().substringAfter(' ').trim()
                if (Tailscale.isTailscaleIp(ip)) DeviceStore.learnAlt(d, ip)
            }
        } catch (_: Exception) { }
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

    private fun launch(title: String, pendingId: Long?, block: suspend (JobTracker) -> String?) {
        val tracker = Jobs.begin(title)
        pendingId?.let { Pending.setRunning(it, true) }
        val j = scope.launch(start = CoroutineStart.LAZY) {
            var msg: String? = null
            try {
                msg = block(tracker)
                pendingId?.let { Pending.remove(it) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                msg = "Trasferimento annullato"
                // Annullato dall'utente: non si ripropone
                pendingId?.let { id -> Pending.list.value.firstOrNull { it.id == id }?.let { Pending.discard(it) } }
            } catch (e: Exception) {
                AppLog.e("Rete", "$title non riuscito", e)
                msg = "Errore: ${e.message ?: e.javaClass.simpleName}" +
                    if (pendingId != null) ". Puoi toccare «Riprendi» nella home" else ""
            } finally {
                pendingId?.let { Pending.setRunning(it, false) }
                tracker.finish(msg)
            }
            _changed.value++
            FileOps.notifyChanged()
            if (msg != null) FileOps.post(msg)
        }
        tracker.onCancel = { j.cancel() }
        j.start()
    }

    /** Una connessione che si può rifare se cade, anche se il server ha cambiato indirizzo. */
    private class Conn(var d: RemoteDevice, private val login: RemoteLogin) {
        private var c: FTPClient? = null
        private var searching = false

        fun get(): FTPClient = c?.takeIf { it.isConnected } ?: RemoteFtp.connect(d, login).also { c = it }

        /** Mentre si aspetta: cerca in rete lo stesso dispositivo (il suo IP può cambiare). */
        fun search() {
            val ctx = Jobs.app ?: return
            if (d.manual) return
            if (!searching) { Discovery.start(ctx); searching = true }
            Discovery.devices.value.firstOrNull { it.key == d.key }?.let { d = it }
        }

        fun stopSearch() { if (searching) { Discovery.stop(); searching = false } }

        fun drop() {
            val old = c ?: return
            c = null
            try { old.disconnect() } catch (_: Exception) { }
        }

        fun close() { stopSearch(); c?.let { RemoteFtp.safeClose(it) }; c = null }
    }

    /**
     * Esegue [block] sul server. Se il server non è raggiungibile e [wait] è vero, resta in attesa
     * finché torna (o si annulla). Se invece risponde ma l'operazione fallisce, dopo alcuni
     * tentativi senza progressi si arrende. [mark] dice fin dove si è arrivati.
     */
    private suspend fun <T> retry(conn: Conn, job: JobTracker, wait: Boolean = true, mark: () -> Long = { 0L }, block: suspend (FTPClient) -> T): T {
        var fails = 0
        var unreachable = 0
        var best = 0L
        while (true) {
            job.gate()
            if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
            val c = try {
                conn.get()
            } catch (e: LoginException) {
                throw e
            } catch (e: IOException) {
                if (!wait && ++unreachable >= 4) throw e
                job.waiting(true)
                conn.search()
                delay(5000)
                continue
            }
            job.waiting(false)
            conn.stopSearch()
            try {
                return block(c)
            } catch (e: IOException) {
                conn.drop()
                if (mark() > best) { best = mark(); fails = 0 }
                if (++fails >= 4) throw e
                AppLog.w("Rete", "Trasferimento interrotto, riprovo ($fails): ${e.message}")
                delay(2000L * fails)
            }
        }
    }

    /** Se per 30 secondi non passa nulla (cavo staccato, Wi-Fi sparito) chiude lo stream, così si riprova. */
    private suspend fun <T> watched(job: JobTracker, stream: java.io.Closeable, block: suspend (alive: () -> Unit) -> T): T = coroutineScope {
        val last = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        var finished = false
        val dog = launch(Dispatchers.IO) {
            try {
                while (true) {
                    delay(2000)
                    if (job.paused) last.set(System.currentTimeMillis())
                    else if (System.currentTimeMillis() - last.get() > 30_000) break
                }
            } finally {
                if (!finished) try { stream.close() } catch (_: Exception) { }
            }
        }
        try {
            block { last.set(System.currentTimeMillis()) }
        } finally {
            finished = true
            dog.cancel()
        }
    }

    /** Dimensione di un file sul server, -1 se non c'è o il server non la dice. */
    private fun remoteSize(c: FTPClient, path: String): Long {
        val code = c.sendCommand("SIZE", path)
        return if (code == 213) c.replyString.trim().substringAfter(' ').trim().toLongOrNull() ?: -1L else -1L
    }

    private class Entry(val item: RemoteItem, val children: List<Entry>)

    private suspend fun scan(c: FTPClient, item: RemoteItem): Entry {
        if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
        return Entry(item, if (item.isDir) RemoteFtp.list(c, item.path).map { scan(c, it) } else emptyList())
    }

    private fun bytesOf(e: Entry): Long = if (e.item.isDir) e.children.sumOf { bytesOf(it) } else e.item.size.coerceAtLeast(0)
    private fun filesOf(e: Entry): Int = if (e.item.isDir) e.children.sumOf { filesOf(it) } else 1

    private fun newPending(d: RemoteDevice, login: RemoteLogin, upload: Boolean, deleteAfter: Boolean, sources: List<String>, items: List<RemoteItem>, dest: String): PendingTransfer {
        // La password si scrive nel trasferimento in sospeso solo se l'utente l'ha già salvata
        val saved = Jobs.app?.let { ctx -> DeviceStore.saved(ctx).any { it.device.key == d.key && it.login != null } } == true
        return PendingTransfer(System.currentTimeMillis(), upload, d, if (saved) login else null, deleteAfter, sources, items, dest)
            .also { Pending.save(it) }
    }

    /** Riprende un trasferimento rimasto a metà. */
    fun resume(ctx: Context, p: PendingTransfer) {
        if (p.id in Pending.running.value) return
        val login = p.login ?: DeviceStore.login(ctx, p.device)
        if (login == null) { FileOps.post("Collegati prima a ${p.device.name}, poi tocca di nuovo «Riprendi»"); return }
        // Se nel frattempo il server è stato ricollegato con un altro indirizzo, si usa quello nuovo
        val device = DeviceStore.saved(ctx).firstOrNull { it.device.key == p.device.key }?.device ?: p.device
        val now = p.copy(device = device)
        Pending.save(now)
        if (now.upload) runUpload(now, login) else runDownload(now, login)
    }

    /** Scarica file e cartelle dal dispositivo nella cartella [dest] del telefono. */
    fun download(d: RemoteDevice, login: RemoteLogin, items: List<RemoteItem>, dest: File, done: ((List<File>) -> Unit)? = null) {
        if (done == null) {
            runDownload(newPending(d, login, false, false, emptyList(), items, dest.absolutePath), login)
            return
        }
        // Apertura di un file: nessuna ripresa e niente attese infinite
        launch("Apertura in corso", null) { job ->
            val conn = Conn(d, login)
            val out = ArrayList<File>()
            try {
                job.totals(items.sumOf { it.size.coerceAtLeast(0) }, items.size)
                for (it in items) {
                    val target = uniqueFile(dest, it.name)
                    fetch(conn, job, Entry(it, emptyList()), target, File(dest, ".${target.name}.part"), wait = false)
                    out += target
                }
            } finally { conn.close() }
            withContext(Dispatchers.Main) { done(out) }
            null
        }
    }

    private fun runDownload(start: PendingTransfer, login: RemoteLogin) =
        launch("Download in corso", start.id) { job ->
            var p = start
            val dest = File(p.dest)
            val conn = Conn(p.device, login)
            try {
                job.file("Calcolo dei file…", 0)
                val tree = retry(conn, job) { c -> p.items.map { scan(c, it) } }
                job.totals(tree.sumOf { bytesOf(it) }, tree.sumOf { filesOf(it) })
                if (!dest.isDirectory && !dest.mkdirs()) throw IOException("La cartella di destinazione non c'è più")
                // I nomi si decidono una volta sola: riprendendo si continua negli stessi
                val names = p.names ?: run {
                    val used = HashSet<String>()
                    p.items.map { item -> freeName(item.name) { it in used || File(dest, it).exists() }.also { used += it } }
                }
                if (p.names == null) { p = p.copy(names = names); Pending.save(p) }
                val journal = Pending.journal(p.id)
                tree.forEachIndexed { i, e -> downloadRec(conn, job, p.id, journal, e, File(dest, names[i])) }
            } finally { conn.close() }
            p.names?.forEach { Net.scan(File(dest, it)) }
            if (p.items.size == 1) "Scaricato «${p.items[0].name}» da ${p.device.name}" else "Scaricati ${p.items.size} elementi da ${p.device.name}"
        }

    private suspend fun downloadRec(conn: Conn, job: JobTracker, id: Long, journal: Set<String>, e: Entry, target: File) {
        if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
        if (e.item.isDir) {
            if (!target.isDirectory && !target.mkdirs()) throw IOException("Impossibile creare ${target.name}")
            e.children.forEach { downloadRec(conn, job, id, journal, it, File(target, it.item.name)) }
            return
        }
        val key = "D ${e.item.path}"
        if (key in journal && target.isFile && target.length() == e.item.size) {
            job.skip(e.item.name, e.item.size, 1)
            return
        }
        // Un file con lo stesso nome comparso nel frattempo non si sovrascrive
        val real = if (target.exists()) uniqueFile(target.parentFile!!, target.name) else target
        fetch(conn, job, e, real, File(target.parentFile, ".${target.name}.$id.part"), wait = true)
        Pending.note(id, key)
    }

    /** Scarica un file nel parziale [part], continuando da dove era arrivato. */
    private suspend fun fetch(conn: Conn, job: JobTracker, e: Entry, target: File, part: File, wait: Boolean) {
        val item = e.item
        job.file(item.name, item.size)
        retry(conn, job, wait, mark = { part.length() }) { c ->
            if (part.length() > item.size) part.delete()
            val offset = part.length()
            job.at(offset)
            val h = Transfers.begin(item.name, "Rete", true, conn.d.name, item.size - offset)
            try {
                if (offset < item.size || item.size == 0L) {
                    c.restartOffset = offset
                    val input = c.retrieveFileStream(item.path) ?: throw IOException("Impossibile scaricare ${item.name}")
                    watched(job, input) { alive ->
                        input.use { ins ->
                            FileOutputStream(part, offset > 0).use { os ->
                                ins.pump(os) { r ->
                                    coroutineContext.ensureActive(); job.gate(); alive()
                                    h.add(r.toLong()); job.bytes(r.toLong())
                                }
                            }
                        }
                    }
                    if (!c.completePendingCommand()) throw IOException("Download di ${item.name} non completato")
                }
                if (part.length() < item.size) throw IOException("Download di ${item.name} incompleto")
                if (!part.renameTo(target)) throw IOException("Impossibile salvare ${item.name}")
                if (item.modified > 0) target.setLastModified(item.modified)
                h.end(true)
            } catch (ex: Exception) {
                h.end(false)
                // Senza ripresa il file a metà non serve
                if (!wait) part.delete()
                throw ex
            }
        }
        job.fileDone()
    }

    /** Invia file e cartelle del telefono nella cartella [remoteDir] del dispositivo. */
    fun upload(d: RemoteDevice, login: RemoteLogin, files: List<File>, remoteDir: String, deleteAfter: Boolean = false) =
        runUpload(newPending(d, login, true, deleteAfter, files.map { it.absolutePath }, emptyList(), remoteDir), login)

    private fun runUpload(start: PendingTransfer, login: RemoteLogin) =
        launch(if (start.deleteAfter) "Spostamento in corso" else "Invio in corso", start.id) { job ->
            var p = start
            val files = p.sources.map { File(it) }
            files.firstOrNull { !it.exists() }?.let { throw IOException("«${it.name}» non c'è più sul telefono") }
            val conn = Conn(p.device, login)
            // File arrivati per intero: in uno spostamento si cancellano solo questi
            val sent = ArrayList<File>()
            try {
                var bytes = 0L
                var count = 0
                files.forEach { f -> f.walkTopDown().forEach { if (it.isFile) { bytes += it.length(); count++ } } }
                job.totals(bytes, count)
                val names = p.names ?: retry(conn, job) { c ->
                    val existing = RemoteFtp.list(c, p.dest).map { it.name }.toMutableSet()
                    files.map { f -> freeName(f.name) { it in existing }.also { existing += it } }
                }
                if (p.names == null) { p = p.copy(names = names); Pending.save(p) }
                val journal = Pending.journal(p.id)
                files.forEachIndexed { i, f -> uploadRec(conn, job, p.id, journal, f, RemoteFtp.join(p.dest, names[i]), sent) }
            } finally { conn.close() }
            if (p.deleteAfter) {
                sent.forEach { it.delete(); Net.scan(it) }
                // Poi le cartelle rimaste vuote (file aggiunti nel frattempo restano dove sono)
                files.filter { it.isDirectory }.forEach { root -> root.walkBottomUp().filter { it.isDirectory }.forEach { it.delete() } }
            }
            val verb = if (p.deleteAfter) "Spostat" else "Inviat"
            if (files.size == 1) "${verb}o «${files[0].name}» su ${p.device.name}" else "${verb}i ${files.size} elementi su ${p.device.name}"
        }

    private suspend fun uploadRec(conn: Conn, job: JobTracker, id: Long, journal: Set<String>, f: File, remote: String, sent: MutableList<File>) {
        if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
        if (f.isDirectory) {
            retry(conn, job) { c -> c.makeDirectory(remote) }
            val children = f.listFiles() ?: throw IOException("Impossibile leggere ${f.name}")
            children.forEach { uploadRec(conn, job, id, journal, it, RemoteFtp.join(remote, it.name), sent) }
            return
        }
        val length = f.length()
        if ("D $remote" in journal && retry(conn, job) { c -> remoteSize(c, remote) } == length) {
            job.skip(f.name, length, 1)
            sent += f
            return
        }
        var started = "S $remote" in journal
        var reached = 0L
        var noResume = false
        job.file(f.name, length)
        retry(conn, job, mark = { reached }) { c ->
            var offset = if (started && !noResume) remoteSize(c, remote) else 0L
            if (offset < 0 || offset > length) offset = 0
            reached = offset
            job.at(offset)
            val h = Transfers.begin(f.name, "Rete", false, conn.d.name, length - offset)
            try {
                if (offset < length || length == 0L) {
                    c.restartOffset = offset
                    val os = c.storeFileStream(remote) ?: run {
                        noResume = offset > 0 // server senza ripresa: il prossimo tentativo riparte da capo
                        throw IOException("${conn.d.name} non accetta il file ${f.name}")
                    }
                    if (!started) { Pending.note(id, "S $remote"); started = true }
                    watched(job, os) { alive ->
                        os.use { out ->
                            FileInputStream(f).use { ins ->
                                var left = offset
                                while (left > 0) {
                                    val n = ins.skip(left)
                                    if (n <= 0) throw IOException("Impossibile leggere ${f.name}")
                                    left -= n
                                }
                                ins.pump(out) { r ->
                                    coroutineContext.ensureActive(); job.gate(); alive()
                                    h.add(r.toLong()); job.bytes(r.toLong())
                                }
                            }
                        }
                    }
                    if (!c.completePendingCommand()) throw IOException("Invio di ${f.name} non completato")
                    val arrived = remoteSize(c, remote)
                    if (arrived >= 0 && arrived != length) throw IOException("Invio di ${f.name} incompleto")
                }
                h.end(true)
            } catch (e: Exception) {
                h.end(false)
                throw e
            }
        }
        Pending.note(id, "D $remote")
        sent += f
        job.fileDone()
    }

    /** Apre un file del dispositivo: lo scarica nella cache e poi lo passa a [open]. */
    fun open(ctx: Context, d: RemoteDevice, login: RemoteLogin, item: RemoteItem, open: (File) -> Unit) {
        val dir = File(ctx.cacheDir, "remote").apply { mkdirs(); listFiles()?.forEach { it.deleteRecursively() } }
        download(d, login, listOf(item), dir) { files -> files.firstOrNull()?.let(open) }
    }
}
