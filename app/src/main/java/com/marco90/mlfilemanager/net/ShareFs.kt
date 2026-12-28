package com.marco90.mlfilemanager.net

import com.marco90.mlfilemanager.data.Volumes
import com.marco90.mlfilemanager.data.resolveInside
import com.marco90.mlfilemanager.data.virtualPath
import java.io.File

/**
 * Ciò che i server mostrano: la memoria principale in "/", più una cartella per ogni
 * scheda SD o unità USB collegata in quel momento.
 */
class ShareFs(private val root: File) {
    private val rootCanon = root.canonicalPath

    private fun mounts(): Map<String, File> = Volumes.extras().associate { it.name to it.dir }

    fun resolve(vpath: String): File? {
        val parts = ArrayList<String>()
        vpath.split('/').forEach { seg ->
            when (seg) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += seg
            }
        }
        val mount = parts.firstOrNull()?.let { mounts()[it] }
            ?: return resolveInside(root, rootCanon, parts.joinToString("/"))
        return resolveInside(mount, mount.canonicalPath, parts.drop(1).joinToString("/"))
    }

    fun virtual(f: File): String {
        val p = f.absolutePath
        for ((name, dir) in mounts()) {
            if (p == dir.absolutePath) return "/$name"
            if (p.startsWith(dir.absolutePath + "/")) return "/$name" + p.removePrefix(dir.absolutePath)
        }
        return virtualPath(root, f)
    }

    /** Contenuto di una cartella come (nome mostrato, file). */
    fun list(dir: File, showHidden: Boolean): List<Pair<String, File>> {
        val own = (dir.listFiles() ?: emptyArray()).filter { showHidden || !it.name.startsWith(".") }.map { it.name to it }
        return if (dir.absolutePath == root.absolutePath) mounts().map { it.key to it.value } + own else own
    }

    /** La radice di una memoria: non si può eliminare né rinominare. */
    fun isRoot(f: File): Boolean {
        val c = f.canonicalPath
        return c == rootCanon || mounts().values.any { it.canonicalPath == c }
    }
}
