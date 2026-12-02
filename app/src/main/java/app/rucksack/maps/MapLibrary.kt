package app.rucksack.maps

import app.rucksack.core.tr

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import app.rucksack.maps.pm.Area
import app.rucksack.maps.pm.Extractor
import app.rucksack.maps.pm.HttpRangeSource
import app.rucksack.maps.pm.PmtilesFile
import app.rucksack.maps.pm.SourceGoneException
import app.rucksack.maps.pm.TileCover
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/** Eine heruntergeladene Kartendatei. */
data class MapFile(
    val id: String,
    val name: String,
    val detail: String,
    val maxZoom: Int,
    val bytes: Long,
    val build: String,
    val files: List<File>,
)

enum class JobState { WAITING, PLANNING, DOWNLOADING, PAUSED, FAILED }

/** Ein Auftrag in der Download-Warteschlange. */
data class MapJob(
    val id: String,               // Dateiname ohne Endung, z.B. CHE-14
    val name: String,
    val detailLabel: String,
    val maxZoom: Int,
    val polygons: List<DoubleArray>,
    val estimateMb: Int,
    val state: JobState = JobState.WAITING,
    val done: Long = 0,
    val total: Long = 0,
    val error: String? = null,
    val build: String? = null,
    val part: Int = 0,
    val parts: Int = 1,
) {
    val progress: Float get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("detail", detailLabel).put("maxZoom", maxZoom)
        .put("estimate", estimateMb).put("build", build ?: "")
        .put("polygons", JSONArray().apply { polygons.forEach { p -> put(JSONArray().apply { p.forEach { put(it) } }) } })

    companion object {
        fun fromJson(o: JSONObject): MapJob {
            val polys = o.getJSONArray("polygons")
            return MapJob(
                id = o.getString("id"), name = o.getString("name"), detailLabel = o.getString("detail"),
                maxZoom = o.getInt("maxZoom"), estimateMb = o.optInt("estimate"),
                polygons = List(polys.length()) { i -> polys.getJSONArray(i).let { a -> DoubleArray(a.length()) { a.getDouble(it) } } },
                state = JobState.PAUSED,
                build = o.optString("build").ifBlank { null },
            )
        }
    }
}

/**
 * Verwaltet die Offline-Karten: vorhandene Dateien, Warteschlange und den eigentlichen Download.
 * Die Downloads selbst laufen im [MapDownloadService], damit sie auch im Hintergrund weiterlaufen.
 */
class MapLibrary(private val ctx: Context) {
    val server = MapTileServer { name ->
        try {
            ctx.assets.open(name).use { it.readBytes() }
        } catch (e: java.io.IOException) {
            null
        }
    }
    private val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "maps").apply { mkdirs() }
    private val prefs = ctx.getSharedPreferences("maps", Context.MODE_PRIVATE)

    private val _files = MutableStateFlow<List<MapFile>>(emptyList())
    val files = _files.asStateFlow()

    private val _jobs = MutableStateFlow<List<MapJob>>(emptyList())
    val jobs = _jobs.asStateFlow()

    /** Wird erhöht, wenn sich die Kartendaten ändern (Karte neu laden). */
    private val _version = MutableStateFlow(0)
    val version = _version.asStateFlow()

    val regions: List<RegionDef> by lazy {
        Regions.parse(ctx.assets.open("maps/regions.json").use { it.readBytes().toString(Charsets.UTF_8) })
    }
    val sizes: SizeTable by lazy {
        try {
            SizeTable.parse(ctx.assets.open("maps/sizes.json").use { it.readBytes().toString(Charsets.UTF_8) })
        } catch (e: Exception) {
            SizeTable.EMPTY
        }
    }

    @Volatile
    private var cancel: AtomicBoolean? = null

    fun init() {
        server.start()
        // offene Aufträge von früher wiederherstellen
        val saved = prefs.getString("jobs", null)
        if (saved != null) {
            try {
                val a = JSONArray(saved)
                _jobs.value = List(a.length()) { MapJob.fromJson(a.getJSONObject(it)) }
            } catch (e: Exception) {
                Log.w(TAG, "Aufträge", e)
            }
        }
        reloadFiles()
    }

    private fun saveJobs() {
        val a = JSONArray()
        _jobs.value.forEach { a.put(it.toJson()) }
        prefs.edit().putString("jobs", a.toString()).apply()
    }

    @Synchronized
    fun reloadFiles() {
        val opened = mutableListOf<PmtilesFile>()
        // Teile grosser Länder (NAME~1, NAME~2 …) gehören zusammen
        val groups = LinkedHashMap<String, MutableList<Pair<File, PmtilesFile>>>()
        dir.listFiles { f -> f.name.endsWith(".pmtiles") }?.sortedBy { it.name }?.forEach { f ->
            try {
                val pf = PmtilesFile(f)
                opened += pf
                groups.getOrPut(f.nameWithoutExtension.substringBefore('~')) { mutableListOf() } += f to pf
            } catch (e: Exception) {
                Log.w(TAG, "Kartendatei defekt: ${f.name}", e)
            }
        }
        val list = groups.map { (id, parts) ->
            val first = parts.first().first
            val info = File(dir, first.nameWithoutExtension + ".json").takeIf { it.exists() }?.let {
                try { JSONObject(it.readText()) } catch (e: Exception) { null }
            }
            MapFile(
                id = id,
                name = info?.optString("name") ?: id,
                detail = info?.optString("detail") ?: "",
                maxZoom = parts.maxOf { it.second.header.maxZoom },
                bytes = parts.sumOf { it.first.length() },
                build = info?.optString("build") ?: "",
                files = parts.map { it.first },
            )
        }
        server.setFiles(opened)
        _files.value = list
        _version.value = server.version
    }

    fun delete(file: MapFile) = deleteAll(listOf(file))

    /** Mehrere Karten löschen, danach nur einmal neu einlesen */
    fun deleteAll(list: List<MapFile>) {
        for (file in list) for (f in file.files) {
            f.delete()
            File(dir, f.nameWithoutExtension + ".json").delete()
        }
        reloadFiles()
    }

    // ---------- Warteschlange ----------

    fun jobId(regionId: String, maxZoom: Int) = "$regionId-$maxZoom"

    fun enqueue(name: String, regionId: String, area: Area, detail: Detail, estimateMb: Int) {
        val id = jobId(regionId, detail.maxZoom)
        if (_jobs.value.any { it.id == id }) return
        _jobs.update { it + MapJob(id, name, detail.label, detail.maxZoom, area.polygons, estimateMb) }
        saveJobs()
        startService()
    }

    fun enqueueWorld(maxZoom: Int, estimateMb: Int) {
        val id = "WORLD-$maxZoom"
        if (_jobs.value.any { it.id == id }) return
        _jobs.update { it + MapJob(id, tr("Weltkarte", "World map"), tr("Übersicht", "Overview"), maxZoom, Area.WORLD.polygons, estimateMb) }
        saveJobs()
        startService()
    }

    fun resumeAll() {
        _jobs.update { l -> l.map { if (it.state == JobState.PAUSED || it.state == JobState.FAILED) it.copy(state = JobState.WAITING, error = null) else it } }
        startService()
    }

    fun pauseAll() {
        cancel?.set(true)
        _jobs.update { l -> l.map { if (it.state == JobState.WAITING) it.copy(state = JobState.PAUSED) else it } }
    }

    fun remove(job: MapJob) {
        val current = _jobs.value.firstOrNull { it.id == job.id }
        if (current?.state == JobState.PLANNING || current?.state == JobState.DOWNLOADING) cancel?.set(true)
        _jobs.update { l -> l.filter { it.id != job.id } }
        saveJobs()
        Thread {
            // kurz warten, bis der laufende Download die Dateien freigibt
            Thread.sleep(1500)
            dir.listFiles { f ->
                val n = f.name
                n == "${job.id}.pmtiles.part" || n == "${job.id}.progress" || n.startsWith("${job.id}~")
            }?.forEach { it.delete() }
            reloadFiles()
        }.start()
    }

    private fun startService() {
        ContextCompat.startForegroundService(ctx, Intent(ctx, MapDownloadService::class.java))
    }

    fun nextWaiting(): MapJob? = _jobs.value.firstOrNull { it.state == JobState.WAITING }

    private fun updateJob(id: String, f: (MapJob) -> MapJob) {
        _jobs.update { l -> l.map { if (it.id == id) f(it) else it } }
    }

    /** Neueste Version der Weltkarte von Protomaps (wird täglich neu gebaut). */
    private fun latestBuild(): String {
        try {
            val c = URL("https://build-metadata.protomaps.dev/builds.json").openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 20000
            c.setRequestProperty("User-Agent", "Rucksack-Android/0.2")
            val txt = c.inputStream.bufferedReader().readText()
            c.disconnect()
            val arr = JSONArray(txt)
            var best = ""
            for (i in 0 until arr.length()) {
                val k = arr.getJSONObject(i).optString("key")
                if (k.endsWith(".pmtiles") && k > best) best = k
            }
            if (best.isNotEmpty()) return best
        } catch (e: Exception) {
            Log.w(TAG, "Build-Liste", e)
        }
        return sizes.build.ifBlank { throw IllegalStateException(tr("Kartenquelle nicht erreichbar", "Map source not reachable")) }
    }

    /** Führt einen Auftrag aus (im Hintergrund-Thread des Dienstes). */
    fun run(job: MapJob, onProgress: (MapJob) -> Unit): Boolean {
        val c = AtomicBoolean(false)
        cancel = c
        var build = job.build
        try {
            updateJob(job.id) { it.copy(state = JobState.PLANNING, error = null) }
            if (build == null) build = latestBuild()
            updateJob(job.id) { it.copy(build = build) }
            saveJobs()

            val area = Area(job.polygons)
            val pieces = TileCover.chunks(area, job.maxZoom)
            val zb = minOf(TileCover.BASE_ZOOM, job.maxZoom)
            for ((k, cells) in pieces.withIndex()) {
                val pieceId = if (pieces.size == 1) job.id else "${job.id}~${k + 1}"
                val target = File(dir, "$pieceId.pmtiles")
                if (target.exists()) continue // Teil schon fertig
                updateJob(job.id) { it.copy(part = k + 1, parts = pieces.size, state = JobState.PLANNING, done = 0, total = 0) }
                val part = File(dir, "$pieceId.pmtiles.part")
                val progress = File(dir, "$pieceId.progress")
                val ranges = TileCover.coverCells(cells, zb, 0, job.maxZoom)
                val bounds = if (pieces.size == 1) doubleArrayOf(area.minLon, area.minLat, area.maxLon, area.maxLat)
                else TileCover.cellBounds(cells, zb)
                var attempt = 0
                while (true) {
                    val url = "https://build.protomaps.com/$build"
                    val src = HttpRangeSource(url)
                    try {
                        val plan = Extractor.planRanges(src, ranges, 0, job.maxZoom, bounds, threads = 6, cancel = c)
                        val free = (ctx.getExternalFilesDir(null) ?: ctx.filesDir).usableSpace
                        val already = if (part.exists()) part.length() else 0L
                        if (plan.dataBytes - already > free - 100_000_000L) {
                            throw IllegalStateException(tr("Zu wenig Speicher: braucht ${plan.dataBytes / 1_000_000} MB", "Not enough storage: needs ${plan.dataBytes / 1_000_000} MB"))
                        }
                        updateJob(job.id) { it.copy(state = JobState.DOWNLOADING, total = plan.dataBytes) }
                        var lastUi = 0L
                        Extractor.download(src, plan, plan.signature(build!!), part, progress, threads = 6, cancel = c) { d, t ->
                            val now = System.currentTimeMillis()
                            if (now - lastUi > 500 || d == t) {
                                lastUi = now
                                updateJob(job.id) { it.copy(done = d, total = t) }
                                _jobs.value.firstOrNull { it.id == job.id }?.let(onProgress)
                            }
                        }
                        break
                    } catch (e: SourceGoneException) {
                        // Diese Version gibt es nicht mehr: mit der neuesten von vorne beginnen
                        if (attempt++ > 0) throw e
                        dir.listFiles { f -> f.name.startsWith(job.id) && (f.name.endsWith(".part") || f.name.endsWith(".progress") || f.name.contains("~")) }
                            ?.forEach { it.delete() }
                        build = latestBuild()
                        updateJob(job.id) { it.copy(build = build) }
                        saveJobs()
                    }
                }
                if (c.get()) throw InterruptedException()
                target.delete()
                part.renameTo(target)
                progress.delete()
                File(dir, "$pieceId.json").writeText(
                    JSONObject().put("name", job.name).put("detail", job.detailLabel).put("build", build)
                        .put("group", job.id).toString()
                )
            }

            // Gleiche Region in anderer Detailstufe ersetzen
            val regionPrefix = job.id.substringBeforeLast('-') + "-"
            dir.listFiles { f ->
                f.name.startsWith(regionPrefix) && f.name.endsWith(".pmtiles") && f.nameWithoutExtension.substringBefore('~') != job.id
            }?.forEach { old ->
                old.delete()
                File(dir, old.nameWithoutExtension + ".json").delete()
            }
            _jobs.update { l -> l.filter { it.id != job.id } }
            saveJobs()
            reloadFiles()
            return true
        } catch (e: InterruptedException) {
            updateJob(job.id) { it.copy(state = JobState.PAUSED) }
            saveJobs()
            return false
        } catch (e: Throwable) {
            Log.e(TAG, "Download ${job.id}", e)
            val msg = when (e) {
                is java.net.UnknownHostException -> tr("Kein Internet", "No internet")
                is OutOfMemoryError -> tr("Gebiet zu gross für den Arbeitsspeicher – bitte kleinere Länder wählen", "Area too large for the phone's memory – please choose smaller countries")
                else -> e.message ?: e.javaClass.simpleName
            }
            updateJob(job.id) { it.copy(state = JobState.FAILED, error = msg) }
            saveJobs()
            return false
        } finally {
            cancel = null
        }
    }

    companion object {
        private const val TAG = "MapLibrary"
    }
}
