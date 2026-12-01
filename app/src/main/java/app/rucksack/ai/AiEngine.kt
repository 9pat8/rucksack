package app.rucksack.ai

import app.rucksack.core.Lang
import app.rucksack.core.tr
import app.rucksack.nature.speciesNames

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import app.rucksack.core.Storage
import app.rucksack.nature.NatureEngine
import app.rucksack.nature.Ranking
import app.rucksack.nature.SpeciesHit
import app.rucksack.nature.Species
import app.rucksack.nature.AtlasQuestion
import app.rucksack.wiki.RagSource
import app.rucksack.wiki.TextTools
import app.rucksack.wiki.WikiLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

enum class Role { USER, ASSISTANT }

data class ChatMessage(
    val id: Long,
    val role: Role,
    val text: String,
    val sources: List<RagSource> = emptyList(),
    val pending: Boolean = false,
    val note: String? = null,
    val image: String? = null,        // Pfad zum Foto (bei Nutzer-Nachrichten)
    val aboutImage: Boolean = false,  // Antwort bezieht sich auf ein Foto
    val species: List<SpeciesHit> = emptyList(), // Ergebnis der Arterkennung zum Foto
    val speciesUnclear: Boolean = false,
)

/** Quellen aus dem Notfall-Handbuch haben diese «Adresse»; der Chat zeigt den Text dann direkt an. */
const val GUIDE_URL_PREFIX = "notfall:"
const val ATLAS_SPECIES_PREFIX = "atlas:"
const val ATLAS_REGION_PREFIX = "atlas-region:"

/** Steuert das lokale Sprachmodell und den Chat. */
class AiEngine(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val wiki: WikiLibrary,
    private val nature: NatureEngine,
) {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "llama") }.asCoroutineDispatcher()
    private val prefs = ctx.getSharedPreferences("ai", Context.MODE_PRIVATE)
    private val ids = AtomicLong(1)

    private val _loadedModel = MutableStateFlow<File?>(null)
    val loadedModel = _loadedModel.asStateFlow()

    private val _status = MutableStateFlow<String?>(null)
    val status = _status.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages = _messages.asStateFlow()

    private val _useWiki = MutableStateFlow(prefs.getBoolean("useWiki", true))
    val useWiki = _useWiki.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    /** Bilderkennung für das geladene Modell bereit? */
    private val _vision = MutableStateFlow(false)
    val vision = _vision.asStateFlow()

    private var job: Job? = null

    val lastModelName: String? get() = prefs.getString("lastModel", null)

    private val guideCache = HashMap<Boolean, List<GuideEntry>>()

    /** Kapitel des eingebauten Notfall-Handbuchs in der gewählten Sprache. */
    fun guide(english: Boolean = Lang.english): List<GuideEntry> = guideCache[english] ?: try {
        val file = if (english) "notfall/handbook_en.txt" else "notfall/handbuch.txt"
        EmergencyGuide.parse(ctx.assets.open(file).bufferedReader().readText()).also { guideCache[english] = it }
    } catch (e: Exception) {
        Log.e(TAG, "Notfall-Handbuch", e)
        emptyList()
    }

    fun localModels(): List<File> =
        Storage.modelDir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".gguf") && !f.name.startsWith("mmproj") }
            ?.sortedBy { it.length() } ?: emptyList()

    fun setUseWiki(on: Boolean) {
        _useWiki.value = on
        prefs.edit().putBoolean("useWiki", on).apply()
    }

    fun clearError() {
        _error.value = null
    }

    fun totalRamGb(): Double {
        val am = ctx.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return mi.totalMem / 1e9
    }

    private fun threads(): Int = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 4)

    fun load(file: File) {
        if (_busy.value) return
        scope.launch {
            _busy.value = true
            _status.value = tr("Lade ${file.name} …", "Loading ${file.name} …")
            _error.value = null
            try {
                val rc = withContext(worker) {
                    LlamaNative.ensureReady(ctx)
                    LlamaNative.unload()
                    LlamaNative.load(file.absolutePath.toByteArray(Charsets.UTF_8), CONTEXT, threads())
                }
                if (rc == LlamaNative.OK) {
                    _loadedModel.value = file
                    prefs.edit().putString("lastModel", file.name).apply()
                    Log.i(TAG, withContext(worker) { LlamaNative.info() })
                    _vision.value = false
                    loadVisionIfAvailable()
                } else {
                    _loadedModel.value = null
                    _error.value = tr("Das Modell konnte nicht geladen werden. Vielleicht ist zu wenig Arbeitsspeicher frei – versuche ein kleineres Modell.", "The model could not be loaded. Maybe there is not enough free memory – try a smaller model.")
                }
            } catch (e: Throwable) {
                Log.e(TAG, "load", e)
                _error.value = tr("Fehler beim Laden: ${e.message}", "Error while loading: ${e.message}")
            } finally {
                _busy.value = false
                _status.value = null
            }
        }
    }

    /** Datei für die Bilderkennung zum aktuellen Modell (falls vorhanden). */
    fun visionFileFor(model: File?): File? {
        val info = Models.byFile(model?.name ?: return null) ?: return null
        return info.visionFile?.let { File(Storage.modelDir(ctx), it) }
    }

    /** Lädt die Bilderkennung, wenn die Zusatzdatei vorhanden ist (auch nachträglich nach dem Download). */
    suspend fun loadVisionIfAvailable() {
        val f = visionFileFor(_loadedModel.value) ?: return
        if (!f.exists() || _vision.value) return
        _status.value = tr("Lade Bilderkennung …", "Loading image recognition …")
        try {
            val rc = withContext(worker) { LlamaNative.loadVision(f.absolutePath.toByteArray(Charsets.UTF_8), threads()) }
            _vision.value = rc == LlamaNative.OK
            if (rc != LlamaNative.OK) _error.value = tr("Die Bilderkennung konnte nicht geladen werden.", "Image recognition could not be loaded.")
        } catch (e: Throwable) {
            Log.e(TAG, "vision", e)
        } finally {
            _status.value = null
        }
    }

    fun enableVision() {
        if (_busy.value) return
        scope.launch {
            _busy.value = true
            try {
                loadVisionIfAvailable()
            } finally {
                _busy.value = false
            }
        }
    }

    fun unload() {
        if (_busy.value) stop()
        scope.launch {
            withContext(worker) {
                if (_loadedModel.value != null) LlamaNative.unload()
            }
            _loadedModel.value = null
            _vision.value = false
        }
    }

    fun deleteModel(file: File) {
        scope.launch {
            if (_loadedModel.value == file) {
                withContext(worker) { LlamaNative.unload() }
                _loadedModel.value = null
            }
            file.delete()
        }
    }

    fun newChat() {
        if (_busy.value) stop()
        _messages.value = emptyList()
        ImagePrep.chatDir(ctx).listFiles()?.forEach { it.delete() }
    }

    fun stop() {
        try {
            if (_loadedModel.value != null) LlamaNative.abort()
        } catch (_: Throwable) {
        }
        job?.cancel()
    }

    private fun updateMsg(id: Long, f: (ChatMessage) -> ChatMessage) {
        _messages.update { list -> list.map { if (it.id == id) f(it) else it } }
    }

    /** Fotos gehen an die KI, wenn sie Bilder sehen kann oder die Arterkennung installiert ist. */
    fun canTakePhotos(): Boolean = _vision.value || nature.installed.value

    fun send(question: String, image: File? = null, knownRanking: Ranking? = null, aboutSpecies: Species? = null) {
        val english = Lang.english
        var q = question.trim()
        if (image != null && q.isEmpty()) q = tr("Was ist auf diesem Foto zu sehen?", "What can be seen in this photo?")
        if (q.isEmpty() || _busy.value || _loadedModel.value == null) return
        var userMsg = ChatMessage(ids.getAndIncrement(), Role.USER, q, image = image?.absolutePath)
        val history0 = _messages.value
        val imageInChat = image != null || history0.any { it.image != null }
        val answer = ChatMessage(ids.getAndIncrement(), Role.ASSISTANT, "", pending = true, aboutImage = imageInChat)
        val history = _messages.value.filter { !it.pending && it.text.isNotBlank() }
        _messages.value = _messages.value + userMsg + answer

        job = scope.launch {
            _busy.value = true
            _error.value = null
            try {
                var sources = emptyList<RagSource>()
                // Arterkennung: spezialisiertes Modell, viel treffsicherer als das Sprachmodell
                if (image != null && nature.installed.value) {
                    _status.value = tr("Bestimmt die Art …", "Identifying the species …")
                    val ranking = knownRanking ?: runCatching { nature.identify(image) }
                        .onFailure { Log.w(TAG, "Arterkennung", it) }.getOrNull()
                    if (ranking != null) {
                        userMsg = userMsg.copy(species = ranking.hits, speciesUnclear = ranking.unclear)
                        val updated = userMsg
                        updateMsg(updated.id) { updated }
                        val top = ranking.top
                        if (!ranking.unclear && top != null && _useWiki.value && wiki.books.value.isNotEmpty()) {
                            _status.value = tr("Sucht in der Offline-Bibliothek …", "Searching the offline library …")
                            wiki.findArticle(speciesNames(top.species, english), SOURCE_CHARS)?.let {
                                sources = listOf(it)
                                updateMsg(answer.id) { a -> a.copy(sources = sources) }
                            }
                        }
                        // Wo die Art vorkommt (Verbreitungsdaten, offline)
                        if (!ranking.unclear && top != null) {
                            atlasSpeciesSource(top.species, sources.size + 1)?.let {
                                sources = sources + it
                                updateMsg(answer.id) { a -> a.copy(sources = sources) }
                            }
                        }
                    }
                }
                if (image == null) {
                    // Eingebautes Notfall-Handbuch zuerst (geprüfte Texte, auch ohne Wikipedia)
                    val guideHits = EmergencyGuide.match(guide(english), q)
                    sources = guideHits.mapIndexed { i, g ->
                        RagSource(i + 1, g.title, PromptBuilder.guideBook(english), GUIDE_URL_PREFIX + g.title, g.text)
                    }
                    // Frage zu einer bestimmten Art (aus der Artenliste) oder zu Arten in einem Land
                    if (aboutSpecies != null) {
                        if (_useWiki.value && wiki.books.value.isNotEmpty()) {
                            wiki.findArticle(speciesNames(aboutSpecies, english), SOURCE_CHARS)?.let { sources = sources + it.copy(index = sources.size + 1) }
                        }
                        atlasSpeciesSource(aboutSpecies, sources.size + 1)?.let { sources = sources + it }
                    } else {
                        atlasRegionSource(q, sources.size + 1)?.let { sources = sources + it }
                    }
                    if (aboutSpecies == null && _useWiki.value && wiki.books.value.isNotEmpty() && sources.size < MAX_SOURCES) {
                        _status.value = tr("Sucht in der Offline-Bibliothek …", "Searching the offline library …")
                        val wikiSources = wiki.searchForRag(q, MAX_SOURCES - sources.size, SOURCE_CHARS, guideHits.flatMap { it.wikiTitles })
                        sources = sources + wikiSources.mapIndexed { i, s -> s.copy(index = sources.size + i + 1) }
                    }
                    if (sources.isNotEmpty()) updateMsg(answer.id) { it.copy(sources = sources) }
                }

                _status.value = tr("Liest die Frage …", "Reading the question …")
                var keepHistory = MAX_HISTORY
                var chars = SOURCE_CHARS
                var rc: Int
                while (true) {
                    val window = PromptBuilder.cleanHistory(history).takeLast(keepHistory)
                    val msgs = PromptBuilder.build(window, userMsg, sources, chars, imageInChat, _vision.value, english)
                    val roles = msgs.map { it.first.toByteArray(Charsets.UTF_8) }.toTypedArray()
                    val contents = msgs.map { it.second.toByteArray(Charsets.UTF_8) }.toTypedArray()
                    // Das neueste Foto im Gespräch mitschicken (für Rückfragen dazu)
                    val all = window + userMsg
                    val imgIdx = all.indexOfLast { it.image != null }
                    val imgPath = if (imgIdx >= 0) all[imgIdx].image else null
                    rc = if (imgPath != null && _vision.value && File(imgPath).exists()) {
                        _status.value = tr("Schaut sich das Foto an …", "Looking at the photo …")
                        val bytes = File(imgPath).readBytes()
                        withContext(worker) { LlamaNative.startTurnImage(roles, contents, bytes, imgIdx + 1, MAX_ANSWER_TOKENS) }
                    } else {
                        withContext(worker) { LlamaNative.startTurn(roles, contents, MAX_ANSWER_TOKENS) }
                    }
                    if (rc != LlamaNative.TOO_LONG) break
                    when {
                        keepHistory > 0 -> keepHistory -= 2
                        chars > 300 && sources.isNotEmpty() -> chars -= 300
                        else -> break
                    }
                }
                when (rc) {
                    LlamaNative.OK -> {}
                    LlamaNative.ABORTED -> return@launch
                    LlamaNative.TOO_LONG -> {
                        updateMsg(answer.id) { it.copy(note = tr("Die Frage ist zu lang für das Modell.", "The question is too long for the model.")) }
                        return@launch
                    }
                    else -> {
                        updateMsg(answer.id) { it.copy(note = tr("Die KI konnte die Frage nicht verarbeiten (Fehler $rc).", "The AI could not process the question (error $rc).")) }
                        return@launch
                    }
                }

                _status.value = tr("Schreibt …", "Writing …")
                val raw = StringBuilder()
                val stops = stopSequences(sources)
                withContext(worker) {
                    var lastUi = 0L
                    while (isActive) {
                        val piece = LlamaNative.nextPiece() ?: break
                        raw.append(String(piece, Charsets.UTF_8))
                        // Kleine Modelle beginnen manchmal, die Auszüge abzuschreiben: dann aufhören
                        val cut = findStop(raw, stops)
                        if (cut >= 0) {
                            raw.setLength(cut)
                            break
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastUi > 60) {
                            lastUi = now
                            val shown = TextTools.stripThinking(raw.toString())
                            updateMsg(answer.id) { it.copy(text = shown) }
                        }
                    }
                }
                updateMsg(answer.id) { it.copy(text = TextTools.stripThinking(raw.toString()).trim()) }
            } catch (e: CancellationException) {
                // vom Benutzer gestoppt
            } catch (e: Throwable) {
                Log.e(TAG, "send", e)
                updateMsg(answer.id) { it.copy(note = tr("Fehler: ${e.message}", "Error: ${e.message}")) }
            } finally {
                updateMsg(answer.id) {
                    val stopped = it.text.isBlank() && it.note == null
                    it.copy(pending = false, note = if (stopped) tr("Abgebrochen.", "Stopped.") else it.note)
                }
                _busy.value = false
                _status.value = null
            }
        }
    }

    /** Steckbrief und Verbreitung einer Art als Quelle für die KI */
    private fun atlasSpeciesSource(s: Species, index: Int): RagSource? = try {
        val atlas = app.rucksack.RucksackApp.instance.atlas
        val text = buildString {
            append(s.displayName)
            if (s.hasCommonName) append(" (").append(s.scientific).append(")")
            append(", ").append(s.groupLabel).append(". ")
            if (s.danger.isNotBlank()) append(tr("Warnung: ", "Warning: ")).append(s.dangerText).append(". ")
            append(atlas.summary(s, 12)).append(".")
        }
        RagSource(index, tr("Verbreitung: ", "Distribution: ") + s.displayName, ATLAS_BOOK, ATLAS_SPECIES_PREFIX + s.scientific, text)
    } catch (e: Exception) {
        Log.w(TAG, "Verbreitung", e)
        null
    }

    /** «Welche giftigen Pflanzen gibt es in …?» → Artenliste des Landes */
    private fun atlasRegionSource(q: String, index: Int): RagSource? = try {
        val rk = app.rucksack.RucksackApp.instance
        val regions = rk.mapLibrary.regions
        val names = regions.map { r ->
            val en = if (r.iso.length == 2) java.util.Locale("", r.iso).getDisplayCountry(java.util.Locale.ENGLISH) else ""
            val de = if (r.iso.length == 2) java.util.Locale("", r.iso).getDisplayCountry(java.util.Locale.GERMAN) else ""
            r.id to listOf(r.name, en, de).filter { it.isNotBlank() }.distinct()
        }
        val m = AtlasQuestion.match(q, names)
        if (m == null) null else {
            val region = regions.first { it.id == m.regionId }
            val list = rk.atlas.speciesIn(region.id) { AtlasQuestion.fits(it, m.topics) }
            if (list.isEmpty()) null else {
                val text = buildString {
                    append(tr("Arten in ${region.displayName} laut Verbreitungsdaten (Beobachtungen seit 2000, GBIF), häufigste zuerst: ",
                        "Species in ${region.displayName} according to distribution data (observations since 2000, GBIF), most common first: "))
                    append(list.take(25).joinToString("; ") { sp ->
                        sp.displayName + (if (sp.hasCommonName) " (${sp.scientific})" else "") + ", " + sp.groupLabel +
                            (if (sp.danger.isNotBlank()) " – " + sp.dangerText else "")
                    })
                    if (list.size > 25) append(tr(" … und ${list.size - 25} weitere.", " … and ${list.size - 25} more."))
                }
                RagSource(index, tr("Arten in ${region.displayName}", "Species in ${region.displayName}"), ATLAS_BOOK, ATLAS_REGION_PREFIX + region.id, text)
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "Artenliste", e)
        null
    }

    private fun stopSequences(sources: List<RagSource>): List<String> {
        val list = mutableListOf(
            "\nFrage:", "\nPassende Auszüge", "\nAuszüge aus", "\nQuestion:", "\nExcerpts from", "<|im_start|>", "<start_of_turn>",
        )
        for (s in sources) {
            list += "\n[${s.index}] ${s.title}"
            list += "[${s.index}] ${s.title}:"
        }
        return list
    }

    private fun findStop(raw: StringBuilder, stops: List<String>): Int {
        var best = -1
        for (st in stops) {
            val i = raw.indexOf(st)
            if (i >= 0 && (best < 0 || i < best)) best = i
        }
        return best
    }

    companion object {
        private const val TAG = "AiEngine"
        const val CONTEXT = 4096
        private const val MAX_ANSWER_TOKENS = 768
        private const val MAX_HISTORY = 6
        private const val MAX_SOURCES = 3
        val ATLAS_BOOK get() = tr("Verbreitungsdaten", "Distribution data")
        private const val SOURCE_CHARS = 1000
    }
}
