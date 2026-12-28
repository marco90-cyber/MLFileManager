/*
 * MLFileManager - GPL-3.0 (vedi LICENSE).
 *
 * Gran parte di questo file viene da Homedroid, FileBrowser.kt (commit 8098b38),
 * https://github.com/sudiptacmd/homedroid - di Sudipta Goswami, GPL-3.0.
 * Adattato a MLFileManager il 23 dicembre 2026 (server NanoHTTPD, cartelle
 * di rete, avanzamento dei trasferimenti).
 */
package com.marco90.mlfilemanager.net

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object WebFiles {
    private val RANGE = Regex("""bytes=(\d*)-(\d*)""")

    /** Pezzo di file chiesto dal browser ([partial]), oppure tutto il file. */
    class Slice(val start: Long, val end: Long, val partial: Boolean) {
        val count get() = if (end < start) 0L else end - start + 1
    }

    /** Legge l'intestazione Range; null = intervallo impossibile (416). */
    fun slice(header: String?, size: Long): Slice? {
        var start = 0L
        var end = size - 1
        val whole = Slice(start, end, false)
        val m = header?.let { RANGE.matchEntire(it.trim()) } ?: return whole
        val (a, b) = m.destructured
        when {
            a.isEmpty() && b.isNotEmpty() -> start = maxOf(0, size - (b.toLongOrNull() ?: return whole))
            a.isNotEmpty() -> {
                start = a.toLongOrNull() ?: return whole
                if (b.isNotEmpty()) end = minOf(end, b.toLongOrNull() ?: return whole)
            }
            else -> return whole
        }
        if (start > end || start >= size) return null
        return Slice(start, end, true)
    }

    /** Il file a partire da [start]. */
    fun open(f: File, start: Long): InputStream = FileInputStream(f).apply { channel.position(start) }

    /** Una cartella come zip, senza compressione: le foto non si riducono e i telefoni sono lenti. */
    fun zip(dir: File, showHidden: Boolean): InputStream {
        val input = PipedInputStream(1 shl 16)
        val output = PipedOutputStream(input)
        Thread({
            try {
                output.use { writeZip(dir.toPath(), it, showHidden) }
            } catch (_: IOException) {
                // Il browser ha annullato
            }
        }, "zip").apply { isDaemon = true; start() }
        return input
    }

    private fun writeZip(base: Path, out: OutputStream, showHidden: Boolean) {
        val zip = ZipOutputStream(out).apply { setLevel(Deflater.NO_COMPRESSION) }
        val buf = ByteArray(1 shl 16)
        fun hidden(p: Path) = !showHidden && p.fileName.toString().startsWith(".")
        Files.walkFileTree(base, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (dir == base) return FileVisitResult.CONTINUE
                if (hidden(dir)) return FileVisitResult.SKIP_SUBTREE
                zip.putNextEntry(ZipEntry(base.relativize(dir).toString() + "/"))
                zip.closeEntry()
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (!attrs.isRegularFile || hidden(file)) return FileVisitResult.CONTINUE
                zip.putNextEntry(ZipEntry(base.relativize(file).toString()).apply { time = attrs.lastModifiedTime().toMillis() })
                FileInputStream(file.toFile()).use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        zip.write(buf, 0, n)
                    }
                }
                zip.closeEntry()
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
        })
        zip.finish()
    }

    /** Sposta o rinomina; tra memorie diverse (SD, USB) copia e poi elimina. */
    fun move(from: File, to: File) {
        if (to.exists()) throw IOException("${to.name} esiste già")
        if ((to.path + "/").startsWith(from.path + "/")) throw IOException("Non puoi spostare una cartella dentro sé stessa")
        if (from.renameTo(to)) return
        if (from.isDirectory && to.parentFile?.canWrite() != true) throw IOException("Impossibile spostare ${from.name}")
        try {
            if (!from.copyRecursively(to)) throw IOException("Impossibile spostare ${from.name}")
        } catch (e: Exception) {
            deleteTree(to.toPath())
            throw IOException("Impossibile spostare ${from.name}: ${e.message}")
        }
        deleteTree(from.toPath())
    }

    /** Elimina senza seguire i collegamenti: un link ad altrove viene rimosso, non svuotato. */
    fun deleteTree(path: Path) {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            Files.deleteIfExists(path)
            return
        }
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }
}
