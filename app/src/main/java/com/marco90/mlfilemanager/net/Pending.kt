package com.marco90.mlfilemanager.net

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Un invio, spostamento o download non ancora finito: si può riprendere anche dopo un riavvio. */
data class PendingTransfer(
    val id: Long,
    val upload: Boolean,
    val device: RemoteDevice,
    /** null se l'utente non ha voluto salvare la password. */
    val login: RemoteLogin?,
    val deleteAfter: Boolean,
    /** Invio: percorsi sul telefono. */
    val sources: List<String>,
    /** Download: elementi sul server. */
    val items: List<RemoteItem>,
    /** Cartella di destinazione (sul server per l'invio, sul telefono per il download). */
    val dest: String,
    /** Nomi scelti a destinazione, uno per elemento (null = non ancora decisi). */
    val names: List<String>? = null,
) {
    val title get() = when {
        !upload -> "Download"
        deleteAfter -> "Spostamento"
        else -> "Invio"
    }
}

/** Elenco su disco dei trasferimenti in sospeso, con il diario dei file iniziati e finiti. */
object Pending {
    private var dir: File? = null

    private val _list = MutableStateFlow<List<PendingTransfer>>(emptyList())
    val list: StateFlow<List<PendingTransfer>> = _list

    private val _running = MutableStateFlow<Set<Long>>(emptySet())
    val running: StateFlow<Set<Long>> = _running

    fun init(ctx: Context) {
        val d = File(ctx.filesDir, "pending").apply { mkdirs() }
        dir = d
        _list.value = (d.listFiles() ?: emptyArray()).filter { it.name.endsWith(".json") }.mapNotNull { read(it) }.sortedBy { it.id }
    }

    @Synchronized
    fun setRunning(id: Long, on: Boolean) { _running.value = if (on) _running.value + id else _running.value - id }

    @Synchronized
    fun save(p: PendingTransfer) {
        val d = dir ?: return
        val o = JSONObject()
            .put("id", p.id).put("upload", p.upload).put("delete", p.deleteAfter).put("dest", p.dest)
            .put("name", p.device.name).put("host", p.device.host).put("port", p.device.port)
            .put("fm", p.device.fmPlus).put("manual", p.device.manual)
            .put("sources", JSONArray(p.sources))
        p.login?.let { o.put("user", it.user).put("pass", it.password) }
        p.names?.let { o.put("names", JSONArray(it)) }
        val items = JSONArray()
        p.items.forEach {
            items.put(JSONObject().put("name", it.name).put("path", it.path).put("dir", it.isDir).put("size", it.size).put("modified", it.modified))
        }
        o.put("items", items)
        File(d, "${p.id}.json").writeText(o.toString())
        _list.value = (_list.value.filter { it.id != p.id } + p).sortedBy { it.id }
    }

    private fun read(f: File): PendingTransfer? = try {
        val o = JSONObject(f.readText())
        fun strings(a: JSONArray) = (0 until a.length()).map { a.getString(it) }
        val items = o.getJSONArray("items")
        PendingTransfer(
            o.getLong("id"), o.getBoolean("upload"),
            RemoteDevice(o.getString("name"), o.getString("host"), o.getInt("port"), o.optBoolean("fm"), online = false, manual = o.optBoolean("manual")),
            if (o.has("user")) RemoteLogin(o.getString("user"), o.optString("pass")) else null,
            o.getBoolean("delete"),
            strings(o.getJSONArray("sources")),
            (0 until items.length()).map { i ->
                val x = items.getJSONObject(i)
                RemoteItem(x.getString("name"), x.getString("path"), x.getBoolean("dir"), x.getLong("size"), x.getLong("modified"))
            },
            o.getString("dest"),
            o.optJSONArray("names")?.let { strings(it) },
        )
    } catch (_: Exception) { null }

    @Synchronized
    fun remove(id: Long) {
        val d = dir ?: return
        File(d, "$id.json").delete()
        File(d, "$id.log").delete()
        _list.value = _list.value.filter { it.id != id }
    }

    /** Righe del diario: "S percorso" = file iniziato, "D percorso" = file arrivato per intero. */
    @Synchronized
    fun journal(id: Long): HashSet<String> {
        val f = File(dir ?: return HashSet(), "$id.log")
        return if (f.exists()) f.readLines().toHashSet() else HashSet()
    }

    @Synchronized
    fun note(id: Long, line: String) { dir?.let { File(it, "$id.log").appendText(line + "\n") } }

    /** Butta via un trasferimento in sospeso e i suoi file a metà sul telefono. */
    fun discard(p: PendingTransfer) {
        if (!p.upload) {
            val suffix = ".${p.id}.part"
            File(p.dest).walkTopDown().filter { it.isFile && it.name.endsWith(suffix) }.toList().forEach { it.delete() }
        }
        remove(p.id)
    }
}
