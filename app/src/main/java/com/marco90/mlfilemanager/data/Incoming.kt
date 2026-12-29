package com.marco90.mlfilemanager.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Cosa ha chiesto un'altra app a MLFileManager ("Apri con", Condividi, apri cartella). */
sealed interface IncomingAction {
    /** Mostra/apri questo file (può essere una copia nella cache). */
    data class View(val file: File) : IncomingAction
    /** Apri questa cartella. */
    data class Folder(val dir: File) : IncomingAction
    /** Salva questi contenuti in una cartella a scelta (uri come testo). */
    data class Save(val uris: List<String>) : IncomingAction
}

/** Riceve gli intent in arrivo (VIEW / SEND / SEND_MULTIPLE) e li trasforma in un'azione per l'interfaccia. */
object Incoming {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _pending = MutableStateFlow<IncomingAction?>(null)
    val pending: StateFlow<IncomingAction?> = _pending
    fun consume() { _pending.value = null }

    private val FOLDER_TYPES = setOf("resource/folder", "vnd.android.document/directory", "inode/directory")

    fun handle(ctx: Context, intent: Intent?) {
        intent ?: return
        val app = ctx.applicationContext
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                AppLog.i("Incoming", "Apri con: $uri (${intent.type})")
                if (intent.type?.let { it in FOLDER_TYPES } == true) {
                    folderFromUri(uri)?.let { _pending.value = IncomingAction.Folder(it) }
                    return
                }
                scope.launch {
                    val file = try { realFile(app, uri) ?: copyToCache(app, uri) } catch (e: Exception) {
                        AppLog.e("Incoming", "Impossibile aprire $uri", e); null
                    }
                    if (file == null) { FileOps.post("Impossibile aprire il file"); return@launch }
                    // Tipi che sappiamo mostrare dentro l'app: li apriamo. Gli altri (documenti...): si salvano/mostrano in cartella.
                    val viewable = kindOf(file.name) in setOf(Kind.IMAGE, Kind.VIDEO, Kind.AUDIO, Kind.TEXT, Kind.APK, Kind.ARCHIVE) ||
                        file.name.endsWith(".pdf", true)
                    val inCache = isUnder(file, cacheRoot(app))
                    _pending.value = when {
                        viewable -> IncomingAction.View(file)
                        !inCache -> IncomingAction.Folder(file.parentFile ?: ROOT)
                        else -> IncomingAction.Save(listOf(Uri.fromFile(file).toString()))
                    }
                }
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val uris = streams(intent)
                AppLog.i("Incoming", "Condividi: ${uris.size} elementi")
                if (uris.isNotEmpty()) {
                    // Il permesso sugli uri vale finché l'activity è viva: leggiamo subito in cache solo se serve dopo.
                    _pending.value = IncomingAction.Save(uris.map { it.toString() })
                    return
                }
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (!text.isNullOrEmpty()) {
                    scope.launch {
                        val dir = cacheRoot(app).apply { mkdirs() }
                        val f = uniqueFile(dir, "Testo condiviso.txt")
                        f.writeText(text)
                        _pending.value = IncomingAction.Save(listOf(Uri.fromFile(f).toString()))
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun streams(intent: Intent): List<Uri> {
        val out = ArrayList<Uri>()
        try {
            if (intent.action == Intent.ACTION_SEND) {
                val u = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (u != null) out += u
            } else {
                val l = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                if (l != null) out += l
            }
        } catch (e: Exception) { AppLog.e("Incoming", "Lettura allegati", e) }
        intent.clipData?.let { cd ->
            if (out.isEmpty()) for (i in 0 until cd.itemCount) cd.getItemAt(i).uri?.let { out += it }
        }
        return out
    }

    private fun cacheRoot(ctx: Context) = File(ctx.cacheDir, "incoming")

    /** Cancella le copie temporanee (testo condiviso, file aperti) tra [uris], quando non servono più. */
    fun discardCopies(ctx: Context, uris: List<Uri>) = uris.forEach { u ->
        val f = u.takeIf { it.scheme == "file" }?.path?.let { File(it) }
        if (f != null && isUnder(f, cacheRoot(ctx))) f.delete()
    }

    /** Percorso reale del file, se l'uri ne ha uno leggibile (file:// o provider di sistema). */
    private fun realFile(ctx: Context, uri: Uri): File? {
        if (uri.scheme == "file") return uri.path?.let { File(it) }?.takeIf { it.isFile && it.canRead() }
        if (uri.scheme != "content") return null
        if (uri.authority == "com.android.externalstorage.documents") {
            docPath(uri)?.takeIf { it.isFile && it.canRead() }?.let { return it }
        }
        // MediaStore e simili espongono il percorso (con "Accesso a tutti i file" è leggibile).
        return try {
            ctx.contentResolver.query(uri, arrayOf("_data"), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { File(it) }?.takeIf { it.isFile && it.canRead() } else null
            }
        } catch (_: Exception) { null }
    }

    /** "primary:Download/foto.jpg" -> /storage/emulated/0/Download/foto.jpg */
    private fun docPath(uri: Uri): File? {
        val id = try {
            android.provider.DocumentsContract.getDocumentId(uri)
        } catch (_: Exception) { try { android.provider.DocumentsContract.getTreeDocumentId(uri) } catch (_: Exception) { return null } }
        val parts = id.split(":", limit = 2)
        if (parts[0] != "primary") return null
        val rel = parts.getOrElse(1) { "" }
        val f = if (rel.isEmpty()) ROOT else File(ROOT, rel)
        return try {
            f.canonicalFile.takeIf { isUnder(it, ROOT.canonicalFile) }
        } catch (_: Exception) { null }
    }

    private fun folderFromUri(uri: Uri): File? {
        if (uri.scheme == "file") return uri.path?.let { File(it) }?.takeIf { it.isDirectory }
        if (uri.authority == "com.android.externalstorage.documents") return docPath(uri)?.takeIf { it.isDirectory }
        return null
    }

    fun displayNameOf(ctx: Context, uri: Uri): String {
        if (uri.scheme == "file") return File(uri.path ?: "").name.ifEmpty { "file" }
        val n = try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) { null }
        return (n ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file").replace('/', '_')
    }

    private fun copyToCache(ctx: Context, uri: Uri): File? {
        val dir = cacheRoot(ctx)
        dir.deleteRecursively()
        dir.mkdirs()
        val target = File(dir, displayNameOf(ctx, uri))
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { out -> input.pump(out) }
        } ?: return null
        return target
    }
}
