package com.marco90.mlfilemanager.net

import com.marco90.mlfilemanager.data.COPY_BUFFER
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Piccolo server FTP (modalità passiva e attiva), radice = memoria principale.
 * Accesso con il nome utente e la password scelti nell'app.
 */
class FtpServer(
    private val root: File,
    private val port: Int,
    private val userName: String,
    private val password: String,
    private val showHidden: Boolean,
    private val readOnly: Boolean,
    private val onClients: (Int) -> Unit,
) {
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    @Volatile private var running = false
    private val clients = AtomicInteger(0)
    private val fs = ShareFs(root)

    fun start() {
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(port))
        server = s
        running = true
        thread(name = "ftp-accept", isDaemon = true) {
            while (running) {
                val c = try { s.accept() } catch (_: IOException) { break }
                pool.execute { Session(c).run() }
            }
        }
    }

    fun stop() {
        running = false
        try { server?.close() } catch (_: IOException) { }
        pool.shutdownNow()
    }

    private inner class Session(private val ctrl: Socket) {
        private val reader = BufferedReader(InputStreamReader(ctrl.getInputStream(), Charsets.UTF_8))
        private val writer = BufferedWriter(OutputStreamWriter(ctrl.getOutputStream(), Charsets.UTF_8))
        private var cwd = "/"
        private var user: String? = null
        private var authed = false
        private var pasv: ServerSocket? = null
        private var active: InetSocketAddress? = null
        private var renameFrom: File? = null
        private var rest = 0L

        private fun reply(s: String) {
            writer.write(s)
            writer.write("\r\n")
            writer.flush()
        }

        fun run() {
            onClients(clients.incrementAndGet())
            try {
                ctrl.soTimeout = 15 * 60 * 1000
                reply("220 MLFileManager FTP ready|${Discovery.bannerName}")
                while (running) {
                    val line = reader.readLine() ?: break
                    val cmd = line.substringBefore(' ').uppercase(Locale.ROOT)
                    val arg = if (line.contains(' ')) line.substringAfter(' ') else ""
                    if (!handle(cmd, arg)) break
                }
            } catch (_: Exception) {
            } finally {
                try { pasv?.close() } catch (_: IOException) { }
                try { ctrl.close() } catch (_: IOException) { }
                onClients(clients.decrementAndGet())
            }
        }

        /** false = chiudi la sessione. */
        private fun handle(cmd: String, arg: String): Boolean {
            when (cmd) {
                "USER" -> { user = arg; authed = false; reply("331 Please specify the password") ; return true }
                "PASS" -> {
                    if (user.orEmpty().trim().equals(userName, ignoreCase = true) && arg == password) { authed = true; reply("230 Login successful") }
                    else reply("530 Login incorrect")
                    return true
                }
                "QUIT" -> { reply("221 Goodbye"); return false }
                "SYST" -> { reply("215 UNIX Type: L8"); return true }
                "FEAT" -> {
                    reply("211-Features:\r\n UTF8\r\n MLSD\r\n MLST type*;size*;modify*;\r\n SIZE\r\n MDTM\r\n MFMT\r\n EPSV\r\n PASV\r\n REST STREAM\r\n211 End")
                    return true
                }
                "OPTS" -> { reply("200 OK"); return true }
                "NOOP" -> { reply("200 OK"); return true }
            }
            if (!authed) { reply("530 Please login with USER and PASS"); return true }
            when (cmd) {
                "PWD", "XPWD" -> reply("257 \"${cwd.replace("\"", "\"\"")}\"")
                "CWD", "XCWD" -> {
                    val f = resolve(arg)
                    if (f != null && f.isDirectory) { cwd = virtual(f); reply("250 Directory successfully changed") } else reply("550 Failed to change directory")
                }
                "CDUP", "XCUP" -> {
                    val f = resolve("..")
                    if (f != null) cwd = virtual(f)
                    reply("250 Directory successfully changed")
                }
                "TYPE", "MODE", "STRU" -> reply("200 OK")
                "PASV" -> {
                    pasv?.close()
                    val ss = ServerSocket(0)
                    pasv = ss
                    active = null
                    val ip = localIpv4()
                    val p = ss.localPort
                    reply("227 Entering Passive Mode (${ip.replace('.', ',')},${p / 256},${p % 256})")
                }
                "EPSV" -> {
                    pasv?.close()
                    val ss = ServerSocket(0)
                    pasv = ss
                    active = null
                    reply("229 Entering Extended Passive Mode (|||${ss.localPort}|)")
                }
                "PORT" -> {
                    val n = arg.split(',').mapNotNull { it.trim().toIntOrNull() }
                    if (n.size != 6) { reply("501 Syntax error in parameters"); return true }
                    active = InetSocketAddress("${n[0]}.${n[1]}.${n[2]}.${n[3]}", n[4] * 256 + n[5])
                    pasv?.close(); pasv = null
                    reply("200 OK")
                }
                "EPRT" -> {
                    val d = arg.firstOrNull()?.toString() ?: "|"
                    val parts = arg.split(d)
                    if (parts.size < 4) { reply("501 Syntax error in parameters"); return true }
                    active = InetSocketAddress(parts[2], parts[3].toIntOrNull() ?: 0)
                    pasv?.close(); pasv = null
                    reply("200 OK")
                }
                "LIST", "NLST", "MLSD" -> {
                    val path = arg.split(' ').filterNot { it.startsWith("-") }.joinToString(" ")
                    val dir = if (path.isBlank()) resolve(".") else resolve(path)
                    if (dir == null || !dir.exists()) { reply("550 File not found"); return true }
                    val files = if (dir.isDirectory) fs.list(dir, showHidden) else listOf(dir.name to dir)
                    val text = buildString {
                        for ((name, f) in files) {
                            when (cmd) {
                                "NLST" -> append(name)
                                "MLSD" -> append(facts(f)).append(' ').append(name)
                                else -> append(lsLine(name, f))
                            }
                            append("\r\n")
                        }
                    }
                    reply("150 Here comes the directory listing")
                    val data = openData() ?: run { reply("425 Can't open data connection"); return true }
                    data.use { it.getOutputStream().write(text.toByteArray(Charsets.UTF_8)) }
                    reply("226 Directory send OK")
                }
                "MLST" -> {
                    val f = if (arg.isBlank()) resolve(".") else resolve(arg)
                    if (f == null || !f.exists()) reply("550 File not found")
                    else reply("250-Listing\r\n ${facts(f)} ${virtual(f)}\r\n250 End")
                }
                "SIZE" -> {
                    val f = resolve(arg)
                    if (f != null && f.isFile) reply("213 ${f.length()}") else reply("550 File not found")
                }
                "MDTM" -> {
                    val f = resolve(arg)
                    if (f != null && f.exists()) reply("213 ${stamp(f.lastModified())}") else reply("550 File not found")
                }
                "MFMT" -> {
                    if (readOnly) { reply("550 Permission denied (read-only)"); return true }
                    val time = arg.substringBefore(' ')
                    val f = resolve(arg.substringAfter(' '))
                    val ms = try { stampFmt.get()!!.parse(time)?.time } catch (_: Exception) { null }
                    if (f != null && ms != null && f.isFile && f.setLastModified(ms)) { Net.scan(f); reply("213 Modify=$time; ${virtual(f)}") }
                    else reply("550 Could not set time")
                }
                "REST" -> { rest = arg.toLongOrNull() ?: 0L; reply("350 Restart position accepted ($rest)") }
                "RETR" -> {
                    val f = resolve(arg)
                    if (f == null || !f.isFile) { reply("550 Failed to open file"); return true }
                    reply("150 Opening data connection for ${f.name}")
                    val data = openData() ?: run { reply("425 Can't open data connection"); return true }
                    val h = Transfers.begin(f.name, "FTP", false, ctrl.inetAddress?.hostAddress ?: "?", (f.length() - rest).coerceAtLeast(0))
                    try {
                        data.use { s ->
                            FileInputStream(f).use { input ->
                                if (rest > 0) input.skip(rest)
                                input.copyTo(Transfers.CountingOutput(s.getOutputStream(), h), COPY_BUFFER)
                            }
                        }
                        h.end(true)
                        reply("226 Transfer complete")
                    } catch (e: IOException) { h.end(false); reply("426 Connection closed; transfer aborted") }
                    rest = 0
                }
                "STOR", "APPE" -> {
                    if (readOnly) { reply("550 Permission denied (read-only)"); return true }
                    val f = resolve(arg) ?: run { reply("550 Invalid path"); return true }
                    reply("150 Ok to send data")
                    val data = openData() ?: run { reply("425 Can't open data connection"); return true }
                    // La dimensione di un file in arrivo via FTP non è nota: si mostrano byte ricevuti e velocità
                    val h = Transfers.begin(f.name, "FTP", true, ctrl.inetAddress?.hostAddress ?: "?", -1)
                    try {
                        data.use { sock ->
                            val input = Transfers.CountingInput(sock.getInputStream(), h, -1)
                            if (rest > 0 && cmd == "STOR") {
                                RandomAccessFile(f, "rw").use { raf ->
                                    raf.seek(rest)
                                    val buf = ByteArray(COPY_BUFFER)
                                    while (true) { val r = input.read(buf); if (r < 0) break; raf.write(buf, 0, r) }
                                }
                            } else {
                                FileOutputStream(f, cmd == "APPE").use { out -> input.copyTo(out, COPY_BUFFER) }
                            }
                        }
                        h.end(true)
                        Net.scan(f)
                        reply("226 Transfer complete")
                    } catch (e: IOException) { h.end(false); reply("426 Connection closed; transfer aborted") }
                    rest = 0
                }
                "DELE" -> {
                    if (readOnly) { reply("550 Permission denied (read-only)"); return true }
                    val f = resolve(arg)
                    if (f != null && f.isFile && f.delete()) { Net.scan(f); reply("250 Delete operation successful") } else reply("550 Delete operation failed")
                }
                "MKD", "XMKD" -> {
                    if (readOnly) { reply("550 Permission denied (read-only)"); return true }
                    val f = resolve(arg)
                    if (f != null && f.mkdirs()) reply("257 \"${virtual(f)}\" created") else reply("550 Create directory operation failed")
                }
                "RMD", "XRMD" -> {
                    if (readOnly) { reply("550 Permission denied (read-only)"); return true }
                    val f = resolve(arg)
                    if (f != null && f.isDirectory && !fs.isRoot(f) && f.deleteRecursively()) { Net.scan(f); reply("250 Remove directory operation successful") } else reply("550 Delete operation failed")
                }
                "RNFR" -> {
                    if (readOnly) { reply("550 Permission denied (read-only)"); return true }
                    val f = resolve(arg)
                    if (f != null && f.exists() && !fs.isRoot(f)) { renameFrom = f; reply("350 Ready for RNTO") } else reply("550 File not found")
                }
                "RNTO" -> {
                    val from = renameFrom
                    val to = resolve(arg)
                    renameFrom = null
                    if (from != null && to != null && from.renameTo(to)) { Net.scan(from); Net.scan(to); reply("250 Rename successful") } else reply("550 Rename failed")
                }
                "ABOR" -> reply("226 OK")
                "SITE" -> {
                    // SITE INDEX <cartella>: analizza le foto per la ricerca (lo usa MLFoto); risponde quante mancano
                    if (Indexer.AVAILABLE && arg.startsWith("INDEX ", ignoreCase = true)) {
                        val dir = resolve(arg.substringAfter(' '))
                        if (dir != null && dir.isDirectory) reply("200 ${Indexer.request(dir, keep = true)}")
                        else reply("550 Folder not found")
                        return true
                    }
                    // SITE RMEMPTY <cartella>: toglie solo una cartella vuota (spostamenti senza perdere file nascosti)
                    if (arg.startsWith("RMEMPTY ", ignoreCase = true)) {
                        val dir = resolve(arg.substringAfter(' '))
                        if (!readOnly && dir != null && dir.isDirectory && !fs.isRoot(dir) && dir.delete()) { Net.scan(dir); reply("200 Removed") }
                        else reply("550 Folder not empty")
                        return true
                    }
                    val ip = if (arg.equals("TAILSCALE", ignoreCase = true)) Tailscale.address() else null
                    // SITE SPACE <cartella>: spazio totale e libero di quella memoria (lo usa MLFoto)
                    val space = if (arg.startsWith("SPACE", ignoreCase = true)) {
                        var f = resolve(arg.substringAfter(' ', "/"))
                        while (f != null && !f.exists()) f = f.parentFile
                        f?.let { "${it.totalSpace} ${it.usableSpace}" }
                    } else null
                    val answer = ip ?: space
                    if (answer != null) reply("200 $answer") else reply("202 Command not implemented, superfluous")
                }
                "ALLO" -> reply("202 Command not implemented, superfluous")
                else -> reply("502 Command not implemented")
            }
            return true
        }

        private fun openData(): Socket? = try {
            val p = pasv
            if (p != null) {
                p.soTimeout = 30_000
                val s = p.accept()
                p.close()
                pasv = null
                s
            } else {
                active?.let { a -> Socket().apply { connect(a, 15_000) } }
            }
        } catch (_: IOException) { null }

        private fun localIpv4(): String {
            val la: InetAddress = ctrl.localAddress
            if (la is Inet4Address) return la.hostAddress ?: "0.0.0.0"
            val h = la.hostAddress ?: ""
            if (h.contains('.')) return h.substringAfterLast(':')
            return Net.addresses().firstOrNull()?.second ?: "0.0.0.0"
        }

        /** Da percorso FTP a file reale, senza poter uscire dalla radice. */
        private fun resolve(arg: String): File? =
            fs.resolve(if (arg.startsWith("/")) arg else "$cwd/$arg")

        private fun virtual(f: File): String = fs.virtual(f)
    }

    /** SimpleDateFormat non è thread-safe: uno per thread (ogni client FTP ha il suo). */
    private val stampFmt = ThreadLocal.withInitial {
        SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    }
    private val lsRecentFmt = ThreadLocal.withInitial { SimpleDateFormat("MMM dd HH:mm", Locale.US) }
    private val lsOldFmt = ThreadLocal.withInitial { SimpleDateFormat("MMM dd  yyyy", Locale.US) }

    private fun stamp(ms: Long): String = stampFmt.get()!!.format(Date(ms))

    private fun facts(f: File): String =
        "type=${if (f.isDirectory) "dir" else "file"};size=${if (f.isDirectory) 0 else f.length()};modify=${stamp(f.lastModified())};"

    private fun lsLine(name: String, f: File): String {
        val perm = if (f.isDirectory) "drwxr-xr-x" else "-rw-r--r--"
        val sixMonths = 180L * 24 * 3600 * 1000
        val recent = System.currentTimeMillis() - f.lastModified() < sixMonths
        val date = (if (recent) lsRecentFmt else lsOldFmt).get()!!.format(Date(f.lastModified()))
        val size = if (f.isDirectory) 4096 else f.length()
        return String.format(Locale.US, "%s 1 ml ml %13d %s %s", perm, size, date, name)
    }
}
