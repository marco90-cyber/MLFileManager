package com.marco90.mlfilemanager.backup

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.marco90.mlfilemanager.data.AppLog
import com.marco90.mlfilemanager.data.JobTracker
import com.marco90.mlfilemanager.data.Jobs
import com.marco90.mlfilemanager.data.Kind
import com.marco90.mlfilemanager.data.ROOT
import com.marco90.mlfilemanager.data.Volumes
import com.marco90.mlfilemanager.data.formatSize
import com.marco90.mlfilemanager.data.kindOf
import com.marco90.mlfilemanager.data.numberedName
import com.marco90.mlfilemanager.data.pump
import com.marco90.mlfilemanager.net.Discovery
import com.marco90.mlfilemanager.net.LoginException
import com.marco90.mlfilemanager.net.Net
import com.marco90.mlfilemanager.net.RemoteFtp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.apache.commons.net.ftp.FTPClient
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.coroutineContext

/**
 * Backup a senso unico, telefono -> destinazione. Non cancella e non sovrascrive nulla:
 * né sul telefono né sulla destinazione.
 */
object BackupRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var again = false
    private var waiters = ArrayList<() -> Unit>()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running

    private class Source(val file: File, val relative: String, val size: Long, val modified: Long) {
        val key get() = "$relative|$size|$modified"
        val video get() = kindOf(file.name) == Kind.VIDEO
    }

    /**
     * Avvia un backup (se ce n'è già uno, ne fa un altro giro alla fine).
     * [manual] = dal pulsante: mostra il riquadro e avvisa anche se non c'è nulla da copiare.
     */
    @Synchronized
    fun start(ctx: Context, manual: Boolean, done: (() -> Unit)? = null) {
        BackupStore.init(ctx)
        done?.let { waiters += it }
        if (job?.isActive == true) { again = true; return }
        val app = ctx.applicationContext
        _running.value = true
        job = scope.launch {
            val self = coroutineContext[Job]
            try {
                var first = true
                do {
                    synchronized(this@BackupRunner) { again = false }
                    run(app, manual && first, self)
                    first = false
                } while (synchronized(this@BackupRunner) { again })
            } finally { finished() }
        }
    }

    @Synchronized
    fun cancel() { job?.cancel() }

    @Synchronized
    private fun finished() {
        _running.value = false
        job = null
        val w = waiters
        waiters = ArrayList()
        w.forEach { it() }
    }

    private suspend fun run(ctx: Context, manual: Boolean, self: Job?) {
        val config = BackupStore.config.value
        val target = config.target ?: return
        var tracker: JobTracker? = null
        var result: String
        var copied = 0
        var bytes = 0L
        // Errore da segnalare se il backup automatico continua a non riuscire
        var problem: String? = null
        try {
            val journal = BackupStore.journal(config)
            var todo = scan(config).filter { it.key !in journal }
            var waiting = 0
            // Sulla rete dati si rimanda quello che l'utente ha scelto di rimandare
            if (target is BackupTarget.Ftp && !unmetered(ctx)) {
                val now = todo.filter { allowedOnMobile(config, it) }
                waiting = todo.size - now.size
                todo = now
            }
            if (todo.isEmpty()) {
                result = if (waiting > 0) "$waiting file aspettano il Wi-Fi" else "Tutto già copiato"
                save(result)
                if (waiting == 0) BackupNotify.ok(ctx)
                if (manual) com.marco90.mlfilemanager.data.FileOps.post(result)
                return
            }
            val t = Jobs.begin("Backup in corso")
            tracker = t
            t.onCancel = { self?.cancel() }
            if (!manual) Jobs.showDialog.value = false
            t.totals(todo.sumOf { it.size }, todo.size)
            val writer = when (target) {
                is BackupTarget.Ftp -> FtpWriter(ctx, target, config.folder)
                is BackupTarget.Drive -> DriveWriter(target, config.folder)
            }
            var failed = 0
            var lastError = ""
            try {
                writer.open()
                for (s in todo) {
                    coroutineContext.ensureActive()
                    t.gate()
                    // Il Wi-Fi può sparire a metà
                    if (target is BackupTarget.Ftp && !unmetered(ctx) && !allowedOnMobile(config, s)) {
                        waiting++
                        t.skip(s.file.name, s.size, 1)
                        continue
                    }
                    if (!s.file.isFile) { t.skip(s.file.name, s.size, 1); continue }
                    t.file(s.file.name, s.size)
                    try {
                        writer.copy(s, t)
                        BackupStore.note(config, s.key)
                        copied++
                        bytes += s.size
                        t.fileDone()
                    } catch (e: LoginException) {
                        throw e
                    } catch (e: IOException) {
                        AppLog.w("Backup", "${s.relative}: ${e.message}")
                        lastError = e.message ?: e.javaClass.simpleName
                        // Tre errori di fila: la destinazione non c'è, si riprova più tardi
                        if (++failed >= 3) throw e
                        writer.reset()
                        delay(2000)
                        continue
                    }
                    failed = 0
                }
            } finally { writer.close() }
            val left = todo.size - copied - waiting
            if (copied == 0 && left > 0 && lastError.isNotEmpty()) problem = lastError
            result = "Copiati $copied file (${formatSize(bytes)}) su ${target.label}" +
                (if (waiting > 0) ", $waiting aspettano il Wi-Fi" else "") +
                (if (left > 0 && lastError.isNotEmpty()) ", $left non riusciti: $lastError" else "")
        } catch (e: kotlinx.coroutines.CancellationException) {
            val text = "Backup interrotto dopo $copied file, riprende al prossimo giro"
            save(text)
            tracker?.finish(null)
            throw e
        } catch (e: Exception) {
            AppLog.e("Backup", "Backup non riuscito", e)
            result = "Errore dopo $copied file: ${e.message ?: e.javaClass.simpleName}"
            problem = e.message ?: e.javaClass.simpleName
        }
        save(result)
        AppLog.i("Backup", result)
        // In automatico gli avvisi sono quelli scelti nelle impostazioni del backup
        tracker?.finish(if (manual) result else null)
        val failure = problem
        if (failure == null) BackupNotify.ok(ctx)
        if (!manual) {
            val alerts = BackupStore.config.value.alerts
            if (copied > 0) BackupNotify.copied(ctx, alerts, copied, target.label)
            if (failure != null) BackupNotify.failed(ctx, alerts, failure)
        }
        if (manual) com.marco90.mlfilemanager.data.FileOps.post(result)
    }

    private fun save(result: String) = BackupStore.update { it.copy(lastRun = System.currentTimeMillis(), lastResult = result) }

    // ---------- Cosa copiare ----------

    private fun scan(c: BackupConfig): List<Source> {
        val found = LinkedHashMap<String, Source>()
        // I file appena toccati potrebbero essere ancora in scrittura (es. video in registrazione)
        val limit = System.currentTimeMillis() - 5_000
        fun walk(dir: File, accept: (File) -> Boolean) {
            dir.walkTopDown()
                .onEnter { !it.name.startsWith(".") }
                .filter { it.isFile && !it.name.startsWith(".") && it.length() > 0 && it.lastModified() <= limit && accept(it) }
                .forEach { f ->
                    found[f.absolutePath] = Source(f, relative(f), f.length(), f.lastModified())
                }
        }
        fun screenshot(f: File) = f.parentFile?.name?.equals("Screenshots", ignoreCase = true) == true
        if (c.photos || c.videos || c.screenshots) {
            listOf("DCIM", "Pictures", "Movies").forEach { name ->
                walk(File(ROOT, name)) { f ->
                    val kind = kindOf(f.name)
                    when {
                        screenshot(f) -> c.screenshots && kind == Kind.IMAGE
                        kind == Kind.VIDEO -> c.videos && name != "Pictures"
                        kind == Kind.IMAGE -> c.photos && name == "DCIM"
                        else -> false
                    }
                }
            }
        }
        c.folders.forEach { walk(File(it)) { true } }
        // Prima le foto e i file più piccoli, i video alla fine
        return found.values.sortedWith(compareBy<Source> { it.video }.thenByDescending { it.modified })
    }

    /** Percorso dentro la destinazione: le stesse cartelle del telefono. */
    private fun relative(f: File): String {
        val v = Volumes.of(f) ?: return f.name
        val inside = f.absolutePath.removePrefix(v.dir.absolutePath).trimStart('/')
        return if (v.primary) inside else "${v.name}/$inside"
    }

    // ---------- Rete ----------

    /** true se c'è un Wi-Fi (o un cavo) senza limiti, anche con la VPN di Tailscale sopra. */
    fun unmetered(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { n ->
            val c = cm.getNetworkCapabilities(n) ?: return@any false
            !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
    }

    private fun allowedOnMobile(c: BackupConfig, s: Source) = when (c.mobile) {
        Mobile.ALL -> true
        Mobile.NONE -> false
        else -> !s.video
    }

    // ---------- Scrittura ----------

    private interface Writer {
        suspend fun open()
        suspend fun copy(s: Source, t: JobTracker)
        fun reset() {}
        fun close() {}
    }

    private class FtpWriter(private val ctx: Context, private val target: BackupTarget.Ftp, private val folder: String) : Writer {
        private var client: FTPClient? = null
        private var device = target.device
        private val made = HashSet<String>()

        private suspend fun get(): FTPClient = client?.takeIf { it.isConnected } ?: connect().also { client = it }

        /** Se all'indirizzo salvato non risponde, cerca lo stesso dispositivo in rete (l'IP può cambiare). */
        private suspend fun connect(): FTPClient = try {
            RemoteFtp.connect(device, target.login)
        } catch (e: LoginException) {
            throw e
        } catch (e: IOException) {
            if (device.manual) throw e
            var found: com.marco90.mlfilemanager.net.RemoteDevice? = null
            Discovery.start(ctx)
            try {
                for (i in 0 until 12) {
                    delay(500)
                    found = Discovery.devices.value.firstOrNull { it.key == device.key }
                    if (found != null) break
                }
            } finally { Discovery.stop() }
            val now = found ?: throw e
            device = now
            RemoteFtp.connect(now, target.login)
        }

        override suspend fun open() { get() }

        override suspend fun copy(s: Source, t: JobTracker) {
            val c = get()
            val path = "/" + listOf(folder.trim('/'), s.relative).filter { it.isNotEmpty() }.joinToString("/")
            val dir = path.substringBeforeLast('/').ifEmpty { "/" }
            mkdirs(c, dir)
            // Non si sovrascrive: stesso nome e stessa misura = già copiato, altrimenti "nome (1)"
            val name = path.substringAfterLast('/')
            var remote = path
            var n = 0
            while (true) {
                val size = size(c, remote)
                if (size < 0) break
                if (size == s.size) { t.at(s.size); return }
                remote = RemoteFtp.join(dir, numberedName(name, ++n))
            }
            // Si scrive in un file temporaneo: se cade la linea si continua da dove era arrivato
            val part = RemoteFtp.join(dir, ".$name.${s.size}-${s.modified / 1000}.mlpart")
            var offset = size(c, part)
            if (offset < 0 || offset > s.size) offset = 0
            t.at(offset)
            if (offset < s.size) {
                c.restartOffset = offset
                val os = c.storeFileStream(part)
                    ?: throw IOException("${target.label} non accetta i file (sola lettura o spazio esaurito?)")
                val context = coroutineContext
                os.use { out ->
                    FileInputStream(s.file).use { input ->
                        input.channel.position(offset)
                        input.pump(out) { r -> context.ensureActive(); t.bytes(r.toLong()) }
                    }
                }
                if (!c.completePendingCommand()) throw IOException("Invio di ${s.file.name} non completato")
            }
            val arrived = size(c, part)
            if (arrived >= 0 && arrived != s.size) throw IOException("Invio di ${s.file.name} incompleto")
            if (!c.rename(part, remote)) throw IOException("Impossibile salvare ${s.file.name}")
            // Mantiene la data della foto (se il server lo permette)
            try {
                val stamp = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                c.setModificationTime(remote, stamp.format(Date(s.modified)))
            } catch (_: Exception) { }
        }

        private fun size(c: FTPClient, path: String): Long {
            val code = c.sendCommand("SIZE", path)
            return if (code == 213) c.replyString.trim().substringAfter(' ').trim().toLongOrNull() ?: -1L else -1L
        }

        private fun mkdirs(c: FTPClient, dir: String) {
            var path = ""
            dir.split('/').filter { it.isNotEmpty() }.forEach {
                path += "/$it"
                if (made.add(path)) c.makeDirectory(path) // se esiste già il server risponde di no: va bene
            }
        }

        override fun reset() {
            val c = client ?: return
            client = null
            made.clear()
            try { c.disconnect() } catch (_: Exception) { }
        }

        override fun close() { client?.let { RemoteFtp.safeClose(it) }; client = null }
    }

    private class DriveWriter(private val target: BackupTarget.Drive, private val folder: String) : Writer {
        private val root = File(target.path)

        override suspend fun open() {
            if (Volumes.extras().none { it.dir.absolutePath == root.absolutePath }) throw IOException("${target.name} non è collegata")
        }

        override suspend fun copy(s: Source, t: JobTracker) {
            var out = File(File(root, folder.trim('/')), s.relative)
            val dir = out.parentFile ?: root
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Impossibile creare la cartella su ${target.name}")
            val name = out.name
            var n = 0
            while (out.exists()) {
                if (out.length() == s.size) { t.at(s.size); return }
                out = File(dir, numberedName(name, ++n))
            }
            val part = File(dir, ".$name.mlpart")
            val context = coroutineContext
            try {
                FileInputStream(s.file).use { input ->
                    FileOutputStream(part).use { os -> input.pump(os) { r -> context.ensureActive(); t.bytes(r.toLong()) } }
                }
                if (part.length() != s.size) throw IOException("Copia di ${s.file.name} incompleta")
                if (!part.renameTo(out)) throw IOException("Impossibile salvare ${s.file.name}")
            } finally { if (part.exists()) part.delete() }
            out.setLastModified(s.modified)
            Net.scan(out)
        }
    }
}
