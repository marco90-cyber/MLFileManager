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

    /** Aumenta dopo ogni operazione finita: le schermate lo usano per ricaricare. */
    private val _changed = MutableStateFlow(0)
    val changed: StateFlow<Int> = _changed

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    fun clearMessage() { _message.value = null }
    fun post(msg: String) { _message.value = msg }

    var clipboard by mutableStateOf<Clipboard?>(null)

    fun notifyChanged() { _changed.value++ }

    /** Avvia un'operazione in background; false se ce n'è già una in corso. */
    private fun launchOp(ctx: Context, title: String, block: suspend (JobTracker) -> String?): Boolean {
        if (job?.isActive == true) { _message.value = "Attendi la fine dell'operazione in corso"; return false }
        val app = ctx.applicationContext
        val tracker = Jobs.begin(title)
        val j = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var msg: String? = null
            try {
                msg = block(tracker)
            } catch (e: kotlinx.coroutines.CancellationException) {
                msg = "Operazione annullata"
            } catch (e: Exception) {
                AppLog.e("File", "$title non riuscita", e)
                msg = "Errore: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                tracker.finish(msg)
            }
            if (msg != null) AppLog.i("File", "$title: $msg")
            _message.value = msg
            _changed.value++
            rescan(app)
        }
        tracker.onCancel = { j.cancel() }
        job = j
        j.start()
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
        it.totals(bytes, count)
        for (s in sources) {
            val replace = onConflict == OnConflict.REPLACE && s.parentFile != dest
            val target = if (replace) File(dest, s.name).also { f -> clearForReplace(s, f) } else uniqueFile(dest, s.name)
            copyRec(s, target, it)
        }
        if (sources.size == 1) "Copiato «${sources[0].name}»" else "Copiati ${sources.size} elementi"
    }

    fun move(ctx: Context, sources: List<File>, dest: File, onConflict: OnConflict = OnConflict.RENAME) = launchOp(ctx, "Spostamento in corso") {
        if (intoItself(sources, dest)) return@launchOp "Non puoi spostare una cartella dentro sé stessa"
        val sizes = sources.map { s -> measure(listOf(s)) }
        it.totals(sizes.sumOf { p -> p.first }, sizes.sumOf { p -> p.second })
        for ((idx, s) in sources.withIndex()) {
            it.gate()
            if (s.parentFile == dest) continue
            val target = if (onConflict == OnConflict.REPLACE) File(dest, s.name).also { f -> clearForReplace(s, f) } else uniqueFile(dest, s.name)
            if (s.renameTo(target)) {
                touch(s); touch(target)
                // Spostamento istantaneo (stessa memoria): la barra avanza comunque di byte e file
                it.skip(s.name, sizes[idx].first, sizes[idx].second)
                continue
            }
            // Su un'altra memoria (scheda SD, USB): copia e poi elimina
            copyRec(s, target, it)
            deleteRec(s)
            touch(s)
        }
        if (sources.size == 1) "Spostato «${sources[0].name}»" else "Spostati ${sources.size} elementi"
    }

    fun copyAs(ctx: Context, src: File, dest: File) = launchOp(ctx, "Salvataggio") {
        it.totals(src.length(), 1)
        copyRec(src, dest, it)
        "Salvato in ${dest.parentFile?.name}/${dest.name}"
    }


    /** Salva contenuti ricevuti da altre app (Condividi) nella cartella [dest]. */
    fun saveUris(ctx: Context, uris: List<android.net.Uri>, dest: File) = launchOp(ctx, "Salvataggio") {
        val app = ctx.applicationContext
        var count = 0
        var lastName = ""
        val sizes = uris.map { u -> sizeOf(app, u) }
        it.totals(if (sizes.all { s -> s >= 0 }) sizes.sum() else 0L, uris.size)
        for ((idx, u) in uris.withIndex()) {
            coroutineContext.ensureActive()
            val name = Incoming.displayNameOf(app, u)
            val target = uniqueFile(dest, name)
            lastName = target.name
            val input = if (u.scheme == "file") u.path?.let { FileInputStream(File(it)) } else app.contentResolver.openInputStream(u)
            if (input == null) throw IOException("Impossibile leggere $name")
            it.file(target.name, sizes[idx].coerceAtLeast(0))
            try {
                input.use { ins ->
                    FileOutputStream(target).use { out ->
                        ins.pump(out) { r ->
                            coroutineContext.ensureActive()
                            it.gate()
                            it.bytes(r.toLong())
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                target.delete()
                throw e
            }
            touch(target)
            it.fileDone()
            count++
        }
        // Le copie temporarie (testo condiviso, file aperti) non servono più.
        uris.forEach { u -> if (u.scheme == "file") u.path?.let { p -> if (p.startsWith(Incoming.cacheRoot(app).absolutePath)) File(p).delete() } }
        if (count == 1) "Salvato «$lastName» in ${displayName(dest)}" else "Salvati $count file in ${displayName(dest)}"
    }

    private fun sizeOf(ctx: Context, u: android.net.Uri): Long = try {
        if (u.scheme == "file") File(u.path!!).length()
        else ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
        } ?: -1L
    } catch (_: Exception) { -1L }

    private fun measure(files: List<File>): Pair<Long, Int> {
        var b = 0L
        var c = 0
        files.forEach { f -> f.walkTopDown().forEach { if (it.isFile) { b += it.length(); c++ } } }
        return b to c
    }

    private suspend fun copyRec(src: File, dst: File, job: JobTracker) {
        if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException()
        if (src.isDirectory) {
            if (!dst.exists() && !dst.mkdirs()) throw IOException("Impossibile creare ${dst.name}")
            val children = src.listFiles() ?: throw IOException("Impossibile leggere ${src.name}")
            children.forEach { copyRec(it, File(dst, it.name), job) }
        } else {
            job.file(src.name, src.length())
            try {
                FileInputStream(src).use { input ->
                    FileOutputStream(dst).use { out ->
                        input.pump(out) { r ->
                            coroutineContext.ensureActive()
                            job.gate()
                            job.bytes(r.toLong())
                        }
                    }
                }
            } catch (e: Exception) {
                dst.delete() // niente file a metà (annullato, memoria piena, unità scollegata)
                throw e
            }
            dst.setLastModified(src.lastModified())
            touch(dst)
            job.fileDone()
        }
    }

    // ---------- Elimina / Cestino ----------

    fun delete(ctx: Context, files: List<File>, toTrash: Boolean) = launchOp(ctx, if (toTrash) "Spostamento nel cestino" else "Eliminazione") {
        var n = 0
        it.totals(0, files.size)
        for (f in files) {
            it.gate()
            it.file(f.name, 0)
            val inTrash = Trash.contains(f)
            if (toTrash && !inTrash) Trash.put(f) else { deleteRec(f); Trash.forget(f) }
            touch(f)
            it.fileDone()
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
        files.forEach { f -> Trash.restore(f)?.let { r -> touch(r) } }
        if (files.size == 1) "Ripristinato" else "Ripristinati ${files.size} elementi"
    }

    // ---------- Comprimi / Estrai ----------

    fun zip(ctx: Context, sources: List<File>, target: File) = launchOp(ctx, "Compressione") {
        try {
            zipTo(target, sources, it)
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
    private suspend fun zipTo(target: File, sources: List<File>, job: JobTracker) {
        val (bytes, count) = measure(sources)
        job.totals(bytes, count)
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
                        job.file(f.name, f.length())
                        zos.putNextEntry(ZipEntry(rel).apply { time = f.lastModified() })
                        FileInputStream(f).use { input ->
                            input.pump(zos, buf) { r ->
                                coroutineContext.ensureActive()
                                job.gate()
                                job.bytes(r.toLong())
                            }
                        }
                        zos.closeEntry()
                        job.fileDone()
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
        launchOp(ctx, "Preparazione per la condivisione") { job ->
            val out = File(app.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
            val zips = dirs.map { dir ->
                uniqueFile(out, dir.name + ".zip").also { zipTo(it, listOf(dir), job) }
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
        it.totals(total, 0)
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
                    it.file(out.name, 0)
                    FileOutputStream(out).use { os -> zis.pump(os, buf) { _ -> coroutineContext.ensureActive(); it.gate() } }
                    if (e.time > 0) out.setLastModified(e.time)
                    touch(out)
                    n++
                    val step = e.compressedSize.coerceAtLeast(0).coerceAtMost(total - done)
                    done += step
                    it.bytes(step)
                    it.fileDone()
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
 * Cestino: ogni memoria ha il suo (.MLTrash), così non si copia nulla da SD o USB;
 * un piccolo indice ricorda da dove venivano i file.
 */
object Trash {
    private const val NAME = ".MLTrash"

    data class Entry(val file: File, val original: String, val deleted: Long)

    private fun dirFor(f: File): File = File(Volumes.of(f)?.dir ?: ROOT, NAME)

    fun contains(f: File) = f.absolutePath.contains("/$NAME/") || f.name == NAME

    private fun read(dir: File): JSONObject = try {
        val index = File(dir, ".index.json")
        if (index.exists()) JSONObject(index.readText()) else JSONObject()
    } catch (_: Exception) { JSONObject() }

    private fun write(dir: File, o: JSONObject) {
        dir.mkdirs()
        File(dir, ".index.json").writeText(o.toString())
        File(dir, ".nomedia").let { if (!it.exists()) it.createNewFile() }
    }

    @Synchronized
    fun put(f: File) {
        val dir = dirFor(f)
        dir.mkdirs()
        val name = "${System.currentTimeMillis()}_${f.name}"
        if (!f.renameTo(File(dir, name))) throw IOException("Impossibile spostare ${f.name} nel cestino")
        val o = read(dir)
        o.put(name, JSONObject().put("path", f.absolutePath).put("time", System.currentTimeMillis()))
        write(dir, o)
    }

    @Synchronized
    fun forget(f: File) {
        val dir = f.parentFile ?: return
        if (dir.name != NAME) return
        val o = read(dir)
        if (o.has(f.name)) { o.remove(f.name); write(dir, o) }
    }

    @Synchronized
    fun restore(f: File): File? {
        val dir = f.parentFile ?: return null
        val root = dir.parentFile ?: ROOT
        val o = read(dir)
        val info = o.optJSONObject(f.name)
        val orig = info?.optString("path")?.takeIf { it.isNotEmpty() }?.let { File(it) }
            ?: File(root, f.name.substringAfter('_'))
        orig.parentFile?.mkdirs()
        val target = uniqueFile(orig.parentFile ?: root, orig.name)
        if (!f.renameTo(target)) return null
        o.remove(f.name)
        write(dir, o)
        return target
    }

    fun list(): List<Entry> = Volumes.all().flatMap { v ->
        val dir = File(v.dir, NAME)
        val o = read(dir)
        (dir.listFiles() ?: emptyArray())
            .filter { !it.name.startsWith(".") }
            .map { f ->
                val info = o.optJSONObject(f.name)
                Entry(f, info?.optString("path") ?: f.name.substringAfter('_'), info?.optLong("time") ?: f.lastModified())
            }
    }.sortedByDescending { it.deleted }
}
