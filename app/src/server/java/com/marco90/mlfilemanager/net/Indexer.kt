/* MLFileManager - GPL-3.0 (vedi LICENSE). */
package com.marco90.mlfilemanager.net

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.marco90.mlfilemanager.data.AppLog
import com.marco90.mlfilemanager.data.ROOT
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Guarda le foto ricevute e annota cose e parole che contengono, per la ricerca (dal browser e da MLFoto).
 * Lavora su questo dispositivo, finché il server è acceso.
 */
object Indexer {
    const val AVAILABLE = true

    /** In ogni cartella richiesta da MLFoto: "nome|misura <tab> cose <tab> testo". */
    private const val INDEX = ".mlindex.txt"
    private val IMAGES = setOf("jpg", "jpeg", "png", "webp", "heic", "heif")

    private lateinit var app: Context
    private val lock = Object()
    private var thread: Thread? = null
    @Volatile private var running = false
    private var poked = false
    private val once = LinkedHashSet<File>()
    private val known = HashMap<String, String>()
    private var loaded = false

    private val store get() = File(app.filesDir, "analisi.txt")
    private val prefs get() = app.getSharedPreferences("analisi", Context.MODE_PRIVATE)

    fun start(ctx: Context) {
        app = ctx.applicationContext
        synchronized(lock) {
            load()
            running = true
            poked = true
            if (thread?.isAlive == true) return
            thread = Thread(::work, "analisi").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
                start()
            }
        }
    }

    fun stop() = synchronized(lock) {
        running = false
        lock.notifyAll()
    }

    /** Analizza [dir]; con [keep] la cartella resta sorvegliata. Restituisce quante foto mancano. */
    fun request(dir: File, keep: Boolean): Int {
        if (!::app.isInitialized) return 0
        synchronized(lock) {
            load()
            if (keep) prefs.edit().putStringSet("cartelle", watched() + dir.absolutePath).apply() else once.add(dir)
            poked = true
            lock.notifyAll()
        }
        val images = images(dir)
        synchronized(lock) { return images.count { key(it) !in known } }
    }

    /** Quello che si sa delle foto sotto [dir]: "nome|misura" -> "cose testo". */
    fun results(dir: File): Map<String, String> {
        val images = images(dir)
        synchronized(lock) {
            return images.mapNotNull { f -> known[key(f)]?.let { key(f) to it.replace('\t', ' ').replace('|', ' ') } }.toMap()
        }
    }

    private fun watched(): Set<String> = prefs.getStringSet("cartelle", null)?.toSet().orEmpty()

    private fun key(f: File) = "${f.name}|${f.length()}"

    private fun load() {
        if (loaded) return
        loaded = true
        try {
            if (store.exists()) store.forEachLine { known[it.substringBefore('\t')] = it.substringAfter('\t', "") }
        } catch (_: Exception) {
        }
    }

    private fun images(dir: File): List<File> =
        dir.walkTopDown()
            .onEnter { it == dir || (!it.name.startsWith(".") && it != File(ROOT, "Android")) }
            .filter { it.isFile && !it.name.startsWith(".") && it.extension.lowercase() in IMAGES }
            .toList()

    private fun work() {
        while (running) {
            synchronized(lock) { poked = false }
            try {
                val backup = File(ROOT, "Backup")
                val folders = synchronized(lock) {
                    (listOf(backup) + watched().map(::File) + once).distinct().also { once.clear() }
                }.filter { it.isDirectory }
                folders.forEach { analyze(it) }
                watched().map(::File).filter { it.isDirectory }.forEach { write(it) }
            } catch (e: Exception) {
                AppLog.w("Analisi", "Analisi delle foto interrotta: ${e.message}")
            }
            // Ogni tanto si ricontrolla: nel frattempo il backup può aver portato foto nuove
            synchronized(lock) { if (running && !poked) lock.wait(5 * 60_000L) }
        }
    }

    private fun analyze(dir: File) {
        val todo = images(dir).sortedByDescending { it.lastModified() }.filter { synchronized(lock) { key(it) !in known } }
        if (todo.isEmpty()) return
        val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val labeler = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.7f).build())
        try {
            todo.forEachIndexed { i, f ->
                if (!running) return
                try {
                    val image = InputImage.fromBitmap(decode(f), 0)
                    val text = Tasks.await(reader.process(image)).text.replace(Regex("\\s+"), " ").trim().lowercase(Locale.ITALY)
                    val things = Tasks.await(labeler.process(image)).mapNotNull { italian[it.text.lowercase(Locale.US)] }.joinToString("|")
                    val key = key(f)
                    synchronized(lock) {
                        known[key] = "$things\t$text"
                        store.appendText("$key\t$things\t$text\n")
                    }
                } catch (e: Throwable) {
                    AppLog.w("Analisi", "${f.name} non analizzata: ${e.message}")
                }
                if (i % 25 == 24) watched().map(::File).filter { it.isDirectory }.forEach { write(it) }
            }
        } finally {
            reader.close()
            labeler.close()
        }
    }

    private fun write(dir: File) {
        val images = images(dir)
        val text = synchronized(lock) {
            images.mapNotNull { f -> known[key(f)]?.let { "${key(f)}\t$it\n" } }.joinToString("")
        }
        val file = File(dir, INDEX)
        if (file.isFile && file.readText() == text) return
        val part = File(dir, "$INDEX.part")
        part.writeText(text)
        if (!part.renameTo(file)) part.delete()
    }

    private fun decode(f: File): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val side = maxOf(info.size.width, info.size.height)
            if (side > 1600) {
                val k = 1600f / side
                d.setTargetSize((info.size.width * k).roundToInt().coerceAtLeast(1), (info.size.height * k).roundToInt().coerceAtLeast(1))
            }
        }

    private val italian = mapOf(
        "dog" to "cane", "cat" to "gatto", "pet" to "animale domestico", "bird" to "uccello",
        "horse" to "cavallo", "insect" to "insetto", "butterfly" to "farfalla", "fish" to "pesce",
        "beach" to "spiaggia mare", "sea" to "mare", "water" to "acqua", "lake" to "lago",
        "river" to "fiume", "waterfall" to "cascata", "swimming" to "nuoto", "pool" to "piscina",
        "boat" to "barca", "sailboat" to "barca a vela", "mountain" to "montagna", "sky" to "cielo",
        "cloud" to "nuvole", "sunset" to "tramonto", "rainbow" to "arcobaleno", "snow" to "neve",
        "skiing" to "sci", "forest" to "bosco foresta", "jungle" to "giungla", "tree" to "albero",
        "plant" to "pianta", "flower" to "fiore", "petal" to "petalo", "garden" to "giardino",
        "park" to "parco", "field" to "campo prato", "desert" to "deserto", "rock" to "roccia",
        "cliff" to "scogliera", "car" to "auto macchina", "vehicle" to "veicolo", "motorcycle" to "moto",
        "bicycle" to "bicicletta", "bus" to "autobus", "train" to "treno", "airplane" to "aereo",
        "aircraft" to "aereo", "van" to "furgone", "truck" to "camion", "wheel" to "ruota",
        "road" to "strada", "bridge" to "ponte", "building" to "edificio palazzo", "skyscraper" to "grattacielo",
        "house" to "casa", "room" to "stanza", "bedroom" to "camera da letto", "kitchen" to "cucina",
        "bathroom" to "bagno", "living room" to "soggiorno", "couch" to "divano", "chair" to "sedia",
        "table" to "tavolo", "desk" to "scrivania", "bed" to "letto", "curtain" to "tenda",
        "window" to "finestra", "stairs" to "scale", "shelf" to "scaffale", "furniture" to "mobili",
        "cathedral" to "chiesa cattedrale", "temple" to "tempio", "castle" to "castello", "monument" to "monumento",
        "statue" to "statua", "tower" to "torre", "pier" to "molo", "food" to "cibo",
        "cuisine" to "piatto", "meal" to "pasto", "pizza" to "pizza", "bread" to "pane",
        "cake" to "torta", "dessert" to "dolce", "fruit" to "frutta", "vegetable" to "verdura",
        "juice" to "succo", "coffee" to "caffè", "wine" to "vino", "beer" to "birra",
        "cup" to "tazza", "tableware" to "stoviglie", "sushi" to "sushi", "hot dog" to "hot dog",
        "baby" to "neonato bambino", "selfie" to "selfie", "smile" to "sorriso", "hair" to "capelli",
        "beard" to "barba", "glasses" to "occhiali", "sunglasses" to "occhiali da sole", "hat" to "cappello",
        "dress" to "vestito", "shoe" to "scarpa", "jeans" to "jeans", "jacket" to "giacca",
        "crowd" to "folla", "team" to "squadra", "bride" to "sposa", "wedding" to "matrimonio",
        "party" to "festa", "birthday" to "compleanno", "christmas" to "natale", "concert" to "concerto",
        "dance" to "ballo", "fireworks" to "fuochi d'artificio", "carnival" to "carnevale", "poster" to "poster manifesto",
        "paper" to "carta documento", "receipt" to "scontrino", "menu" to "menù", "map" to "mappa",
        "sign" to "cartello insegna", "book" to "libro", "newspaper" to "giornale", "money" to "soldi",
        "computer" to "computer", "mobile phone" to "telefono", "television" to "televisore", "camera" to "fotocamera",
        "musical instrument" to "strumento musicale", "guitar" to "chitarra", "toy" to "giocattolo", "stadium" to "stadio",
        "soccer" to "calcio", "sports" to "sport", "fire" to "fuoco", "night" to "notte"
    )
}
