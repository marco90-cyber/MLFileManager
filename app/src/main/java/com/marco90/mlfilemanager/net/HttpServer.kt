package com.marco90.mlfilemanager.net

import android.util.Base64
import com.marco90.mlfilemanager.data.COPY_BUFFER
import com.marco90.mlfilemanager.data.formatSize
import com.marco90.mlfilemanager.data.invalidName
import com.marco90.mlfilemanager.data.mimeOf
import com.marco90.mlfilemanager.data.uniqueFile
import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.io.FileInputStream
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
) : NanoHTTPD(port) {

    private val fs = ShareFs(root)
    /** IP dei browser visti di recente. */
    private val seen = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun recentClients(): Int {
        val limit = System.currentTimeMillis() - 60_000
        seen.values.removeIf { it < limit }
        return seen.size
    }

    fun startServer() = start(SOCKET_READ_TIMEOUT, false)

    override fun serve(session: IHTTPSession): Response {
        if (!authorized(session)) {
            return newFixedLengthResponse(Response.Status.UNAUTHORIZED, "text/plain", "Nome utente e password richiesti").apply {
                addHeader("WWW-Authenticate", "Basic realm=\"MLFileManager\", charset=\"UTF-8\"")
            }
        }
        session.remoteIpAddress?.let { seen[it] = System.currentTimeMillis() }
        return try {
            when (session.uri) {
                "/", "/browse" -> page(param(session, "path") ?: "/")
                "/dl" -> download(session, param(session, "path") ?: "")
                "/put" -> put(session)
                "/api/transfers" -> newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", Transfers.json()).apply {
                    addHeader("Cache-Control", "no-store")
                }
                "/upload" -> upload(session)
                "/move" -> move(session)
                "/mkdir" -> mkdir(session)
                "/delete" -> delete(session)
                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Non trovato")
            }
        } catch (e: Exception) {
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Errore: ${e.message}")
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
    private fun vpath(f: File): String = fs.virtual(f)
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun text(status: Response.Status, msg: String) = newFixedLengthResponse(status, "text/plain; charset=utf-8", msg)

    /** Scarica (o mostra, con inline=1) un file, anche a pezzi così i video scorrono; le cartelle come zip. */
    private fun download(session: IHTTPSession, path: String): Response {
        val f = resolve(path)
        if (f == null || !f.exists()) return text(Response.Status.NOT_FOUND, "File non trovato")
        val client = session.remoteIpAddress ?: "?"
        if (f.isDirectory) {
            val name = if (fs.isRoot(f) && vpath(f) == "/") "Memoria.zip" else "${f.name}.zip"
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
        if (readOnly) return text(Response.Status.FORBIDDEN, "Sola lettura")
        if (s.method != Method.POST) return text(Response.Status.METHOD_NOT_ALLOWED, "Usa POST")
        s.parseBody(HashMap())
        val f = resolve(param(s, "path") ?: "")
        if (f == null || !f.exists() || fs.isRoot(f)) return text(Response.Status.BAD_REQUEST, "Percorso non valido")
        val newName = param(s, "name")?.trim()
        val dir = if (newName != null) f.parentFile else resolve(param(s, "to") ?: "")
        if (dir == null || !dir.isDirectory) return text(Response.Status.NOT_FOUND, "Cartella non trovata")
        val name = newName ?: f.name
        if (invalidName(name) != null || name == "." || name == "..") return text(Response.Status.BAD_REQUEST, "Nome non valido")
        return try {
            WebFiles.move(f, File(dir, name))
            Net.scan(f)
            Net.scan(File(dir, name))
            text(Response.Status.OK, "OK")
        } catch (e: java.io.IOException) {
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

    private fun upload(s: IHTTPSession): Response {
        if (readOnly) return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "Sola lettura")
        if (s.method != Method.POST) return newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, "text/plain", "Usa POST")
        val dir = resolve(param(s, "path") ?: "/")
        if (dir == null || !dir.isDirectory) return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Cartella non trovata")
        val files = HashMap<String, String>()
        s.parseBody(files)
        val tmp = files["file"] ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "Nessun file")
        val name = cleanName(s.parameters["file"]?.firstOrNull())
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "Nome non valido")
        val target = uniqueFile(dir, name)
        // Il file temporaneo di NanoHTTPD sta già sul telefono: si sposta invece di copiarlo se possibile
        val t = File(tmp)
        if (!t.renameTo(target)) { t.copyTo(target); t.delete() }
        Net.scan(target)
        return newFixedLengthResponse(Response.Status.OK, "text/plain", "OK")
    }

    /**
     * Caricamento "grezzo": il browser invia il file così com'è (corpo della richiesta),
     * così il telefono vede avanzamento e velocità mentre arriva e non serve una copia temporanea.
     */
    private fun put(s: IHTTPSession): Response {
        if (readOnly) return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "Sola lettura")
        if (s.method != Method.POST && s.method != Method.PUT) return newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, "text/plain", "Usa POST")
        val base = resolve(param(s, "path") ?: "/")
        if (base == null || !base.isDirectory) return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Cartella non trovata")
        val dir = subDir(base, param(s, "rel") ?: "") ?: return text(Response.Status.BAD_REQUEST, "Cartella non valida")
        val name = cleanName(param(s, "name"))
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "Nome non valido")
        val len = s.headers["content-length"]?.toLongOrNull() ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "Dimensione mancante")
        val target = uniqueFile(dir, name)
        val part = File(dir, ".${target.name}.part")
        val h = Transfers.begin(target.name, "Browser", true, s.remoteIpAddress ?: "?", len)
        try {
            val input = s.inputStream
            java.io.FileOutputStream(part).use { out ->
                val buf = ByteArray(COPY_BUFFER)
                var left = len
                while (left > 0) {
                    val r = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (r < 0) break
                    out.write(buf, 0, r)
                    left -= r
                    h.add(r.toLong())
                }
                if (left > 0) throw java.io.IOException("Caricamento interrotto")
            }
            if (!part.renameTo(target)) throw java.io.IOException("Impossibile salvare il file")
            h.end(true)
            Net.scan(target)
            return newFixedLengthResponse(Response.Status.OK, "text/plain", "OK")
        } catch (e: Exception) {
            part.delete()
            h.end(false)
            throw e
        }
    }

    private fun mkdir(s: IHTTPSession): Response {
        if (readOnly) return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "Sola lettura")
        s.parseBody(HashMap())
        val dir = resolve(param(s, "path") ?: "/")
        val name = param(s, "name")?.trim().orEmpty()
        if (dir == null || invalidName(name) != null) return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "Nome non valido")
        return if (File(dir, name).mkdirs()) newFixedLengthResponse(Response.Status.OK, "text/plain", "OK")
        else newFixedLengthResponse(Response.Status.CONFLICT, "text/plain", "Impossibile creare")
    }

    private fun delete(s: IHTTPSession): Response {
        if (readOnly) return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "Sola lettura")
        s.parseBody(HashMap())
        val f = resolve(param(s, "path") ?: "")
        if (f == null || fs.isRoot(f)) return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "Percorso non valido")
        val ok = try { WebFiles.deleteTree(f.toPath()); true } catch (_: java.io.IOException) { false }
        Net.scan(f)
        return if (ok) newFixedLengthResponse(Response.Status.OK, "text/plain", "OK")
        else newFixedLengthResponse(Response.Status.CONFLICT, "text/plain", "Impossibile eliminare")
    }

    private fun page(path: String): Response {
        val dir = resolve(path)
        if (dir == null || !dir.isDirectory) return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Cartella non trovata")
        val vp = vpath(dir)
        val df = SimpleDateFormat("d MMM yyyy HH:mm", Locale.ITALIAN)
        val files = fs.list(dir, showHidden)
            .sortedWith(compareBy<Pair<String, File>> { !it.second.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.first })

        val crumbs = StringBuilder("<a href=\"/\">Memoria principale</a>")
        var acc = ""
        vp.split('/').filter { it.isNotEmpty() }.forEach { seg ->
            acc += "/$seg"
            crumbs.append(" <span>›</span> <a href=\"/?path=${enc(acc)}\">${esc(seg)}</a>")
        }
        val rows = StringBuilder()
        if (vp != "/") {
            val up = vp.substringBeforeLast('/').ifEmpty { "/" }
            rows.append("<a class=\"row\" href=\"/?path=${enc(up)}\"><span class=\"ic\">↩</span><span class=\"n\">..</span><span></span><span></span></a>")
        }
        for ((name, f) in files) {
            val p = vpath(f)
            val href = if (f.isDirectory) "/?path=${enc(p)}" else "/dl?path=${enc(p)}"
            val icon = if (f.isDirectory) "📁" else "📄"
            val size = if (f.isDirectory) "${f.list()?.size ?: 0} elementi" else formatSize(f.length())
            val type = if (f.isDirectory) "" else mimeOf(f.name)
            val open = if (viewable(type)) "/dl?inline=1&amp;path=${enc(p)}" else href
            val acts = StringBuilder()
            acts.append("<button data-a=\"dl\" title=\"${if (f.isDirectory) "Scarica come ZIP" else "Scarica"}\">⬇</button>")
            if (!readOnly && !fs.isRoot(f)) acts.append("<button data-a=\"ren\" title=\"Rinomina\">✎</button><button data-a=\"mv\" title=\"Sposta\">➜</button><button data-a=\"del\" class=\"del\" title=\"Elimina\">✕</button>")
            rows.append("<a class=\"row\" href=\"$open\" data-p=\"${esc(p)}\" data-n=\"${esc(name)}\"><span class=\"ic\">$icon</span><span class=\"n\">${esc(name)}</span><span class=\"m\">$size</span><span class=\"m\">${df.format(Date(f.lastModified()))}</span><span class=\"acts\">$acts</span></a>")
        }
        val tools = if (readOnly) "<p class=\"ro\">Sola lettura</p>" else """
<div class="tools">
<label class="btn">Carica file<input id="up" type="file" multiple hidden></label>
<button class="btn t" onclick="mk()">Nuova cartella</button>
<span class="hint">o trascina qui file e cartelle</span>
<span id="st"></span>
</div>
<div id="q" class="card" hidden>
<div class="qh"><b>Caricamento</b><button class="btn t" onclick="stopUp()">Annulla</button></div>
<div id="qn"></div><div class="bar"><i id="qb"></i></div><small id="qi"></small>
<div class="bar"><i id="qa"></i></div><small id="qt"></small>
</div>"""
        val html = """<!doctype html><html lang="it"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>MLFileManager · ${esc(vp)}</title>
<style>
body{margin:0;font-family:system-ui,Roboto,sans-serif;background:#F8F9FF;color:#191C22}
header{padding:20px 24px 8px}h1{margin:0 0 6px;font-size:24px;font-weight:600}
.cr{font-size:15px;color:#44474F}.cr a{color:#2B5BB5;text-decoration:none}
.tools{display:flex;gap:10px;align-items:center;padding:12px 24px;flex-wrap:wrap}
.btn{background:#2B5BB5;color:#fff;border:0;border-radius:20px;padding:10px 18px;font-size:14px;font-weight:600;cursor:pointer}
.btn.t{background:#D8E2FF;color:#001A43}
.list{margin:8px 16px 32px;border-radius:24px;overflow:hidden;display:flex;flex-direction:column;gap:2px}
.row{display:grid;grid-template-columns:40px 1fr 120px 160px 152px;align-items:center;gap:8px;background:#ECEEF6;padding:12px 16px;color:inherit;text-decoration:none}
.row:hover{background:#E3E6EF}.ic{font-size:22px}.n{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.m{font-size:13px;color:#44474F}
.acts{display:flex;justify-content:flex-end;gap:2px}.acts button{border:0;background:transparent;color:#2B5BB5;font-size:16px;cursor:pointer;width:36px;height:36px;padding:0}.acts .del{color:#8C1D18}
.hint{font-size:13px;color:#44474F}body.over{outline:3px dashed #2B5BB5;outline-offset:-8px;background:#E8EEFF;min-height:100vh}
footer{padding:0 24px 24px;font-size:12px;color:#74777F}footer a{color:inherit}
.ro{padding:0 24px;color:#44474F}
.card{margin:4px 16px 12px;padding:16px 18px;border-radius:24px;background:#D8E2FF;color:#001A43;display:flex;flex-direction:column;gap:6px}
.qh{display:flex;justify-content:space-between;align-items:center}
.bar{height:8px;border-radius:4px;background:#fff;overflow:hidden}.bar i{display:block;height:100%;width:0;background:#2B5BB5;border-radius:4px;transition:width .3s}
.card small{color:#2B3A55}.t{display:flex;flex-direction:column;gap:4px;margin-top:6px}.tn{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
@media(max-width:640px){.row{grid-template-columns:36px 1fr auto;padding:8px 10px}.m{display:none}.acts button{width:32px}}
</style></head><body>
<header><h1>MLFileManager</h1><div class="cr">$crumbs</div></header>
$tools
<div id="tr" class="card" hidden></div>
<div class="list">$rows</div>
<footer>MLFileManager · software libero GPL-3.0 · <a href="https://github.com/marco90-cyber/MLFileManager">sorgenti</a> · parti da <a href="https://github.com/sudiptacmd/homedroid">Homedroid</a></footer>
<script>
const path=${jsString(vp)};
const st=document.getElementById('st');
const up=document.getElementById('up');
const q=document.getElementById('q');
function fmt(b){if(b<1000)return b+' B';const u=['kB','MB','GB','TB'];let v=b,i=-1;do{v/=1000;i++}while(v>=1000&&i<3);return (v>=100?v.toFixed(0):v.toFixed(1)).replace('.',',')+' '+u[i]}
function eta(s){if(!isFinite(s)||s<0)return '';s=Math.round(s);if(s<60)return s+' s';if(s<3600)return Math.floor(s/60)+' min '+(s%60)+' s';return Math.floor(s/3600)+' h '+Math.floor(s%3600/60)+' min'}
let cur=null;
async function send(items){if(!items.length||cur)return;q.hidden=false;
const fs=items.map(i=>i.file);const all=fs.reduce((a,f)=>a+f.size,0);let sent=0,t0=performance.now();
for(let i=0;i<fs.length;i++){const f=fs[i];
const ok=await new Promise(res=>{const x=new XMLHttpRequest();cur=x;let last=0,lastT=performance.now(),sp=0;
x.open('POST','/put?path='+encodeURIComponent(path)+'&rel='+encodeURIComponent(items[i].rel||'')+'&name='+encodeURIComponent(f.name));
x.upload.onprogress=e=>{const now=performance.now(),dt=(now-lastT)/1000;if(dt>=0.4){const inst=(e.loaded-last)/dt;sp=sp?sp*0.6+inst*0.4:inst;last=e.loaded;lastT=now}
const tot=sent+e.loaded,el=(now-t0)/1000,avg=tot/Math.max(el,0.1);
document.getElementById('qn').textContent='File '+(i+1)+' di '+fs.length+': '+f.name;
document.getElementById('qb').style.width=(e.total?e.loaded/e.total*100:0)+'%';
document.getElementById('qi').textContent=fmt(e.loaded)+' di '+fmt(f.size)+(sp?' · '+fmt(sp)+'/s':'')+(sp?' · '+eta((f.size-e.loaded)/sp)+' rimanenti':'');
document.getElementById('qa').style.width=(all?tot/all*100:0)+'%';
document.getElementById('qt').textContent='Totale: '+fmt(tot)+' di '+fmt(all)+' · '+eta((all-tot)/avg)+' rimanenti'};
x.onload=()=>res(x.status==200||(alert('Errore con '+f.name+': '+x.responseText),false));
x.onerror=()=>{alert('Errore di rete con '+f.name);res(false)};x.onabort=()=>res(false);
x.setRequestHeader('Content-Type','application/octet-stream');x.send(f)});
if(!ok)break;sent+=f.size}
cur=null;location.reload()}
if(up)up.onchange=()=>{const l=[...up.files].map(file=>({file}));up.value='';send(l)};
// Trascina file e cartelle (da Homedroid)
if(up){let depth=0;const has=e=>e.dataTransfer.types.includes('Files'),body=document.body;
addEventListener('dragenter',e=>{if(has(e)){depth++;body.classList.add('over')}});
addEventListener('dragleave',()=>{if(--depth<=0){depth=0;body.classList.remove('over')}});
addEventListener('dragover',e=>{if(has(e))e.preventDefault()});
addEventListener('drop',async e=>{if(!has(e))return;e.preventDefault();depth=0;body.classList.remove('over');
const entries=[...e.dataTransfer.items].map(i=>i.webkitGetAsEntry&&i.webkitGetAsEntry()).filter(Boolean);
if(!entries.length)return send([...e.dataTransfer.files].map(file=>({file})));
const out=[];
const walk=async(entry,rel)=>{if(entry.isFile)return out.push({file:await new Promise((ok,no)=>entry.file(ok,no)),rel:rel});
const reader=entry.createReader();
for(;;){const batch=await new Promise((ok,no)=>reader.readEntries(ok,no));if(!batch.length)break;
for(const c of batch)await walk(c,rel+entry.name+'/')}};
for(const entry of entries)await walk(entry,'');
send(out)})}
document.querySelector('.list').addEventListener('click',async e=>{const b=e.target.closest('button[data-a]');if(!b)return;e.preventDefault();
const row=b.closest('.row'),p=row.dataset.p,n=row.dataset.n,a=b.dataset.a;
if(a=='dl'){location.href='/dl?path='+encodeURIComponent(p);return}
if(a=='del')return del(p);
if(a=='ren'){const v=prompt('Nuovo nome',n);if(!v||v==n)return;return post('/move',{path:p,name:v})}
const v=prompt('Sposta "'+n+'" nella cartella (es. /Download)',path);if(v===null||v==path)return;post('/move',{path:p,to:v})});
async function post(url,data){const r=await fetch(url,{method:'POST',body:new URLSearchParams(data)});if(!r.ok)alert(await r.text());location.reload()}
function stopUp(){if(cur)cur.abort()}
const tr=document.getElementById('tr');
async function poll(){try{const r=await fetch('/api/transfers',{cache:'no-store'});const l=await r.json();const act=l.filter(t=>t.active);
tr.hidden=!act.length;tr.innerHTML='<b>Trasferimenti in corso</b>'+act.map(t=>'<div class="t"><div class="tn">'+(t.up?'⬆ ':'⬇ ')+t.name.replace(/</g,'&lt;')+' <small>'+t.proto+' · '+t.client+'</small></div><div class="bar"><i style="width:'+(t.total>0?t.done/t.total*100:0)+'%"></i></div><small>'+fmt(t.done)+(t.total>0?' di '+fmt(t.total):'')+(t.speed?' · '+fmt(t.speed)+'/s':'')+(t.eta>=0?' · '+eta(t.eta)+' rimanenti':'')+'</small></div>').join('')}catch(e){}
setTimeout(poll,1000)}
poll();
async function mk(){const n=prompt('Nome della nuova cartella');if(!n)return;const b=new URLSearchParams({path:path,name:n});const r=await fetch('/mkdir',{method:'POST',body:b});if(!r.ok)alert(await r.text());location.reload()}
async function del(p){if(!confirm('Eliminare definitivamente?'))return;const r=await fetch('/delete',{method:'POST',body:new URLSearchParams({path:p})});if(!r.ok)alert(await r.text());location.reload()}
</script></body></html>"""
        return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html)
    }

    /** Nome di file arrivato dal browser: senza cartelle davanti e senza caratteri non ammessi. */
    private fun cleanName(raw: String?): String? {
        val n = (raw ?: "file").substringAfterLast('/').substringAfterLast('\\').trim().ifEmpty { "file" }
        return n.takeIf { invalidName(it) == null && it != "." && it != ".." }
    }

    private fun jsString(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("<", "\\u003c") + "\""
}
