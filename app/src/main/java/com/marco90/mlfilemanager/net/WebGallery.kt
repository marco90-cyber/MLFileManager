/* MLFileManager - GPL-3.0 (vedi LICENSE). Galleria per il browser. */
package com.marco90.mlfilemanager.net

import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.os.Build
import android.util.LruCache
import android.util.Size
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Semaphore

/** Foto e video di una cartella (e delle sue sottocartelle), con le miniature. */
object WebGallery {
    private val IMAGES = setOf("jpg", "jpeg", "png", "gif", "webp", "avif", "bmp", "heic", "heif")
    private val VIDEOS = setOf("mp4", "m4v", "mkv", "webm", "mov", "3gp")
    private const val MAX = 30_000

    /** Poche miniature alla volta: il telefono non deve finire la memoria. */
    private val slots = Semaphore(3)
    private val cache = object : LruCache<String, ByteArray>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }

    fun list(fs: ShareFs, dir: File, showHidden: Boolean): JSONArray {
        val out = JSONArray()
        val todo = ArrayDeque<Pair<String, File>>()
        todo.add(fs.virtual(dir).trim('/') to dir)
        val seen = HashSet<String>()
        while (todo.isNotEmpty() && out.length() < MAX) {
            val (path, folder) = todo.removeFirst()
            // I collegamenti che tornano indietro non si percorrono due volte
            if (!seen.add(folder.canonicalPath)) continue
            for ((name, f) in fs.list(folder, showHidden)) {
                val child = if (path.isEmpty()) name else "$path/$name"
                if (f.isDirectory) {
                    if (child != "Android" && !name.startsWith(".")) todo.add(child to f)
                } else {
                    val ext = name.substringAfterLast('.', "").lowercase()
                    val video = ext in VIDEOS
                    if (!video && ext !in IMAGES) continue
                    out.put(JSONObject().put("path", child).put("size", f.length()).put("date", f.lastModified()).put("video", video))
                    if (out.length() >= MAX) break
                }
            }
        }
        return out
    }

    /** Miniatura JPEG, o null se il file non si legge. */
    fun thumbnail(f: File): ByteArray? {
        if (Build.VERSION.SDK_INT < 29) return null
        val key = "${f.path}|${f.length()}|${f.lastModified()}"
        cache.get(key)?.let { return it }
        slots.acquire()
        return try {
            val size = Size(320, 320)
            val bitmap = if (f.extension.lowercase() in VIDEOS) ThumbnailUtils.createVideoThumbnail(f, size, null)
            else ThumbnailUtils.createImageThumbnail(f, size, null)
            val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
            cache.put(key, bytes)
            bytes
        } catch (_: Exception) {
            null
        } finally {
            slots.release()
        }
    }
}
