package com.marco90.mlfilemanager

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import com.marco90.mlfilemanager.data.ROOT
import com.marco90.mlfilemanager.data.mimeOf
import com.marco90.mlfilemanager.data.uniqueFile
import java.io.File
import java.io.FileNotFoundException

/**
 * Fa comparire MLFileManager nel selettore file di sistema ("Sfoglia" / "Apri da...").
 * Espone la memoria principale; l'ID di un documento è il suo percorso.
 */
class MLDocumentsProvider : DocumentsProvider() {

    private val rootDir: File get() = ROOT

    override fun onCreate(): Boolean = true

    private val rootProjection = arrayOf(
        Root.COLUMN_ROOT_ID, Root.COLUMN_MIME_TYPES, Root.COLUMN_FLAGS, Root.COLUMN_ICON,
        Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_AVAILABLE_BYTES
    )
    private val docProjection = arrayOf(
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_SIZE
    )

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: rootProjection)
        c.newRow().apply {
            add(Root.COLUMN_ROOT_ID, "primary")
            add(Root.COLUMN_MIME_TYPES, "*/*")
            add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD)
            add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
            add(Root.COLUMN_TITLE, "MLFileManager")
            add(Root.COLUMN_SUMMARY, "Memoria principale")
            add(Root.COLUMN_DOCUMENT_ID, idOf(rootDir))
            add(Root.COLUMN_AVAILABLE_BYTES, rootDir.freeSpace)
        }
        return c
    }

    private fun idOf(f: File) = f.absolutePath

    /** Il file dietro a un ID, ma solo se sta dentro la memoria principale. */
    private fun fileOf(id: String): File {
        val f = File(id)
        val root = rootDir.canonicalPath
        val c = try { f.canonicalPath } catch (_: Exception) { throw FileNotFoundException("Percorso non valido") }
        if (c != root && !c.startsWith("$root/")) throw FileNotFoundException("Fuori dalla memoria principale")
        return f
    }

    private fun mimeFor(f: File) = if (f.isDirectory) Document.MIME_TYPE_DIR else mimeOf(f.name)

    private fun addRow(c: MatrixCursor, f: File) {
        var flags = 0
        if (f.isDirectory) {
            if (f.canWrite()) flags = flags or Document.FLAG_DIR_SUPPORTS_CREATE
        } else if (f.canWrite()) {
            flags = flags or Document.FLAG_SUPPORTS_WRITE
        }
        if (f.parentFile?.canWrite() == true && f != rootDir) {
            flags = flags or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        }
        c.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, idOf(f))
            add(Document.COLUMN_DISPLAY_NAME, if (f == rootDir) "Memoria principale" else f.name)
            add(Document.COLUMN_SIZE, if (f.isDirectory) null else f.length())
            add(Document.COLUMN_MIME_TYPE, mimeFor(f))
            add(Document.COLUMN_LAST_MODIFIED, f.lastModified())
            add(Document.COLUMN_FLAGS, flags)
        }
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: docProjection)
        addRow(c, fileOf(documentId))
        return c
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        val c = MatrixCursor(projection ?: docProjection)
        fileOf(parentDocumentId).listFiles()?.forEach { addRow(c, it) }
        return c
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = try {
        val p = fileOf(parentDocumentId).canonicalPath
        val d = fileOf(documentId).canonicalPath
        d == p || d.startsWith("$p/")
    } catch (_: Exception) { false }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val f = fileOf(documentId)
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode))
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val parent = fileOf(parentDocumentId)
        val name = displayName.replace('/', '_')
        val f = uniqueFile(parent, name)
        val ok = if (mimeType == Document.MIME_TYPE_DIR) f.mkdir() else f.createNewFile()
        if (!ok) throw FileNotFoundException("Impossibile creare $name")
        return idOf(f)
    }

    override fun deleteDocument(documentId: String) {
        val f = fileOf(documentId)
        if (f == rootDir) throw FileNotFoundException("Non si può eliminare la radice")
        if (!f.deleteRecursively()) throw FileNotFoundException("Impossibile eliminare ${f.name}")
    }

    override fun renameDocument(documentId: String, displayName: String): String? {
        val f = fileOf(documentId)
        val target = File(f.parentFile, displayName.replace('/', '_'))
        if (target.exists() || !f.renameTo(target)) throw FileNotFoundException("Impossibile rinominare")
        return idOf(target)
    }
}
