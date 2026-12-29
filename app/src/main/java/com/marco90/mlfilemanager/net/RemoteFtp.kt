package com.marco90.mlfilemanager.net

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.marco90.mlfilemanager.data.AppLog
import com.marco90.mlfilemanager.data.Archives
import com.marco90.mlfilemanager.data.FileOps
import com.marco90.mlfilemanager.data.JobTracker
import com.marco90.mlfilemanager.data.Jobs
import com.marco90.mlfilemanager.data.freeName
import com.marco90.mlfilemanager.data.pump
import com.marco90.mlfilemanager.data.uniqueFile
import com.marco90.mlfilemanager.data.whatLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.lingala.zip4j.model.enums.CompressionLevel
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.time.Duration
import kotlin.coroutines.coroutineContext

data class RemoteLogin(val user: String, val password: String)

/** Dispositivo e credenziali come si salvano su disco (server salvati e trasferimenti in sospeso). */
internal fun deviceToJson(d: RemoteDevice, login: RemoteLogin?): JSONObject {
    val o = JSONObject().put("name", d.name).put("host", d.host).put("port", d.port)
        .put("fm", d.fmPlus).put("manual", d.manual).put("alt", d.alt).put("id", d.id)
    login?.let { o.put("user", it.user).put("pass", it.password) }
    return o
}

internal fun deviceFrom(o: JSONObject) = RemoteDevice(
    o.getString("name"), o.getString("host"), o.getInt("port"), o.optBoolean("fm"),
    online = false, manual = o.optBoolean("manual"), alt = o.optString("alt"), id = o.optString("id")
)

internal fun loginFrom(o: JSONObject) = if (o.has("user")) RemoteLogin(o.getString("user"), o.optString("pass")) else null

/** Password sbagliata: inutile aspettare o riprovare. */
class LoginException(message: String) : IOException(message)

/** Il server è in sola lettura: inutile riprovare finché non si cambia l'opzione là. */
class ReadOnlyException(name: String) : IOException("$name è in sola lettura: arresta il servizio sul server, spegni «Sola lettura» e riavvialo")

data class RemoteItem(val name: String, val path: String, val isDir: Boolean, val size: Long, val modified: Long)

/** Elementi copiati da un altro dispositivo, da incollare in una cartella del telefono. */
data class RemoteClipData(val device: RemoteDevice, val login: RemoteLogin, val items: List<RemoteItem>, val cut: Boolean = false)

object RemoteClip {
    var value by mutableStateOf<RemoteClipData?>(null)
}

/** Dispositivi salvati con le credenziali (solo su questo telefono). */
object DeviceStore {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("devices", Context.MODE_PRIVATE)
    private val session = HashMap<String, RemoteLogin>()
    /** Aumenta a ogni modifica: gli elenchi dei server salvati si aggiornano da soli. */
    var version by mutableIntStateOf(0)
        private set

    /** Indirizzi Tailscale comunicati dai server in questa sessione. */
    private val learned = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Secondo indirizzo del dispositivo ("" se non c'è). */
    fun alt(d: RemoteDevice): String =
        learned[d.key] ?: Jobs.app?.let { ctx -> saved(ctx).firstOrNull { it.device.key == d.key }?.device?.alt }?.ifEmpty { null } ?: d.alt

    private fun write(ctx: Context, d: RemoteDevice, login: RemoteLogin?) {
        prefs(ctx).edit().putString(d.key, deviceToJson(d, login).toString()).apply()
        version++
    }

    /** Il dispositivo com'è salvato adesso (indirizzo e nome possono essere stati modificati). */
    fun current(ctx: Context, d: RemoteDevice): RemoteDevice = saved(ctx).firstOrNull { it.device.key == d.key }?.device ?: d

    /** Salva le modifiche a un server: resta lo stesso server, anche per i trasferimenti in sospeso. */
    fun update(ctx: Context, old: RemoteDevice, new: RemoteDevice, login: RemoteLogin?, persist: Boolean) {
        val d = new.copy(id = old.key)
        synchronized(session) { if (login == null) session.remove(d.key) else session[d.key] = login }
        if (d.alt.isEmpty()) learned.remove(d.key) else learned[d.key] = d.alt
        write(ctx, d, login.takeIf { persist })
        RemoteClip.value?.let { if (it.device.key == d.key) RemoteClip.value = it.copy(device = d, login = login ?: it.login) }
    }

    /** Cambia il secondo indirizzo di un server ("" lo toglie). */
    fun setAlt(ctx: Context, key: String, alt: String) {
        if (alt.isEmpty()) learned.remove(key) else learned[key] = alt
        val o = try { JSONObject(prefs(ctx).getString(key, null) ?: return) } catch (_: Exception) { return }
        if (o.optString("alt") == alt) return
        prefs(ctx).edit().putString(key, o.put("alt", alt).toString()).apply()
        version++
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
            Saved(deviceFrom(o), loginFrom(o))
        } catch (_: Exception) { null }
    }

    fun login(ctx: Context, d: RemoteDevice): RemoteLogin? =
        synchronized(session) { session[d.key] } ?: saved(ctx).firstOrNull { it.device.key == d.key }?.login

    fun remember(ctx: Context, d: RemoteDevice, login: RemoteLogin, persist: Boolean) {
        synchronized(session) { session[d.key] = login }
        write(ctx, d.copy(alt = alt(d)), login.takeIf { persist })
    }

    fun forget(ctx: Context, d: RemoteDevice) {
        synchronized(session) { session.remove(d.key) }
        learned.remove(d.key)
        prefs(ctx).edit().remove(d.key).apply()
        version++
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

    /** L'errore per un comando appena rifiutato: dice se il server è in sola lettura, altrimenti [text] e la risposta del server. */
    fun refused(c: FTPClient, text: String, name: String = "Il server"): IOException {
        val answer = c.replyString.orEmpty().trim()
        return if (c.replyCode == 550 && "read-only" in answer) ReadOnlyException(name)
        else IOException(if (answer.isEmpty()) text else "$text ($answer)")
    }

    fun list(c: FTPClient, path: String): List<RemoteItem> {
        val files = c.listFiles(path) ?: throw IOException("Impossibile leggere la cartella")
        if (!FTPReply.isPositiveCompletion(c.replyCode) && files.isEmpty() && c.replyCode >= 400) throw IOException("Impossibile leggere la cartella (${c.replyCode})")
        return files.filter { it != null && it.name != "." && it.name != ".." }.map {
            val p = join(path, it.name)
            RemoteItem(it.name, p, it.isDirectory, if (it.isDirectory) 0 else it.size, it.timestamp?.timeInMillis ?: 0)
        }.sortedWith(compareBy<RemoteItem> { !it.isDir }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    /** I nomi già presenti in una cartella. */
    fun names(c: FTPClient, dir: String): Set<String> = list(c, dir).mapTo(HashSet()) { it.name }

    /** Elimina un file, o una cartella con tutto il contenuto. */
    fun delete(c: FTPClient, item: RemoteItem) {
        if (item.isDir) list(c, item.path).forEach { delete(c, it) }
        val ok = if (item.isDir) c.removeDirectory(item.path) else c.deleteFile(item.path)
        if (!ok) throw refused(c, "Impossibile eliminare ${item.name}")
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
    suspend fun mkdir(path: String) = use { if (!it.makeDirectory(path)) throw RemoteFtp.refused(it, "Impossibile creare la cartella") }
    suspend fun rename(from: String, to: String) = use { if (!it.rename(from, to)) throw RemoteFtp.refused(it, "Impossibile rinominare") }
    suspend fun delete(items: List<RemoteItem>) = use { c -> items.forEach { RemoteFtp.delete(c, it) } }

    /** Scarica un file intero in [target] (usato per le foto da sfogliare). */
    suspend fun fetch(path: String, target: File) = use { c ->
        val part = File(target.parentFile, target.name + ".part")
        try {
            val ok = FileOutputStream(part).use { c.retrieveFile(path, it) }
            if (!ok || !part.renameTo(target)) throw IOException("Impossibile scaricare il file")
        } finally { part.delete() }
    }

    /** Scrive [local] al posto di [path]: prima con un nome provvisorio, così un invio a metà non rovina l'originale. */
    suspend fun replaceFile(local: File, path: String) = use { c ->
        val temp = "$path.mlpart"
        val ok = FileInputStream(local).use { c.storeFile(temp, it) }
        if (!ok) throw RemoteFtp.refused(c, "Il server non accetta il file")
        if (!c.rename(temp, path)) {
            c.deleteFile(path)
            if (!c.rename(temp, path)) throw IOException("Il file è rimasto sul server come ${temp.substringAfterLast('/')}")
        }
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

        /** Mentre si aspetta: riprende l'indirizzo salvato (può essere stato modificato) e cerca in rete lo stesso dispositivo. */
        fun search() {
            val ctx = Jobs.app ?: return
            d = DeviceStore.current(ctx, d)
            if (d.manual) return
            if (!searching) { Discovery.start(ctx); searching = true }
            Discovery.devices.value.firstOrNull { it.key == d.key }?.let { d = it.copy(name = d.name, alt = d.alt, id = d.id) }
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
            coroutineContext.ensureActive()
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
            } catch (e: ReadOnlyException) {
                throw e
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
        coroutineContext.ensureActive()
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
        // Prima le credenziali salvate: possono essere state cambiate dopo l'interruzione
        val login = DeviceStore.login(ctx, p.device) ?: p.login
        if (login == null) { FileOps.post("Collegati prima a ${p.device.name}, poi tocca di nuovo «Riprendi»"); return }
        // Se nel frattempo il server è stato ricollegato con un altro indirizzo, si usa quello nuovo
        val device = DeviceStore.saved(ctx).firstOrNull { it.device.key == p.device.key }?.device ?: p.device
        val now = p.copy(device = device)
        Pending.save(now)
        if (now.upload) runUpload(now, login) else runDownload(now, login)
    }

    /** Scarica file e cartelle dal dispositivo nella cartella [dest] del telefono. */
    fun download(d: RemoteDevice, login: RemoteLogin, items: List<RemoteItem>, dest: File, move: Boolean = false, done: ((List<File>) -> Unit)? = null) {
        if (done == null) {
            runDownload(newPending(d, login, false, move, emptyList(), items, dest.absolutePath), login)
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
                // Spostamento: si cancella dal server solo dopo che tutto è arrivato per intero
                val left = if (p.deleteAfter) retry(conn, job) { c -> removeSent(c, tree) } else 0
                p.names?.forEach { Net.scan(File(dest, it)) }
                val what = whatLabel(p.items.size, p.items.firstOrNull()?.name)
                (if (p.deleteAfter) "Spostamento di $what da ${p.device.name} completato" else "Download di $what da ${p.device.name} completato") + leftNote(left)
            } finally { conn.close() }
        }

    private suspend fun downloadRec(conn: Conn, job: JobTracker, id: Long, journal: Set<String>, e: Entry, target: File) {
        coroutineContext.ensureActive()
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
                val (bytes, count) = FileOps.measure(files)
                job.totals(bytes, count)
                val names = p.names ?: retry(conn, job) { c ->
                    val existing = RemoteFtp.names(c, p.dest).toMutableSet()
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
        coroutineContext.ensureActive()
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
                        throw RemoteFtp.refused(c, "${conn.d.name} non accetta il file ${f.name}", conn.d.name)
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

    // ---------- Operazioni che passano dal telefono ----------

    /** Ricarica le schermate del server. */
    fun notifyChanged() { _changed.value++ }

    private fun leftNote(left: Int) = if (left == 0) "" else ". Sul server restano le cartelle, ormai senza i file trasferiti"

    /**
     * Cancella dal server i file di [tree] già trasferiti, poi le cartelle rimaste vuote.
     * RMD cancellerebbe anche i file nascosti che il server non elenca (e che non sono stati copiati):
     * per questo si usa SITE RMEMPTY, che toglie solo cartelle davvero vuote. Restituisce le cartelle rimaste.
     */
    private fun removeSent(c: FTPClient, tree: List<Entry>): Int {
        var left = 0
        fun walk(e: Entry) {
            if (e.item.isDir) {
                e.children.forEach { walk(it) }
                if (c.sendCommand("SITE", "RMEMPTY ${e.item.path}") != 200) left++
            } else if (!c.deleteFile(e.item.path) && remoteSize(c, e.item.path) >= 0) {
                throw IOException("Impossibile eliminare ${e.item.name} dal server")
            }
        }
        tree.forEach { walk(it) }
        return left
    }

    private fun cacheDir(name: String) = File(Jobs.app!!.cacheDir, name).apply { mkdirs() }

    /** Operazione con una cartella temporanea nella cache, cancellata alla fine. */
    private fun work(title: String, block: suspend (JobTracker, File, Long) -> String?) =
        launch(title, null) { job ->
            val id = System.currentTimeMillis()
            val dir = cacheDir("remote_work/$id")
            try { block(job, dir, id) } finally { dir.deleteRecursively(); Pending.remove(id) }
        }

    private fun safeName(name: String): String {
        if (name == "." || name == ".." || '/' in name) throw IOException("Nome non valido: $name")
        return name
    }

    /** Scarica [items] in [dir]; restituisce l'albero del server e i file arrivati. */
    private suspend fun grab(conn: Conn, job: JobTracker, id: Long, dir: File, items: List<RemoteItem>): Pair<List<Entry>, List<File>> {
        job.file("Calcolo dei file…", 0)
        val tree = retry(conn, job) { c -> items.map { scan(c, it) } }
        job.restart(tree.sumOf { bytesOf(it) }, tree.sumOf { filesOf(it) })
        val files = tree.map { e ->
            val target = uniqueFile(dir, safeName(e.item.name))
            downloadRec(conn, job, id, emptySet(), e, target)
            target
        }
        return tree to files
    }

    private suspend fun put(conn: Conn, job: JobTracker, id: Long, files: List<File>, remoteDir: String, names: List<String>) {
        val (bytes, count) = FileOps.measure(files)
        job.restart(bytes, count)
        val sent = ArrayList<File>()
        files.forEachIndexed { i, f -> uploadRec(conn, job, id, emptySet(), f, RemoteFtp.join(remoteDir, names[i]), sent) }
    }

    private suspend fun remove(conn: Conn, job: JobTracker, items: List<RemoteItem>) {
        if (items.isNotEmpty()) retry(conn, job) { c -> items.forEach { RemoteFtp.delete(c, it) } }
    }

    /** Scarica nella cache file e cartelle per condividerli o aprirli con un'altra app. */
    fun fetchFor(d: RemoteDevice, login: RemoteLogin, items: List<RemoteItem>, then: (List<File>) -> Unit) {
        launch("Preparazione", null) { job ->
            val id = System.currentTimeMillis()
            val dir = cacheDir("remote_share").apply { deleteRecursively(); mkdirs() }
            val conn = Conn(d, login)
            try {
                val (_, files) = grab(conn, job, id, dir, items)
                withContext(Dispatchers.Main) { then(files) }
            } finally { conn.close(); Pending.remove(id) }
            null
        }
    }

    /**
     * Copia (o sposta, con [cut]) elementi di un server in una cartella di un server, anche lo stesso,
     * passando dal telefono. [replace]: elementi della destinazione da togliere prima.
     */
    fun transfer(
        src: RemoteDevice, srcLogin: RemoteLogin, items: List<RemoteItem>,
        dst: RemoteDevice, dstLogin: RemoteLogin, dstDir: String, names: List<String>, cut: Boolean, replace: List<RemoteItem>,
    ) = work(if (cut) "Spostamento in corso" else "Copia in corso") { job, dir, id ->
        val from = Conn(src, srcLogin)
        val to = Conn(dst, dstLogin)
        try {
            val (tree, files) = grab(from, job, id, dir, items)
            remove(to, job, replace)
            put(to, job, id, files, dstDir, names)
            val left = if (cut) retry(from, job) { c -> removeSent(c, tree) } else 0
            (if (cut) "Spostamento completato" else "Copia completata") + leftNote(left)
        } finally { from.close(); to.close() }
    }

    /** Sposta all'interno dello stesso server (basta rinominare). */
    fun moveOnServer(d: RemoteDevice, login: RemoteLogin, items: List<RemoteItem>, dstDir: String, names: List<String>, replace: List<RemoteItem>) =
        launch("Spostamento in corso", null) { job ->
            val conn = Conn(d, login)
            try {
                remove(conn, job, replace)
                items.forEachIndexed { i, it ->
                    retry(conn, job, wait = false) { c ->
                        if (!c.rename(it.path, RemoteFtp.join(dstDir, names[i]))) throw IOException("Impossibile spostare ${it.name}")
                    }
                }
                "Spostamento completato"
            } finally { conn.close() }
        }

    /** Crea uno ZIP sul server: i file passano dal telefono. */
    fun zip(
        d: RemoteDevice, login: RemoteLogin, items: List<RemoteItem>, remoteDir: String, name: String,
        level: CompressionLevel, password: String?, compatible: Boolean,
    ) = work("Compressione sul server") { job, dir, id ->
        val conn = Conn(d, login)
        try {
            val (_, files) = grab(conn, job, id, File(dir, "in").apply { mkdirs() }, items)
            val out = File(dir, safeName(name))
            job.restart(0, 0)
            FileOps.zipTo(out, files, job, level, password, compatible)
            val free = retry(conn, job) { c ->
                val existing = RemoteFtp.names(c, remoteDir)
                freeName(name) { it in existing }
            }
            put(conn, job, id, listOf(out), remoteDir, listOf(free))
            "Creato «$free» su ${d.name}"
        } finally { conn.close() }
    }

    /** Estrae un archivio del server in una nuova cartella accanto: i file passano dal telefono. */
    fun extractOnServer(d: RemoteDevice, login: RemoteLogin, item: RemoteItem, remoteDir: String) =
        work("Estrazione sul server") { job, dir, id ->
            val conn = Conn(d, login)
            try {
                val (_, files) = grab(conn, job, id, File(dir, "in").apply { mkdirs() }, listOf(item))
                val out = File(dir, Archives.baseName(files[0]))
                job.restart(0, 0)
                val result = Archives.extractNow(Jobs.app!!, files[0], out, job)
                val name = retry(conn, job) { c ->
                    val existing = RemoteFtp.names(c, remoteDir)
                    freeName(out.name) { it in existing }
                }
                put(conn, job, id, listOf(out), remoteDir, listOf(name))
                "$result (sul server: «$name»)"
            } finally { conn.close() }
        }

    /** Apre un file del dispositivo: lo scarica nella cache e poi lo passa a [open]. */
    fun open(ctx: Context, d: RemoteDevice, login: RemoteLogin, item: RemoteItem, open: (File) -> Unit) {
        val dir = File(ctx.cacheDir, "remote").apply { mkdirs(); listFiles()?.forEach { it.deleteRecursively() } }
        download(d, login, listOf(item), dir) { files -> files.firstOrNull()?.let(open) }
    }
}
