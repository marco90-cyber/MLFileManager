package com.marco90.mlfilemanager.net

import android.util.Base64
import com.marco90.mlfilemanager.data.COPY_BUFFER
import com.marco90.mlfilemanager.data.invalidName
import com.marco90.mlfilemanager.data.mimeOf
import com.marco90.mlfilemanager.data.uniqueFile
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Accesso da browser: sfoglia, scarica (anche cartelle in zip e video in streaming), carica
 * (anche trascinando), crea cartelle, rinomina, sposta ed elimina.
 * GPL-3.0; alcune funzioni derivano da Homedroid, vedi [WebFiles].
 */
class HttpServer(
    port: Int,
    private val root: File,
    private val userName: String,
    private val password: String,
    private val showHidden: Boolean,
    private val readOnly: Boolean,
    /** La pagina web (assets/web.html). */
    private val webPage: String,
) : NanoHTTPD(port) {

    private val WRITES = setOf("/put", "/mkdir", "/delete", "/move")
    private val fs = ShareFs(root)
    /** IP dei browser visti di recente. */
    private val seen = ConcurrentHashMap<String, Long>()

    fun recentClients(): Int {
        val limit = System.currentTimeMillis() - 60_000
        seen.values.removeIf { it < limit }
        return seen.size
    }

    fun startServer() = start(SOCKET_READ_TIMEOUT, false)

    override fun serve(session: IHTTPSession): Response {
        if (!authorized(session)) {
            return text(Response.Status.UNAUTHORIZED, "Nome utente e password richiesti").apply {
                addHeader("WWW-Authenticate", "Basic realm=\"MLFileManager\", charset=\"UTF-8\"")
            }
        }
        session.remoteIpAddress?.let { seen[it] = System.currentTimeMillis() }
        if (session.uri in WRITES) when {
            session.headers["x-ml-request"] == null -> return text(Response.Status.FORBIDDEN, "Richiesta rifiutata")
            readOnly -> return text(Response.Status.FORBIDDEN, "Sola lettura")
            session.method != Method.POST && session.method != Method.PUT -> return text(Response.Status.METHOD_NOT_ALLOWED, "Usa POST")
        }
        return try {
            when (session.uri) {
                "/", "/browse" -> newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", webPage)
                "/api/list" -> list(param(session, "path") ?: "/")
                "/api/photos" -> photos(param(session, "path") ?: "/")
                "/thumb" -> thumb(param(session, "path") ?: "")
                "/dl" -> download(session, param(session, "path") ?: "")
                "/put" -> put(session)
                "/api/transfers" -> json(Transfers.json())
                "/move" -> move(session)
                "/mkdir" -> mkdir(session)
                "/delete" -> delete(session)
                else -> text(Response.Status.NOT_FOUND, "Non trovato")
            }
        } catch (e: Exception) {
            text(Response.Status.INTERNAL_ERROR, "Errore: ${e.message}")
        }
    }

    private fun authorized(s: IHTTPSession): Boolean {
        val h = s.headers["authorization"] ?: return false
        if (!h.startsWith("Basic ")) return false
        val decoded = try { String(Base64.decode(h.removePrefix("Basic ").trim(), Base64.DEFAULT), Charsets.UTF_8) } catch (_: Exception) { return false }
        return decoded.substringBefore(':').trim().equals(userName, ignoreCase = true) && decoded.substringAfter(':') == password
    }

    private fun param(s: IHTTPSession, name: String): String? = s.parameters[name]?.firstOrNull()

    private fun resolve(vpath: String): File? = fs.resolve(vpath)
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun text(status: Response.Status, msg: String) = newFixedLengthResponse(status, "text/plain; charset=utf-8", msg)

    private fun json(content: String) = newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", content).apply {
        addHeader("Cache-Control", "no-store")
    }

    /** Scarica (o mostra, con inline=1) un file, anche a pezzi così i video scorrono; le cartelle come zip. */
    private fun download(session: IHTTPSession, path: String): Response {
        val f = resolve(path)
        if (f == null || !f.exists()) return text(Response.Status.NOT_FOUND, "File non trovato")
        val client = session.remoteIpAddress ?: "?"
        if (f.isDirectory) {
            val name = if (fs.isRoot(f) && fs.virtual(f) == "/") "Memoria.zip" else "${f.name}.zip"
            val h = Transfers.begin(name, "Browser", false, client, -1)
            return newChunkedResponse(Response.Status.OK, "application/zip", Transfers.CountingInput(WebFiles.zip(f, showHidden), h, -1)).apply {
                addHeader("Content-Disposition", "attachment; filename*=UTF-8''${enc(name)}")
            }
        }
        val size = f.length()
        val type = mimeOf(f.name)
        // Nel browser solo video, audio e immagini: il resto potrebbe eseguire script in questa pagina
        val inline = param(session, "inline") == "1" && viewable(type)
        val slice = WebFiles.slice(session.headers["range"], size)
            ?: return text(Response.Status.RANGE_NOT_SATISFIABLE, "").apply { addHeader("Content-Range", "bytes */$size") }
        var input = WebFiles.open(f, slice.start)
        if (!inline) input = Transfers.CountingInput(input, Transfers.begin(f.name, "Browser", false, client, slice.count), slice.count)
        val status = if (slice.partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK
        return newFixedLengthResponse(status, type, input, slice.count).apply {
            addHeader("Content-Disposition", (if (inline) "inline" else "attachment") + "; filename*=UTF-8''${enc(f.name)}")
            addHeader("Accept-Ranges", "bytes")
            addHeader("X-Content-Type-Options", "nosniff")
            if (slice.partial) addHeader("Content-Range", "bytes ${slice.start}-${slice.end}/$size")
        }
    }

    private fun viewable(type: String) =
        type.startsWith("video/") || type.startsWith("audio/") || (type.startsWith("image/") && !type.contains("svg"))

    /** Rinomina (name) o sposta in un'altra cartella (to). */
    private fun move(s: IHTTPSession): Response {
        s.parseBody(HashMap())
        val f = resolve(param(s, "path") ?: "")
        if (f == null || !f.exists() || fs.isRoot(f)) return text(Response.Status.BAD_REQUEST, "Percorso non valido")
        val newName = param(s, "name")?.trim()
        val to = param(s, "to")
        val dir = if (to == null) f.parentFile else resolve(to)
        if (dir == null || !dir.isDirectory) return text(Response.Status.NOT_FOUND, "Cartella non trovata")
        val name = newName ?: f.name
        if (invalidName(name) != null || name == "." || name == "..") return text(Response.Status.BAD_REQUEST, "Nome non valido")
        return try {
            WebFiles.move(f, File(dir, name))
            Net.scan(f)
            Net.scan(File(dir, name))
            text(Response.Status.OK, "OK")
        } catch (e: IOException) {
            text(Response.Status.CONFLICT, e.message ?: "Impossibile spostare")
        }
    }

    /** Le cartelle di un file trascinato insieme alla sua cartella ("foto/estate/"), create se mancano. */
    private fun subDir(dir: File, rel: String): File? {
        var d = dir
        for (seg in rel.split('/').filter { it.isNotEmpty() }) {
            if (invalidName(seg) != null || seg == "." || seg == "..") return null
            d = File(d, seg)
        }
        return d.takeIf { it.isDirectory || it.mkdirs() }
    }

    /**
     * Caricamento "grezzo": il browser invia il file così com'è (corpo della richiesta),
     * così il telefono vede avanzamento e velocità mentre arriva e non serve una copia temporanea.
     */
    private fun put(s: IHTTPSession): Response {
        val base = resolve(param(s, "path") ?: "/")
        if (base == null || !base.isDirectory) return text(Response.Status.NOT_FOUND, "Cartella non trovata")
        val dir = subDir(base, param(s, "rel") ?: "") ?: return text(Response.Status.BAD_REQUEST, "Cartella non valida")
        val name = cleanName(param(s, "name"))
            ?: return text(Response.Status.BAD_REQUEST, "Nome non valido")
        val len = s.headers["content-length"]?.toLongOrNull() ?: return text(Response.Status.BAD_REQUEST, "Dimensione mancante")
        val target = uniqueFile(dir, name)
        val part = File(dir, ".${target.name}.part")
        val h = Transfers.begin(target.name, "Browser", true, s.remoteIpAddress ?: "?", len)
        try {
            val input = s.inputStream
            FileOutputStream(part).use { out ->
                val buf = ByteArray(COPY_BUFFER)
                var left = len
                while (left > 0) {
                    val r = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (r < 0) break
                    out.write(buf, 0, r)
                    left -= r
                    h.add(r.toLong())
                }
                if (left > 0) throw IOException("Caricamento interrotto")
            }
            if (!part.renameTo(target)) throw IOException("Impossibile salvare il file")
            h.end(true)
            Net.scan(target)
            return text(Response.Status.OK, "OK")
        } catch (e: Exception) {
            part.delete()
            h.end(false)
            throw e
        }
    }

    private fun mkdir(s: IHTTPSession): Response {
        s.parseBody(HashMap())
        val dir = resolve(param(s, "path") ?: "/")
        val name = param(s, "name")?.trim().orEmpty()
        if (dir == null || invalidName(name) != null) return text(Response.Status.BAD_REQUEST, "Nome non valido")
        return if (File(dir, name).mkdirs()) text(Response.Status.OK, "OK")
        else text(Response.Status.CONFLICT, "Impossibile creare")
    }

    private fun delete(s: IHTTPSession): Response {
        s.parseBody(HashMap())
        val f = resolve(param(s, "path") ?: "")
        if (f == null || fs.isRoot(f)) return text(Response.Status.BAD_REQUEST, "Percorso non valido")
        val ok = try { WebFiles.deleteTree(f.toPath()); true } catch (_: IOException) { false }
        Net.scan(f)
        return if (ok) text(Response.Status.OK, "OK")
        else text(Response.Status.CONFLICT, "Impossibile eliminare")
    }

    /** Tutte le foto e i video sotto una cartella, per la galleria. */
    private fun photos(path: String): Response {
        val dir = resolve(path)
        if (dir == null || !dir.isDirectory) return text(Response.Status.NOT_FOUND, "Cartella non trovata")
        return json(WebGallery.list(fs, dir, showHidden).toString())
    }

    private fun thumb(path: String): Response {
        val f = resolve(path)
        val bytes = if (f != null && f.isFile) WebGallery.thumbnail(f) else null
        if (bytes == null) return text(Response.Status.NOT_FOUND, "Miniatura non disponibile")
        return newFixedLengthResponse(Response.Status.OK, "image/jpeg", bytes.inputStream(), bytes.size.toLong()).apply {
            addHeader("Cache-Control", "private, max-age=86400")
        }
    }

    /** Il contenuto di una cartella per la pagina web. */
    private fun list(path: String): Response {
        val dir = resolve(path)
        if (dir == null || !dir.isDirectory) return text(Response.Status.NOT_FOUND, "Cartella non trovata")
        val atRoot = fs.isRoot(dir) // solo qui compaiono le altre memorie
        val entries = JSONArray()
        for ((name, f) in fs.list(dir, showHidden)) entries.put(
            JSONObject().put("name", name).put("dir", f.isDirectory)
                .put("size", if (f.isDirectory) 0L else f.length()).put("modified", f.lastModified())
                .put("volume", atRoot && f.isDirectory && fs.isRoot(f))
        )
        val json = JSONObject().put("free", dir.usableSpace).put("readOnly", readOnly).put("entries", entries)
        return json(json.toString())
    }

    /** Nome di file arrivato dal browser: senza cartelle davanti e senza caratteri non ammessi. */
    private fun cleanName(raw: String?): String? {
        val n = (raw ?: "file").substringAfterLast('/').substringAfterLast('\\').trim().ifEmpty { "file" }
        return n.takeIf { invalidName(it) == null && it != "." && it != ".." }
    }
}
