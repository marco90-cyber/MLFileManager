package com.marco90.mlfilemanager.data

import android.content.Context
import android.media.MediaScannerConnection
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

/** Avanzamento dell'operazione in corso (null = nessuna). */
data class OpProgress(
    val title: String,
    val current: String = "",
    val done: Long = 0,
    val total: Long = 0,
    val files: Int = 0,
    val totalFiles: Int = 0,
)

/** Cosa fare quando nella cartella di destinazione esiste già un elemento con lo stesso nome. */
enum class OnConflict { RENAME, REPLACE }

/** Appunti per Copia / Taglia → Incolla. */
data class Clipboard(val files: List<File>, val cut: Boolean)

/**
 * Tutte le operazioni sui file: copia, sposta, elimina (o cestino), comprimi, estrai.
 * Girano in background; l'interfaccia osserva [progress] e [changed] per ricaricare.
 */
object FileOps {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private val _progress = MutableStateFlow<OpProgress?>(null)
    val progress: StateFlow<OpProgress?> = _progress

    /** Aumenta dopo ogni operazione finita: le schermate lo usano per ricaricare. */
    private val _changed = MutableStateFlow(0)
    val changed: StateFlow<Int> = _changed

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    fun clearMessage() { _message.value = null }
    fun post(msg: String) { _message.value = msg }

    var clipboard by mutableStateOf<Clipboard?>(null)

    fun notifyChanged() { _changed.value++ }

    fun cancel() { job?.cancel() }

    /** Avvia un'operazione in background; false se ce n'è già una in corso. */
    private fun launchOp(ctx: Context, title: String, block: suspend () -> String?): Boolean {
        if (job?.isActive == true) { _message.value = "Attendi la fine dell'operazione in corso"; return false }
        job = scope.launch {
            _progress.value = OpProgress(title)
            val msg = try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                "Operazione annullata"
            } catch (e: Exception) {
                AppLog.e("File", "$title non riuscita", e)
                "Errore: ${e.message ?: e.javaClass.simpleName}"
            }
            _progress.value = null
            if (msg != null) AppLog.i("File", "$title: $msg")
            _message.value = msg
            _changed.value++
            rescan(ctx)
        }
        return true
    }

    private val touched = mutableListOf<String>()
    private fun rescan(ctx: Context) {
        val paths = synchronized(touched) { touched.toTypedArray().also { touched.clear() } }
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(ctx.applicationContext, paths, null, null)
    }
    private fun touch(f: File) { synchronized(touched) { if (touched.size < 2000) touched += f.absolutePath } }

    // ---------- Copia / Sposta ----------

    fun paste(ctx: Context, dest: File, onConflict: OnConflict = OnConflict.RENAME) {
        val clip = clipboard ?: return
        // Gli appunti di "Taglia" si svuotano solo se lo spostamento parte davvero
        if (clip.cut) { if (move(ctx, clip.files, dest, onConflict)) clipboard = null } else copy(ctx, clip.files, dest, onConflict)
    }

    /** Elementi degli appunti che esistono già in [dest] (e quindi richiedono di scegliere cosa fare). */
    fun conflicts(files: List<File>, dest: File): List<File> =
        files.filter { s -> s.parentFile != dest && File(dest, s.name).exists() }

    /** Cartella su cartella si uniscono; in tutti gli altri casi il vecchio elemento viene eliminato prima. */
    private suspend fun clearForReplace(src: File, target: File) {
        if (target.exists() && !(src.isDirectory && target.isDirectory)) deleteRec(target)
    }

    /** true se [dest] è una delle cartelle sorgente o sta dentro una di esse. */
    private fun intoItself(sources: List<File>, dest: File) =
        sources.any { s -> dest == s || dest.absolutePath.startsWith(s.absolutePath + "/") }

    fun copy(ctx: Context, sources: List<File>, dest: File, onConflict: OnConflict = OnConflict.RENAME) = launchOp(ctx, "Copia in corso") {
        if (intoItself(sources, dest)) return@launchOp "Non puoi copiare una cartella dentro sé stessa"
        val (bytes, count) = measure(sources)
        var done = 0L
        var n = 0
        for (s in sources) {
            val replace = onConflict == OnConflict.REPLACE && s.parentFile != dest
            val target = if (replace) File(dest, s.name).also { clearForReplace(s, it) } else uniqueFile(dest, s.name)
            copyRec(s, target) { b, name ->
                done += b
                if (b == 0L) n++
                _progress.value = OpProgress("Copia in corso", name, done, bytes, n, count)
            }
        }
        if (sources.size == 1) "Copiato «${sources[0].name}»" else "Copiati ${sources.size} elementi"
    }

    fun move(ctx: Context, sources: List<File>, dest: File, onConflict: OnConflict = OnConflict.RENAME) = launchOp(ctx, "Spostamento in corso") {
        if (intoItself(sources, dest)) return@launchOp "Non puoi spostare una cartella dentro sé stessa"
        val sizes = sources.map { measure(listOf(it)) }
        val bytes = sizes.sumOf { it.first }
        val count = sizes.sumOf { it.second }
        var done = 0L
        var n = 0
        for ((idx, s) in sources.withIndex()) {
            if (s.parentFile == dest) continue
            val target = if (onConflict == OnConflict.REPLACE) File(dest, s.name).also { clearForReplace(s, it) } else uniqueFile(dest, s.name)
            if (s.renameTo(target)) {
                touch(s); touch(target)
                // Spostamento istantaneo (stessa memoria): la barra avanza comunque di byte e file
                done += sizes[idx].first
                n += sizes[idx].second
                _progress.value = OpProgress("Spostamento in corso", s.name, done, bytes, n, count)
                continue
            }
            // Su un'altra memoria (es. scheda SD): copia e poi elimina
            copyRec(s, target) { b, name ->
                done += b
                if (b == 0L) n++
                _progress.value = OpProgress("Spostamento in corso", name, done, bytes, n, count)
            }
            deleteRec(s)
        }
        if (sources.size == 1) "Spostato «${sources[0].name}»" else "Spostati ${sources.size} elementi"
    }

    fun copyAs(ctx: Context, src: File, dest: File) = launchOp(ctx, "Salvataggio") {
        val total = src.length()
        var done = 0L
        copyRec(src, dest) { b, name ->
            done += b
            _progress.value = OpProgress("Salvataggio", name, done, total, 0, 0)
        }
        "Salvato in ${dest.parentFile?.name}/${dest.name}"
    }


    /** Salva contenuti ricevuti da altre app (Condividi) nella cartella [dest]. */
    fun saveUris(ctx: Context, uris: List<android.net.Uri>, dest: File) = launchOp(ctx, "Salvataggio") {
        val app = ctx.applicationContext
        var done = 0L
        var count = 0
        var lastName = ""
        for (u in uris) {
            coroutineContext.ensureActive()
            val name = Incoming.displayNameOf(app, u)
            val target = uniqueFile(dest, name)
            lastName = target.name
            val input = if (u.scheme == "file") u.path?.let { FileInputStream(File(it)) } else app.contentResolver.openInputStream(u)
            if (input == null) throw IOException("Impossibile leggere $name")
            try {
                input.use { ins ->
                    FileOutputStream(target).use { out ->
                        ins.pump(out) { r ->
                            coroutineContext.ensureActive()
                            done += r
                            _progress.value = OpProgress("Salvataggio", target.name, done, 0, count + 1, uris.size)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                target.delete()
                throw e
            }
            touch(target)
            count++
        }
        // Le copie temporarie (testo condiviso, file aperti) non servono più.
        uris.forEach { u -> if (u.scheme == "file") u.path?.let { p -> if (p.startsWith(Incoming.cacheRoot(app).absolutePath)) File(p).delete() } }
        if (count == 1) "Salvato «$lastName» in ${displayName(dest)}" else "Salvati $count file in ${displayName(dest)}"
    }

    private fun measure(files: List<File>): Pair<Long, Int> {
        var b = 0L
        var c = 0
        files.forEach { f -> f.walkTopDown().forEach { if (it.isFile) { b += it.length(); c++ } } }
        return b to c
    }

    /** onBytes(n, nome): n > 0 byte copiati, n == 0 file finito. */
    private suspend fun copyRec(src: File, dst: File, onBytes: (Long, String) -> Unit) {
        if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
        if (src.isDirectory) {
            if (!dst.exists() && !dst.mkdirs()) throw IOException("Impossibile creare ${dst.name}")
            src.listFiles()?.forEach { copyRec(it, File(dst, it.name), onBytes) }
        } else {
            try {
                FileInputStream(src).use { input ->
                    FileOutputStream(dst).use { out ->
                        input.pump(out) { r ->
                            coroutineContext.ensureActive()
                            onBytes(r.toLong(), src.name)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                dst.delete() // niente file a metà
                throw e
            }
            dst.setLastModified(src.lastModified())
            touch(dst)
            onBytes(0, src.name)
        }
    }

    // ---------- Elimina / Cestino ----------

    fun delete(ctx: Context, files: List<File>, toTrash: Boolean) = launchOp(ctx, if (toTrash) "Spostamento nel cestino" else "Eliminazione") {
        var n = 0
        for (f in files) {
            _progress.value = OpProgress(if (toTrash) "Spostamento nel cestino" else "Eliminazione", f.name, 0, 0, n, files.size)
            val inTrash = f.absolutePath.startsWith(Trash.dir.absolutePath)
            if (toTrash && !inTrash) Trash.put(f) else { deleteRec(f); Trash.forget(f) }
            touch(f)
            n++
        }
        val what = if (files.size == 1) "«${files[0].name}»" else "${files.size} elementi"
        if (toTrash) "$what nel cestino" else "$what eliminati"
    }

    internal suspend fun deleteRec(f: File) {
        if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
        if (f.isDirectory) f.listFiles()?.forEach { deleteRec(it) }
        if (!f.delete() && f.exists()) throw IOException("Impossibile eliminare ${f.name}")
    }

    fun restore(ctx: Context, files: List<File>) = launchOp(ctx, "Ripristino") {
        files.forEach { Trash.restore(it)?.let { r -> touch(r) } }
        if (files.size == 1) "Ripristinato" else "Ripristinati ${files.size} elementi"
    }

    // ---------- Comprimi / Estrai ----------

    fun zip(ctx: Context, sources: List<File>, target: File) = launchOp(ctx, "Compressione") {
        try {
            zipTo(target, sources, "Compressione")
        } catch (e: Exception) {
            target.delete() // niente ZIP a metà se annullato o in errore
            throw e
        }
        touch(target)
        "Creato «${target.name}»"
    }

    /**
     * Comprime [sources] (file e cartelle, con il loro nome) in [target] mostrando l'avanzamento.
     * Usato sia da «Comprimi» sia da «Condividi» per le cartelle.
     */
    private suspend fun zipTo(target: File, sources: List<File>, title: String) {
        val (bytes, count) = measure(sources)
        var done = 0L
        var n = 0
        val buf = ByteArray(COPY_BUFFER)
        ZipOutputStream(FileOutputStream(target).buffered()).use { zos ->
            for (s in sources) {
                val base = s.parentFile ?: s
                for (f in s.walkTopDown()) {
                    coroutineContext.ensureActive()
                    if (f == target) continue
                    val rel = f.absolutePath.removePrefix(base.absolutePath).trimStart('/')
                    if (f.isDirectory) {
                        zos.putNextEntry(ZipEntry("$rel/").apply { time = f.lastModified() })
                        zos.closeEntry()
                    } else {
                        zos.putNextEntry(ZipEntry(rel).apply { time = f.lastModified() })
                        FileInputStream(f).use { input ->
                            input.pump(zos, buf) { r ->
                                coroutineContext.ensureActive()
                                done += r
                                _progress.value = OpProgress(title, f.name, done, bytes, n, count)
                            }
                        }
                        zos.closeEntry()
                        n++
                    }
                }
            }
        }
    }

    /**
     * Condividi: i file vanno così come sono, ogni cartella viene prima compressa in uno ZIP
     * (nella cache dell'app) e poi condivisa.
     */
    fun share(ctx: Context, items: List<File>) {
        val dirs = items.filter { it.isDirectory }
        if (dirs.isEmpty()) { shareFiles(ctx, items); return }
        val app = ctx.applicationContext
        launchOp(ctx, "Preparazione per la condivisione") {
            val out = File(app.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
            val zips = dirs.map { dir ->
                uniqueFile(out, dir.name + ".zip").also { zipTo(it, listOf(dir), "Preparazione per la condivisione") }
            }
            val all = items.filter { it.isFile } + zips
            kotlinx.coroutines.withContext(Dispatchers.Main) { shareFiles(app, all) }
            null
        }
    }

    fun unzip(ctx: Context, zip: File, dest: File) = launchOp(ctx, "Estrazione") {
        if (extOf(zip.name) !in setOf("zip", "jar", "apk")) return@launchOp "Per ora si possono estrarre solo i file ZIP"
        if (!dest.exists()) dest.mkdirs()
        val total = zip.length()
        var done = 0L
        var n = 0
        val canon = dest.canonicalPath
        ZipInputStream(FileInputStream(zip).buffered()).use { zis ->
            val buf = ByteArray(COPY_BUFFER)
            while (true) {
                val e = zis.nextEntry ?: break
                coroutineContext.ensureActive()
                val out = File(dest, e.name)
                val oc = out.canonicalPath
                if (oc != canon && !oc.startsWith("$canon/")) continue // protezione "zip slip"
                if (e.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { os -> zis.pump(os, buf) { coroutineContext.ensureActive() } }
                    if (e.time > 0) out.setLastModified(e.time)
                    touch(out)
                    n++
                    done += e.compressedSize.coerceAtLeast(0)
                    _progress.value = OpProgress("Estrazione", out.name, done.coerceAtMost(total), total, n, 0)
                }
            }
        }
        "Estratti $n file in «${dest.name}»"
    }

    // ---------- Semplici (immediate) ----------

    fun rename(f: File, newName: String): String? {
        invalidName(newName)?.let { return it }
        val t = File(f.parentFile, newName)
        if (t.exists()) return "Esiste già un elemento con questo nome"
        if (!f.renameTo(t)) return "Impossibile rinominare"
        notifyChanged()
        return null
    }

    fun newFolder(dir: File, name: String): String? {
        invalidName(name)?.let { return it }
        val t = File(dir, name)
        if (t.exists()) return "Esiste già un elemento con questo nome"
        if (!t.mkdirs()) return "Impossibile creare la cartella"
        notifyChanged()
        return null
    }

    fun newFile(dir: File, name: String): String? {
        invalidName(name)?.let { return it }
        val t = File(dir, name)
        if (t.exists()) return "Esiste già un elemento con questo nome"
        return try {
            if (!t.createNewFile()) "Impossibile creare il file" else { notifyChanged(); null }
        } catch (e: IOException) { "Impossibile creare il file: ${e.message}" }
    }
}

/**
 * Cestino: i file vanno in /Memoria principale/.MLTrash con un nome unico;
 * un piccolo indice ricorda da dove venivano.
 */
object Trash {
    val dir: File get() = File(ROOT, ".MLTrash")
    private val index: File get() = File(dir, ".index.json")

    data class Entry(val file: File, val original: String, val deleted: Long)

    @Synchronized
    private fun read(): JSONObject = try {
        if (index.exists()) JSONObject(index.readText()) else JSONObject()
    } catch (_: Exception) { JSONObject() }

    @Synchronized
    private fun write(o: JSONObject) {
        dir.mkdirs()
        index.writeText(o.toString())
        File(dir, ".nomedia").let { if (!it.exists()) it.createNewFile() }
    }

    @Synchronized
    fun put(f: File) {
        dir.mkdirs()
        val name = "${System.currentTimeMillis()}_${f.name}"
        val t = File(dir, name)
        if (!f.renameTo(t)) throw IOException("Impossibile spostare ${f.name} nel cestino")
        val o = read()
        o.put(name, JSONObject().put("path", f.absolutePath).put("time", System.currentTimeMillis()))
        write(o)
    }

    @Synchronized
    fun forget(f: File) {
        if (f.parentFile != dir) return
        val o = read()
        if (o.has(f.name)) { o.remove(f.name); write(o) }
    }

    @Synchronized
    fun restore(f: File): File? {
        val o = read()
        val info = o.optJSONObject(f.name)
        val orig = info?.optString("path")?.takeIf { it.isNotEmpty() }?.let { File(it) }
            ?: File(ROOT, f.name.substringAfter('_'))
        orig.parentFile?.mkdirs()
        val target = uniqueFile(orig.parentFile ?: ROOT, orig.name)
        if (!f.renameTo(target)) return null
        o.remove(f.name)
        write(o)
        return target
    }

    fun list(): List<Entry> {
        val o = read()
        return (dir.listFiles() ?: emptyArray())
            .filter { !it.name.startsWith(".") }
            .map { f ->
                val info = o.optJSONObject(f.name)
                Entry(f, info?.optString("path") ?: f.name.substringAfter('_'), info?.optLong("time") ?: f.lastModified())
            }
            .sortedByDescending { it.deleted }
    }
}
