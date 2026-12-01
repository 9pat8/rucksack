package app.rucksack.nature

import app.rucksack.core.tr
import app.rucksack.core.Lang

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import app.rucksack.ai.ImagePrep
import app.rucksack.core.DownloadKind
import app.rucksack.core.Downloads
import app.rucksack.core.Storage
import app.rucksack.wiki.RagSource
import app.rucksack.wiki.WikiLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Ein bestimmtes Foto mit Ergebnis (für die Anzeige im Tab «Natur»). */
data class Identification(
    val photo: File,
    val ranking: Ranking? = null,
    val busy: Boolean = true,
    val error: String? = null,
    /** Artikel in der Offline-Bibliothek, nach wissenschaftlichem Namen */
    val articles: Map<String, RagSource> = emptyMap(),
)

/**
 * Arterkennung offline: BioCLIP 2 (Bild-Teil, int8) vergleicht ein Foto mit rund 90 000 Arten aus aller Welt,
 * (iNaturalist). Das Modell (307 MB) wird einmalig heruntergeladen,
 * die Artenliste ist in der App enthalten.
 */
class NatureEngine(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val downloads: Downloads,
    private val wiki: WikiLibrary,
) {
    data class Mirror(val url: String, val sha256: String)

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "nature") }.asCoroutineDispatcher()
    private val prefs = ctx.getSharedPreferences("nature", Context.MODE_PRIVATE)

    val modelFile: File get() = File(Storage.modelDir(ctx), MODEL_FILE)

    private val _installed = MutableStateFlow(modelFile.exists() && prefs.getBoolean(KEY_VERIFIED, false))
    val installed = _installed.asStateFlow()

    private val _verifying = MutableStateFlow(false)
    val verifying = _verifying.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    private val _current = MutableStateFlow<Identification?>(null)
    val current = _current.asStateFlow()

    private var table: SpeciesTable? = null
    private var encoder: Encoder? = null
    private var releaseJob: Job? = null
    private var identifyJob: Job? = null

    init {
        // Download fertig, aber noch nicht geprüft (z.B. App beendet während der Prüfung)
        if (modelFile.exists() && !_installed.value && !downloads.isDownloading(MODEL_FILE)) {
            scope.launch { verify() }
        }
    }

    fun download() {
        _error.value = null
        val m = MIRRORS[prefs.getInt(KEY_MIRROR, 0).mod(MIRRORS.size)]
        downloads.start(m.url, DownloadKind.MODEL, MODEL_FILE, tr("Arterkennung (BioCLIP 2)", "Species recognition (BioCLIP 2)"))
    }

    /** Download fehlgeschlagen: andere Quelle versuchen. */
    fun retryOtherSource(failedDownloadId: Long?) {
        failedDownloadId?.let { downloads.cancel(it) }
        prefs.edit().putInt(KEY_MIRROR, prefs.getInt(KEY_MIRROR, 0) + 1).apply()
        download()
    }

    fun onDownloaded() {
        scope.launch { verify() }
    }

    private suspend fun verify() {
        val f = modelFile
        if (!f.exists()) return
        _verifying.value = true
        try {
            val hash = withContext(Dispatchers.IO) { sha256(f) }
            if (MIRRORS.any { it.sha256 == hash }) {
                prefs.edit().putBoolean(KEY_VERIFIED, true).apply()
                _installed.value = true
                _error.value = null
            } else {
                Log.w(TAG, "Prüfsumme stimmt nicht: $hash")
                f.delete()
                prefs.edit().putBoolean(KEY_VERIFIED, false).putInt(KEY_MIRROR, prefs.getInt(KEY_MIRROR, 0) + 1).apply()
                _installed.value = false
                _error.value = tr("Die heruntergeladene Datei ist beschädigt oder unvollständig. Bitte nochmals herunterladen.", "The downloaded file is damaged or incomplete. Please download it again.")
            }
        } finally {
            _verifying.value = false
        }
    }

    fun delete() {
        scope.launch {
            withContext(worker) {
                encoder?.close()
                encoder = null
            }
            modelFile.delete()
            prefs.edit().putBoolean(KEY_VERIFIED, false).apply()
            _installed.value = false
            _current.value = null
        }
    }

    private fun threads(): Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

    private fun loadTable(): SpeciesTable = table ?: run {
        // Die Datei ist unkomprimiert in der App (noCompress) und wird direkt eingeblendet: ~70 MB ohne Java-Speicher
        val fd = ctx.assets.openFd("nature/species.emb")
        val buf = java.io.FileInputStream(fd.fileDescriptor).channel.use { ch ->
            ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length)
        }
        fd.close()
        val t = ctx.assets.open("nature/species.tsv").bufferedReader(Charsets.UTF_8).use { tsv -> SpeciesTable.read(buf, tsv) }
        table = t
        t
    }

    /**
     * Land für die Bevorzugung einheimischer Arten: Ort aus dem Foto, sonst letzter bekannter Standort
     * des Handys (ohne neue Messung), sonst das Land, auf das das Handy eingestellt ist.
     */
    private fun regionFor(latLon: DoubleArray?): app.rucksack.maps.RegionDef? {
        val atlas = app.rucksack.RucksackApp.instance.atlas
        latLon?.let { atlas.regionAt(it[1], it[0])?.let { r -> return r } }
        try {
            app.rucksack.maps.DeviceLocation(ctx).lastKnown()?.let { atlas.regionAt(it.longitude, it.latitude)?.let { r -> return r } }
        } catch (e: SecurityException) {
            // keine Erlaubnis für den Standort
        }
        val iso = java.util.Locale.getDefault().country
        return app.rucksack.RucksackApp.instance.mapLibrary.regions.firstOrNull { it.iso.equals(iso, ignoreCase = true) }
    }

    /** Bestimmt die Art auf einem (bereits verkleinerten) Foto. [latLon]: Aufnahmeort, falls bekannt. */
    suspend fun identify(photo: File, topK: Int = 5, latLon: DoubleArray? = null): Ranking {
        check(_installed.value) { tr("Arterkennung ist nicht installiert", "Species recognition is not installed") }
        releaseJob?.cancel()
        try {
            return withContext(worker) {
                val t = loadTable()
                val enc = encoder ?: Encoder(modelFile.absolutePath, threads()).also { encoder = it }
                val bmp = BitmapFactory.decodeFile(photo.absolutePath) ?: error(tr("Das Foto kann nicht gelesen werden", "The photo cannot be read"))
                val px = IntArray(bmp.width * bmp.height)
                bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                val w = bmp.width
                val h = bmp.height
                bmp.recycle()
                val start = System.currentTimeMillis()
                val emb = enc.embed(Preprocess.toTensor(px, w, h))
                val region = try { regionFor(latLon) } catch (e: Exception) { null }
                val bonus = region?.let { runCatching { app.rucksack.RucksackApp.instance.atlas.locationBonus(it) }.getOrNull() }
                val r = t.rank(emb, topK, bonus = bonus).copy(region = region?.displayName)
                Log.i(TAG, "Bestimmung in ${System.currentTimeMillis() - start} ms: ${r.top?.species?.scientific}")
                r
            }
        } finally {
            scheduleRelease()
        }
    }

    /** Artenliste und Modell schon laden, wenn der Tab «Natur» geöffnet wird (das erste Foto geht dann schneller). */
    fun prewarm() {
        if (!_installed.value || encoder != null) return
        scope.launch {
            try {
                withContext(worker) {
                    loadTable()
                    if (encoder == null) encoder = Encoder(modelFile.absolutePath, threads())
                }
            } catch (e: Throwable) {
                Log.w(TAG, "prewarm", e)
            } finally {
                scheduleRelease()
            }
        }
    }

    /** Modell nach einer Weile ohne Nutzung wieder aus dem Arbeitsspeicher nehmen. */
    private fun scheduleRelease() {
        releaseJob?.cancel()
        releaseJob = scope.launch {
            delay(RELEASE_AFTER_MS)
            withContext(worker) {
                encoder?.close()
                encoder = null
            }
        }
    }

    /** Foto aus Kamera oder Galerie bestimmen und Artikel dazu suchen (für den Tab «Natur»). */
    fun identifyPhoto(uri: Uri) {
        identifyJob?.cancel()
        identifyJob = scope.launch {
            val dir = File(ctx.filesDir, "nature-images").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            // Aufnahmeort aus dem Foto (falls die Kamera ihn speichert)
            val latLon: DoubleArray? = withContext(Dispatchers.IO) {
                try {
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        val ll = FloatArray(2)
                        if (android.media.ExifInterface(input).getLatLong(ll)) doubleArrayOf(ll[0].toDouble(), ll[1].toDouble()) else null
                    }
                } catch (e: Exception) {
                    null
                }
            }
            val photo = withContext(Dispatchers.IO) { runCatching { ImagePrep.prepare(ctx, uri, dir) }.getOrNull() }
            if (photo == null) {
                _current.value = null
                _error.value = tr("Das Foto konnte nicht geöffnet werden.", "The photo could not be opened.")
                return@launch
            }
            _current.value = Identification(photo)
            try {
                val r = identify(photo, latLon = latLon)
                _current.update { it?.copy(ranking = r, busy = false) }
                val articles = HashMap<String, RagSource>()
                for (h in r.hits) {
                    val s = h.species
                    wiki.findArticle(speciesNames(s, Lang.english))?.let { articles[s.scientific] = it }
                }
                _current.update { it?.copy(articles = articles) }
            } catch (e: Throwable) {
                Log.e(TAG, "identify", e)
                _current.update { it?.copy(busy = false, error = tr("Die Bestimmung ist fehlgeschlagen: ${e.message}", "Identification failed: ${e.message}")) }
            }
        }
    }

    fun clear() {
        identifyJob?.cancel()
        _current.value = null
    }

    fun clearError() {
        _error.value = null
    }

    companion object {
        private const val TAG = "Nature"
        const val MODEL_FILE = "bioclip2-vision-int8.onnx"
        const val MODEL_BYTES = 307_500_000L
        private const val KEY_VERIFIED = "verified"
        private const val KEY_MIRROR = "mirror"
        private const val RELEASE_AFTER_MS = 5 * 60_000L

        /**
         * Int8-Fassungen des Bild-Teils von BioCLIP 2 (MIT-Lizenz) auf Hugging Face.
         * Auf einen festen Stand fixiert und per Prüfsumme kontrolliert; alle drei wurden gegen
         * das Originalmodell getestet und liefern praktisch dieselben Ergebnisse.
         */
        val MIRRORS = listOf(
            Mirror(
                "https://huggingface.co/chichama/bioclip-2-onnx-int8/resolve/aedd6fb54160bdca757abb027993744604f55323/bioclip2-image-int8.onnx",
                "fb59cbb9c2b6118b47d74105dad9532151945fc00d02462767c58456534f9f35",
            ),
            Mirror(
                "https://huggingface.co/fushanbobfan/bioclip2-vitl14-image-onnx/resolve/64ecf34f3565d92945dfd51ebba0cd4341a90cff/bioclip2_vitl14_image_int8.onnx",
                "c95ddf2d2b5cf6ab18ac34fc341aea1f841235a19100a08323546f83eab26a04",
            ),
            Mirror(
                "https://huggingface.co/mahan-ym/bioclip-2-quantized/resolve/28df31a338efac8366d66660aed4753a528eae8b/onnx/bioclip2_model_int8.onnx",
                "6932aadb7f54f33a40ce0d38acf5e867de015eded62632f984d49cd2b1431f3f",
            ),
        )

        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().buffered(1 shl 20).use { input ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
