package com.marco90.mlfilemanager.data

import android.content.Context
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import net.sf.sevenzipjbinding.ExtractAskMode
import net.sf.sevenzipjbinding.ExtractOperationResult
import net.sf.sevenzipjbinding.IArchiveExtractCallback
import net.sf.sevenzipjbinding.IArchiveOpenCallback
import net.sf.sevenzipjbinding.ICryptoGetTextPassword
import net.sf.sevenzipjbinding.IInArchive
import net.sf.sevenzipjbinding.ISequentialOutStream
import net.sf.sevenzipjbinding.PropID
import net.sf.sevenzipjbinding.SevenZip
import net.sf.sevenzipjbinding.SevenZipException
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.Date
import kotlin.coroutines.coroutineContext

/** Un elemento dentro un archivio; [path] usa "/" e non inizia né finisce con "/". */
data class ArcEntry(val path: String, val isDir: Boolean, val size: Long, val time: Long, val encrypted: Boolean, val index: Int) {
    val name get() = path.substringAfterLast('/')
}

private class NeedPassword : IOException("Serve la password")

/** Archivio aperto: lista, password ed estrazione. */
private interface Reader : AutoCloseable {
    val entries: List<ArcEntry>
    /** true se [password] apre i file protetti. */
    fun check(password: String): Boolean
    /** Scrive ogni voce di [plan] nel file indicato. Restituisce quante non sono riuscite. */
    suspend fun extract(plan: Map<Int, File>, password: String?, job: JobTracker?): Int
}

/**
 * ZIP: lettura, creazione e modifica (zip4j, anche con password).
 * RAR, 7z, TAR e compressi: sola lettura (7-Zip).
 */
object Archives {

    fun isZip(f: File) = extOf(f.name) in setOf("zip", "jar", "apk")

    private fun isCompressedTar(f: File): Boolean {
        val n = f.name.lowercase()
        return listOf(".tar.gz", ".tgz", ".tar.bz2", ".tbz2", ".tar.xz", ".txz").any { n.endsWith(it) }
    }

    /** Nome senza estensione, per la cartella «Estrai in…». */
    fun baseName(f: File): String = f.name.substringBeforeLast('.', f.name).removeSuffix(".tar").ifEmpty { f.name }

    /** Password giuste di questa sessione, per non richiederle. */
    private val known = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun open(ctx: Context, file: File, password: String?): Reader {
        if (isZip(file)) return ZipReader(file)
        if (!isCompressedTar(file)) return SevenReader(file, password, baseName(file))
        // tar.gz e simili: prima si toglie la compressione (in cache), poi si apre il tar
        val dir = File(ctx.cacheDir, "archives").apply { mkdirs() }
        val tar = File(dir, "${Integer.toHexString("${file.path}|${file.length()}|${file.lastModified()}".hashCode())}.tar")
        if (!tar.isFile) {
            dir.listFiles()?.forEach { it.delete() }
            val part = File(dir, tar.name + ".part")
            SevenReader(file, password, tar.name).use { outer -> outer.decompress(part) }
            if (!part.renameTo(tar)) throw IOException("Impossibile aprire ${file.name}")
        }
        return SevenReader(tar, null, baseName(file))
    }

    /** Apre chiedendo la password se l'elenco stesso è protetto. */
    private suspend fun openAsking(ctx: Context, file: File): Reader {
        var password = known[file.path]
        var asked = false
        while (true) {
            try {
                return open(ctx, file, password).also { r -> password?.let { known[file.path] = it } }
            } catch (e: NeedPassword) {
                password = Prompts.password(file.name, asked) ?: throw CancellationException()
                asked = true
            }
        }
    }

    /** La password per i file protetti (null se non ce ne sono). */
    private suspend fun passwordFor(file: File, reader: Reader, wanted: Collection<ArcEntry>): String? {
        if (wanted.none { it.encrypted }) return known[file.path]
        var password = known[file.path]
        var asked = false
        while (password == null || !reader.check(password)) {
            password = Prompts.password(file.name, asked || password != null) ?: throw CancellationException()
            asked = true
        }
        known[file.path] = password
        return password
    }

    suspend fun list(ctx: Context, file: File): List<ArcEntry> = withContext(Dispatchers.IO) {
        openAsking(ctx, file).use { it.entries }
    }

    // ---------- Estrazione ----------

    /**
     * Estrae in [dest]. [selected] = percorsi scelti (vuoto = tutto); [base] = cartella dell'archivio
     * in cui ci si trova, che non viene ricreata.
     */
    fun extract(ctx: Context, file: File, dest: File, selected: List<String> = emptyList(), base: String = "") {
        val app = ctx.applicationContext
        FileOps.launchOp(app, "Estrazione") { job -> extractNow(app, file, dest, job, selected, base) }
    }

    /** L'estrazione vera e propria, dentro un'operazione già avviata. */
    internal suspend fun extractNow(
        app: Context, file: File, dest: File, job: JobTracker, selected: List<String> = emptyList(), base: String = "",
    ): String = openAsking(app, file).use { reader ->
        val wanted = reader.entries.filter { e -> selected.isEmpty() || selected.any { e.path == it || e.path.startsWith("$it/") } }
        if (!dest.isDirectory && !dest.mkdirs()) throw IOException("Impossibile creare ${dest.name}")
        val password = passwordFor(file, reader, wanted)
        val (plan, skipped) = plan(wanted, dest, base)
        job.totals(wanted.filter { it.index in plan }.sumOf { it.size }, plan.size)
        val failed = reader.extract(plan, password, job)
        plan.values.forEach { if (it.isFile) FileOps.touch(it) }
        "Estratti ${plan.size - failed} file in «${dest.name}»" +
            (if (skipped > 0) ", $skipped saltati" else "") + (if (failed > 0) ", $failed non riusciti" else "")
    }

    /** Dove va ogni file, chiedendo cosa fare per quelli che esistono già. */
    private suspend fun plan(wanted: List<ArcEntry>, dest: File, base: String): Pair<Map<Int, File>, Int> {
        val canon = dest.canonicalPath
        val plan = LinkedHashMap<Int, File>()
        val used = HashSet<String>()
        var forAll: Prompts.Choice? = null
        var skipped = 0
        for (e in wanted) {
            val rel = if (base.isEmpty()) e.path else e.path.removePrefix("$base/")
            var out = File(dest, rel)
            // Protezione "zip slip": niente file fuori dalla cartella scelta
            if (!out.canonicalPath.startsWith("$canon/")) continue
            if (e.isDir) { out.mkdirs(); continue }
            val parent = out.parentFile ?: dest
            fun free() = File(parent, freeName(out.name) { File(parent, it).exists() || File(parent, it).path in used })
            if (out.path in used || out.isDirectory) out = free()
            else if (out.exists()) {
                val choice = forAll ?: run {
                    val answer = Prompts.conflict(rel) ?: throw CancellationException()
                    if (answer.second) forAll = answer.first
                    answer.first
                }
                when (choice) {
                    Prompts.Choice.SKIP -> { skipped++; continue }
                    Prompts.Choice.BOTH -> out = free()
                    Prompts.Choice.REPLACE -> {}
                }
            }
            used += out.path
            plan[e.index] = out
        }
        return plan to skipped
    }

    /** Estrae un solo file in cache per aprirlo. */
    fun openEntry(ctx: Context, file: File, entry: ArcEntry, then: (File) -> Unit) {
        val app = ctx.applicationContext
        FileOps.launchOp(app, "Apertura in corso") { job ->
            openAsking(app, file).use { reader ->
                val dir = File(app.cacheDir, "archive_open").apply { deleteRecursively(); mkdirs() }
                val out = File(dir, entry.name)
                val password = passwordFor(file, reader, listOf(entry))
                job.totals(entry.size, 1)
                if (reader.extract(mapOf(entry.index to out), password, job) > 0 || !out.isFile) throw IOException("Impossibile aprire ${entry.name}")
                withContext(Dispatchers.Main) { then(out) }
                null
            }
        }
    }

    // ---------- Modifica (solo ZIP) ----------

    /** Lavora su una copia e la sostituisce solo alla fine: se qualcosa va storto lo ZIP resta intatto. */
    private suspend fun editZip(file: File, block: suspend (ZipFile) -> Unit) {
        val tmp = File(file.parentFile, ".${file.name}.edit.zip")
        try {
            file.copyTo(tmp, overwrite = true)
            val zip = ZipFile(tmp).apply { charset = Charsets.UTF_8 }
            block(zip)
            coroutineContext.ensureActive()
            if (!tmp.renameTo(file)) throw IOException("Impossibile salvare ${file.name}")
            FileOps.touch(file)
        } finally { tmp.delete() }
    }

    fun remove(ctx: Context, file: File, selected: List<String>, done: () -> Unit) {
        FileOps.launchOp(ctx, "Modifica dello ZIP") {
            editZip(file) { zip ->
                val names = zip.fileHeaders.map { it.fileName }.filter { n -> selected.any { s -> clean(n) == s || clean(n).startsWith("$s/") } }
                zip.removeFiles(names)
            }
            withContext(Dispatchers.Main) { done() }
            "Rimossi da «${file.name}»"
        }
    }

    /** Aggiunge file e cartelle nella cartella [folder] dello ZIP (quelli con lo stesso nome vengono sostituiti). */
    fun add(ctx: Context, file: File, folder: String, sources: List<File>, done: () -> Unit) {
        FileOps.launchOp(ctx, "Aggiunta allo ZIP") { job ->
            val protected = ZipFile(file).use { z -> z.fileHeaders.filter { it.isEncrypted } }
            var password: String? = null
            if (protected.isNotEmpty()) ZipReader(file).use { r -> password = passwordFor(file, r, r.entries) }
            val (bytes, count) = FileOps.measure(sources)
            job.totals(bytes, count)
            editZip(file) { zip ->
                password?.let { zip.setPassword(it.toCharArray()) }
                val context = coroutineContext
                for (source in sources) {
                    val root = source.parentFile ?: source
                    for (f in source.walkTopDown()) {
                        context.ensureActive()
                        if (f.path == file.path || f.name.endsWith(".edit.zip")) continue
                        val rel = f.absolutePath.removePrefix(root.absolutePath).trimStart('/')
                        val name = (if (folder.isEmpty()) rel else "$folder/$rel") + if (f.isDirectory) "/" else ""
                        if (f.isDirectory) {
                            if (zip.getFileHeader(name) == null) f.inputStream0().use { zip.addStream(it, parameters(name, f, CompressionLevel.NORMAL, null)) }
                            continue
                        }
                        job.file(f.name, f.length())
                        zip.getFileHeader(name)?.let { zip.removeFile(it) }
                        val input = Counting(f.inputStream()) { n ->
                            context.ensureActive()
                            while (job.paused) Thread.sleep(200)
                            job.bytes(n.toLong())
                        }
                        input.use { zip.addStream(it, parameters(name, f, CompressionLevel.NORMAL, password)) }
                        job.fileDone()
                    }
                }
            }
            withContext(Dispatchers.Main) { done() }
            "Aggiunti a «${file.name}»"
        }
    }

    /** Impostazioni di una voce di uno ZIP. [level] NO_COMPRESSION = solo archiviato. */
    fun parameters(name: String, f: File, level: CompressionLevel, password: String?, compatible: Boolean = false) = ZipParameters().apply {
        fileNameInZip = name
        lastModifiedFileTime = f.lastModified()
        val dir = name.endsWith("/")
        if (dir || level == CompressionLevel.NO_COMPRESSION) {
            compressionMethod = CompressionMethod.STORE
            entrySize = if (dir) 0 else f.length()
        } else {
            compressionMethod = CompressionMethod.DEFLATE
            compressionLevel = level
        }
        if (password != null && !dir) {
            isEncryptFiles = true
            encryptionMethod = if (compatible) EncryptionMethod.ZIP_STANDARD else EncryptionMethod.AES
        }
    }

    private fun File.inputStream0(): InputStream = java.io.ByteArrayInputStream(ByteArray(0))

    private class Counting(input: InputStream, private val onRead: (Int) -> Unit) : FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it >= 0) onRead(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) onRead(it) }
    }

    private fun clean(path: String) = path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")

    /** Scrive in un file temporaneo e sostituisce [out] solo se è andato tutto bene. */
    private fun partOf(out: File) = File(out.parentFile, ".${out.name.takeLast(80)}.part")

    private fun finishPart(part: File, out: File, time: Long) {
        if (!part.renameTo(out)) { part.delete(); throw IOException("Impossibile salvare ${out.name}") }
        if (time > 0) out.setLastModified(time)
    }

    // ---------- ZIP ----------

    private class ZipReader(file: File) : Reader {
        private val zip = ZipFile(file).apply { charset = Charsets.UTF_8 }
        private val headers: List<FileHeader> = zip.fileHeaders
        override val entries = headers.mapIndexedNotNull { i, h ->
            val path = clean(h.fileName)
            if (path.isEmpty()) null
            else ArcEntry(path, h.isDirectory, h.uncompressedSize.coerceAtLeast(0), h.lastModifiedTimeEpoch, h.isEncrypted, i)
        }

        override fun check(password: String): Boolean {
            val h = headers.filter { it.isEncrypted && !it.isDirectory }.minByOrNull { it.compressedSize } ?: return true
            return try {
                zip.setPassword(password.toCharArray())
                zip.getInputStream(h).use { input -> val buf = ByteArray(COPY_BUFFER); while (input.read(buf) >= 0) Unit }
                true
            } catch (e: IOException) { false }
        }

        override suspend fun extract(plan: Map<Int, File>, password: String?, job: JobTracker?): Int {
            password?.let { zip.setPassword(it.toCharArray()) }
            var failed = 0
            for ((i, out) in plan) {
                coroutineContext.ensureActive()
                val h = headers[i]
                out.parentFile?.mkdirs()
                job?.file(out.name, h.uncompressedSize)
                val part = partOf(out)
                try {
                    zip.getInputStream(h).use { input ->
                        FileOutputStream(part).use { os ->
                            val context = coroutineContext
                            input.pump(os) { r -> context.ensureActive(); job?.gate(); job?.bytes(r.toLong()) }
                        }
                    }
                    finishPart(part, out, h.lastModifiedTimeEpoch)
                    job?.fileDone()
                } catch (e: ZipException) {
                    AppLog.w("File", "${h.fileName}: ${e.message}")
                    failed++
                } finally { part.delete() }
            }
            return failed
        }

        override fun close() = zip.close()
    }

    // ---------- 7-Zip (RAR, 7z, TAR, GZ...) ----------

    private class OpenCallback(private val password: String?) : IArchiveOpenCallback, ICryptoGetTextPassword {
        var asked = false
        override fun setTotal(files: Long?, bytes: Long?) {}
        override fun setCompleted(files: Long?, bytes: Long?) {}
        override fun cryptoGetTextPassword(): String { asked = true; return password.orEmpty() }
    }

    private class SevenReader(private val file: File, password: String?, fallbackName: String) : Reader {
        private val raf = RandomAccessFile(file, "r")
        private val archive: IInArchive
        private var openPassword = password

        init {
            val callback = OpenCallback(password)
            archive = try {
                SevenZip.openInArchive(null, RandomAccessFileInStream(raf), callback)
            } catch (e: Exception) {
                raf.close()
                if (callback.asked) throw NeedPassword()
                throw IOException("${file.name} non si può aprire: formato non supportato o file danneggiato")
            }
        }

        override val entries: List<ArcEntry> = (0 until archive.numberOfItems).mapNotNull { i ->
            val path = clean((archive.getProperty(i, PropID.PATH) as? String).orEmpty().ifEmpty { fallbackName })
            if (path.isEmpty()) null else ArcEntry(
                path, archive.getProperty(i, PropID.IS_FOLDER) as? Boolean == true,
                (archive.getProperty(i, PropID.SIZE) as? Long) ?: 0,
                (archive.getProperty(i, PropID.LAST_MODIFICATION_TIME) as? Date)?.time ?: 0,
                archive.getProperty(i, PropID.ENCRYPTED) as? Boolean == true, i
            )
        }

        override fun check(password: String): Boolean {
            val e = entries.filter { it.encrypted && !it.isDir }.minByOrNull { it.size } ?: return true
            var ok = false
            try {
                archive.extract(intArrayOf(e.index), true, object : Callback(password) {
                    override fun getStream(index: Int, extractAskMode: ExtractAskMode): ISequentialOutStream? = null
                    override fun setOperationResult(extractOperationResult: ExtractOperationResult) {
                        ok = extractOperationResult == ExtractOperationResult.OK
                    }
                })
            } catch (_: SevenZipException) { }
            return ok
        }

        /** Il contenuto del primo elemento (usato per tar.gz). */
        fun decompress(out: File) {
            var ok = false
            FileOutputStream(out).use { os ->
                archive.extract(intArrayOf(0), false, object : Callback(openPassword) {
                    override fun getStream(index: Int, extractAskMode: ExtractAskMode) =
                        if (extractAskMode != ExtractAskMode.EXTRACT) null else ISequentialOutStream { data -> os.write(data); data.size }
                    override fun setOperationResult(extractOperationResult: ExtractOperationResult) {
                        ok = extractOperationResult == ExtractOperationResult.OK
                    }
                })
            }
            if (!ok) { out.delete(); throw IOException("${file.name} è danneggiato") }
        }

        override suspend fun extract(plan: Map<Int, File>, password: String?, job: JobTracker?): Int {
            if (plan.isEmpty()) return 0
            val context = coroutineContext
            var done = 0
            var out: File? = null
            var stream: FileOutputStream? = null
            val times = entries.associate { it.index to it.time }
            var time = 0L
            val callback = object : Callback(password ?: openPassword) {
                override fun getStream(index: Int, extractAskMode: ExtractAskMode): ISequentialOutStream? {
                    out = null
                    val target = plan[index] ?: return null
                    if (extractAskMode != ExtractAskMode.EXTRACT) return null
                    target.parentFile?.mkdirs()
                    job?.file(target.name, 0)
                    val os = FileOutputStream(partOf(target))
                    out = target
                    stream = os
                    time = times[index] ?: 0
                    return ISequentialOutStream { data ->
                        if (!context.isActiveNow()) throw SevenZipException("Annullato")
                        while (job?.paused == true) Thread.sleep(200)
                        os.write(data)
                        job?.bytes(data.size.toLong())
                        data.size
                    }
                }

                override fun setOperationResult(extractOperationResult: ExtractOperationResult) {
                    val target = out ?: return
                    out = null
                    stream?.close()
                    if (extractOperationResult == ExtractOperationResult.OK) {
                        finishPart(partOf(target), target, time)
                        done++
                        job?.fileDone()
                    } else partOf(target).delete()
                }
            }
            try {
                archive.extract(plan.keys.sorted().toIntArray(), false, callback)
            } catch (e: SevenZipException) {
                context.ensureActive()
                throw IOException("Estrazione non riuscita: ${e.message}")
            } finally {
                stream?.close()
                out?.let { partOf(it).delete() }
            }
            return plan.size - done
        }

        override fun close() {
            try { archive.close() } finally { raf.close() }
        }
    }

    private fun kotlin.coroutines.CoroutineContext.isActiveNow() = this[kotlinx.coroutines.Job]?.isActive != false

    private abstract class Callback(private val password: String?) : IArchiveExtractCallback, ICryptoGetTextPassword {
        override fun setTotal(total: Long) {}
        override fun setCompleted(complete: Long) {}
        override fun prepareOperation(extractAskMode: ExtractAskMode) {}
        override fun cryptoGetTextPassword(): String = password.orEmpty()
    }
}
