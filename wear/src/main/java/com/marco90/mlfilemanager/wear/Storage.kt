package com.marco90.mlfilemanager.wear

import android.content.Context
import android.os.Environment
import com.marco90.mlfilemanager.data.ROOT
import com.marco90.mlfilemanager.data.uniqueFile
import com.marco90.mlfilemanager.net.WebFiles
import java.io.File
import java.io.IOException

/**
 * Su Wear OS manca la schermata "Accesso a tutti i file": il permesso si dà con ADB.
 * Finché non c'è, l'app lavora nella propria cartella, dove ricevere e installare funziona lo stesso.
 */
object Storage {
    fun allFiles(): Boolean = Environment.isExternalStorageManager()

    fun ownDir(ctx: Context): File = ctx.getExternalFilesDir(null) ?: ctx.filesDir

    fun root(ctx: Context): File = if (allFiles()) ROOT else ownDir(ctx)

    /** Gli APK ricevuti, i più recenti per primi. */
    fun apks(ctx: Context): List<File> {
        val out = LinkedHashMap<String, File>()
        for (r in listOf(root(ctx), ownDir(ctx))) {
            r.walkTopDown().maxDepth(6)
                .onEnter { it == r || (!it.name.startsWith(".") && it != File(ROOT, "Android")) }
                .filter { it.isFile && it.extension.equals("apk", true) && !it.name.startsWith(".") }
                .forEach { out[it.absolutePath] = it }
        }
        return out.values.sortedByDescending { it.lastModified() }
    }

    fun delete(f: File) = WebFiles.deleteTree(f.toPath())

    /** Copia o sposta [from] nella cartella [dir], senza sovrascrivere. */
    fun paste(from: File, dir: File, move: Boolean) {
        if (move && from.parentFile == dir) return
        if (dir.canonicalFile.startsWith(from.canonicalFile)) throw IOException("Non puoi incollare una cartella dentro sé stessa")
        val to = uniqueFile(dir, from.name)
        if (move) { WebFiles.move(from, to); return }
        try {
            if (!from.copyRecursively(to)) throw IOException("Impossibile copiare ${from.name}")
        } catch (e: Exception) {
            if (to.exists()) WebFiles.deleteTree(to.toPath())
            throw e
        }
    }
}
