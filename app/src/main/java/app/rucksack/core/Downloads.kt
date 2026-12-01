package app.rucksack.core

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class DownloadKind { ZIM, MODEL }

data class DownloadInfo(
    val id: Long,
    val kind: DownloadKind,
    val fileName: String,
    val title: String,
    val downloaded: Long,
    val total: Long,
    val status: Int,
    val reason: Int,
    val bytesPerSecond: Long = 0,
    val note: String? = null,
) {
    val progress: Float get() = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
    val failed: Boolean get() = status == DownloadManager.STATUS_FAILED
    val paused: Boolean get() = status == DownloadManager.STATUS_PAUSED || status == DownloadManager.STATUS_PENDING

    fun statusText(): String = when (status) {
        DownloadManager.STATUS_PENDING -> note ?: tr("Wartet …", "Waiting …")
        DownloadManager.STATUS_PAUSED -> when (reason) {
            DownloadManager.PAUSED_WAITING_FOR_NETWORK -> tr("Wartet auf Internet", "Waiting for internet")
            DownloadManager.PAUSED_QUEUED_FOR_WIFI -> tr("Wartet auf WLAN", "Waiting for Wi-Fi")
            DownloadManager.PAUSED_WAITING_TO_RETRY -> tr("Neuer Versuch gleich …", "Retrying shortly …")
            else -> tr("Pausiert – öffne die App zum Fortsetzen", "Paused – open the app to continue")
        }
        DownloadManager.STATUS_RUNNING -> note ?: buildString {
            append(formatBytes(downloaded)).append(tr(" von ", " of ")).append(formatBytes(total))
            if (bytesPerSecond > 0) {
                append(" · ").append(formatBytes(bytesPerSecond)).append("/s")
                val rest = (total - downloaded) / bytesPerSecond
                if (rest > 0) append(tr(" · noch ", " · ")).append(formatDuration(rest))
            }
        }
        DownloadManager.STATUS_FAILED -> note?.let { tr("Fehler: $it", "Error: $it") } ?: when (reason) {
            DownloadManager.ERROR_INSUFFICIENT_SPACE -> tr("Fehler: zu wenig Speicher", "Error: not enough storage")
            DownloadManager.ERROR_HTTP_DATA_ERROR, DownloadManager.ERROR_CANNOT_RESUME -> tr("Fehler: Verbindung abgebrochen", "Error: connection lost")
            else -> tr("Fehler ($reason)", "Error ($reason)")
        }
        else -> ""
    }
}

fun formatDuration(seconds: Long): String = when {
    seconds < 60 -> tr("< 1 Min.", "< 1 min left")
    seconds < 3600 -> tr("${(seconds + 59) / 60} Min.", "${(seconds + 59) / 60} min left")
    else -> String.format(Locale.GERMAN, tr("%d Std. %d Min.", "%d h %d min left"), seconds / 3600, (seconds % 3600) / 60)
}

/**
 * Grosse Downloads (Wikipedia, KI-Modelle). Sie laufen in einem eigenen Vordergrund-Dienst über
 * mehrere Verbindungen gleichzeitig ([SegmentedDownload]); Wikipedia & Co. zusätzlich von mehreren
 * Kiwix-Spiegelservern mit Prüfsumme pro Stück. Während des Downloads heisst die Datei "<name>.dl"
 * und wird erst am Schluss umbenannt.
 *
 * Downloads aus älteren Versionen liefen über den DownloadManager von Android. Noch laufende werden
 * beim Start übernommen: Das bisher Geladene wird geprüft und weiterverwendet.
 */
class Downloads(private val ctx: Context, private val scope: CoroutineScope) {
    private val dm = ctx.getSystemService(DownloadManager::class.java)
    private val prefs = ctx.getSharedPreferences("downloads", Context.MODE_PRIVATE)
    private val fastPrefs = ctx.getSharedPreferences("fast-downloads", Context.MODE_PRIVATE)

    enum class FastState { WAITING, RUNNING, NO_NETWORK, PAUSED, FAILED }

    data class FastJob(
        val id: Long,
        val url: String,
        val kind: DownloadKind,
        val fileName: String,
        val title: String,
        val state: FastState = FastState.WAITING,
        val adoptUpTo: Long = 0,
        val done: Long = 0,
        val total: Long = 0,
        val speed: Long = 0,
        val note: String? = null,
        val error: String? = null,
    )

    private val legacy = MutableStateFlow<List<DownloadInfo>>(emptyList())
    private val fast = MutableStateFlow(loadFastJobs())

    private val _active = MutableStateFlow<List<DownloadInfo>>(emptyList())
    val active = _active.asStateFlow()

    private val _finished = MutableSharedFlow<DownloadInfo>(extraBufferCapacity = 16)
    val finished = _finished.asSharedFlow()

    private var pollJob: Job? = null
    @Volatile private var runningId: Long? = null
    @Volatile private var cancelFlag = AtomicBoolean(false)

    init {
        // Nach einem Absturz oder Neustart: «läuft» gibt es nicht mehr
        fast.update { l -> l.map { if (it.state == FastState.RUNNING) it.copy(state = FastState.WAITING, speed = 0) else it } }
        publish()
    }

    fun dirFor(kind: DownloadKind): File = when (kind) {
        DownloadKind.ZIM -> Storage.zimDir(ctx)
        DownloadKind.MODEL -> Storage.modelDir(ctx)
    }

    // ---------- Öffentliche Schnittstelle ----------

    fun start(url: String, kind: DownloadKind, fileName: String, title: String): Long {
        fast.value.firstOrNull { it.fileName == fileName }?.let { return it.id }
        val id = -System.currentTimeMillis()
        File(dirFor(kind), "$fileName.dl").delete()
        File(dirFor(kind), "$fileName.dl.state").delete()
        fast.update { it + FastJob(id, url, kind, fileName, title) }
        saveFastJobs()
        startService()
        return id
    }

    fun isDownloading(fileName: String): Boolean = _active.value.any { it.fileName == fileName && !it.failed }

    fun cancel(id: Long) {
        if (id < 0) {
            val job = fast.value.firstOrNull { it.id == id } ?: return
            fast.update { l -> l.filter { it.id != id } }
            saveFastJobs()
            if (runningId == id) cancelFlag.set(true) else deleteTemp(job)
            return
        }
        try {
            dm.remove(id)
        } catch (_: Exception) {
        }
        prefs.edit().remove(id.toString()).apply()
        refresh()
    }

    fun retry(id: Long) {
        fast.update { l -> l.map { if (it.id == id) it.copy(state = FastState.WAITING, error = null, note = null) else it } }
        saveFastJobs()
        startService()
    }

    /** Beim Öffnen der App: alte Downloads übernehmen, wartende fortsetzen. */
    fun resume() {
        migrateLegacy()
        var any = false
        fast.update { l ->
            l.map {
                if (it.state == FastState.PAUSED || it.state == FastState.NO_NETWORK) it.copy(state = FastState.WAITING) else it
            }.also { list -> any = list.any { it.state == FastState.WAITING } }
        }
        saveFastJobs()
        if (any) startService()
        ensurePolling()
    }

    private fun startService() {
        try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, FileDownloadService::class.java))
        } catch (e: Exception) {
            // z.B. App im Hintergrund: wird beim nächsten Öffnen fortgesetzt
            Log.w(TAG, "Download-Dienst konnte nicht starten", e)
        }
    }

    // ---------- Für den Download-Dienst ----------

    /** Nächster Download, der jetzt laufen kann (oder null). */
    fun nextJob(): FastJob? {
        val online = isOnline()
        return fast.value.firstOrNull { it.state == FastState.WAITING || (online && it.state == FastState.NO_NETWORK) }
    }

    fun hasJobsWaitingForNetwork(): Boolean = fast.value.any { it.state == FastState.NO_NETWORK }

    /** Android 15+ begrenzt die Laufzeit des Dienstes: laufenden Download anhalten. */
    fun pauseAll() {
        cancelFlag.set(true)
        fast.update { l -> l.map { if (it.state == FastState.WAITING || it.state == FastState.RUNNING) it.copy(state = FastState.PAUSED, speed = 0) else it } }
        saveFastJobs()
    }

    /** Führt einen Download aus (blockierend, im Dienst-Thread). */
    fun run(job: FastJob, onUpdate: (FastJob) -> Unit) {
        val dir = dirFor(job.kind)
        val target = File(dir, "${job.fileName}.dl")
        val stateFile = File(dir, "${job.fileName}.dl.state")
        val flag = AtomicBoolean(false)
        cancelFlag = flag
        runningId = job.id
        updateFast(job.id) { it.copy(state = FastState.RUNNING, error = null, note = tr("Verbindet …", "Connecting …"), speed = 0) }
        try {
            var sources = listOf(job.url)
            var pieceLength = 0
            var hashes = emptyList<ByteArray>()
            val meta = if (job.url.contains("kiwix.org") && job.url.endsWith(".zim")) Metalink.fetch("${job.url}.meta4") else null
            val size = if (meta != null) {
                sources = meta.mirrors + job.url
                pieceLength = meta.pieceLength
                hashes = meta.pieceSha1
                meta.size
            } else {
                SegmentedDownload.probeSize(job.url)
            }
            if (!target.exists()) {
                val free = try { StatFs(dir.path).availableBytes } catch (e: Exception) { Long.MAX_VALUE }
                if (free < size + 100_000_000L) {
                    throw IOException(tr("zu wenig Speicher (${formatBytes(size)} nötig, ${formatBytes(free)} frei)", "not enough storage (${formatBytes(size)} needed, ${formatBytes(free)} free)"))
                }
            }
            val d = SegmentedDownload(sources, size, target, stateFile, pieceLength, hashes)
            var lastUi = 0L
            val ok = d.run(flag, job.adoptUpTo) { p ->
                updateFast(job.id) { it.copy(done = p.done, total = p.total, speed = p.bytesPerSecond, note = p.note) }
                val now = System.currentTimeMillis()
                if (now - lastUi > 1000) {
                    lastUi = now
                    fast.value.firstOrNull { it.id == job.id }?.let(onUpdate)
                }
            }
            val stillWanted = fast.value.any { it.id == job.id }
            when {
                ok && stillWanted -> {
                    val final = File(dir, job.fileName)
                    final.delete()
                    if (!target.renameTo(final)) throw IOException(tr("Datei konnte nicht umbenannt werden", "File could not be renamed"))
                    stateFile.delete()
                    fast.update { l -> l.filter { it.id != job.id } }
                    saveFastJobs()
                    _finished.tryEmit(DownloadInfo(job.id, job.kind, job.fileName, job.title, size, size, DownloadManager.STATUS_SUCCESSFUL, 0))
                }
                !stillWanted -> deleteTemp(job)   // vom Benutzer abgebrochen
                else -> updateFast(job.id) {
                    // angehalten (z.B. Zeitlimit von Android): beim nächsten Öffnen weiter
                    it.copy(state = if (it.state == FastState.RUNNING) FastState.PAUSED else it.state, speed = 0, note = null, adoptUpTo = 0)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Download ${job.fileName}", e)
            if (fast.value.none { it.id == job.id }) {
                deleteTemp(job)
            } else {
                val online = isOnline()
                updateFast(job.id) {
                    it.copy(
                        state = if (online) FastState.FAILED else FastState.NO_NETWORK,
                        error = e.message ?: e.javaClass.simpleName,
                        speed = 0,
                        note = null,
                        // Übernahme nur beim ersten Mal; danach gilt der gespeicherte Stand
                        adoptUpTo = if (stateFile.exists()) 0 else it.adoptUpTo,
                    )
                }
            }
        } finally {
            runningId = null
            saveFastJobs()
        }
    }

    private fun deleteTemp(job: FastJob) {
        Thread {
            Thread.sleep(1500) // laufende Schreibvorgänge abwarten
            File(dirFor(job.kind), "${job.fileName}.dl").delete()
            File(dirFor(job.kind), "${job.fileName}.dl.state").delete()
            File(dirFor(job.kind), "${job.fileName}.dl.state.tmp").delete()
        }.start()
    }

    private fun isOnline(): Boolean = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: Exception) {
        true
    }

    private fun updateFast(id: Long, f: (FastJob) -> FastJob) {
        fast.update { l -> l.map { if (it.id == id) f(it) else it } }
        publish()
    }

    private fun saveFastJobs() {
        val arr = JSONArray()
        for (j in fast.value) {
            arr.put(JSONObject().apply {
                put("id", j.id); put("url", j.url); put("kind", j.kind.name); put("file", j.fileName)
                put("title", j.title); put("state", j.state.name); put("adopt", j.adoptUpTo)
                put("done", j.done); put("total", j.total)
                j.error?.let { put("error", it) }
            })
        }
        fastPrefs.edit().putString("jobs", arr.toString()).apply()
        publish()
    }

    private fun loadFastJobs(): List<FastJob> = try {
        val arr = JSONArray(fastPrefs.getString("jobs", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            FastJob(
                id = o.getLong("id"), url = o.getString("url"), kind = DownloadKind.valueOf(o.getString("kind")),
                fileName = o.getString("file"), title = o.getString("title"),
                state = runCatching { FastState.valueOf(o.getString("state")) }.getOrDefault(FastState.WAITING),
                adoptUpTo = o.optLong("adopt"), done = o.optLong("done"), total = o.optLong("total"),
                error = if (o.has("error")) o.getString("error") else null,
            )
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun FastJob.toInfo(): DownloadInfo {
        val (status, reason) = when (state) {
            FastState.WAITING -> DownloadManager.STATUS_PENDING to 0
            FastState.RUNNING -> DownloadManager.STATUS_RUNNING to 0
            FastState.NO_NETWORK -> DownloadManager.STATUS_PAUSED to DownloadManager.PAUSED_WAITING_FOR_NETWORK
            FastState.PAUSED -> DownloadManager.STATUS_PAUSED to DownloadManager.PAUSED_UNKNOWN
            FastState.FAILED -> DownloadManager.STATUS_FAILED to 0
        }
        val n = if (state == FastState.FAILED) error else note
        return DownloadInfo(id, kind, fileName, title, done, total, status, reason, speed, n)
    }

    private fun publish() {
        _active.value = legacy.value + fast.value.map { it.toInfo() }
    }

    // ---------- Übernahme alter Downloads des Android-DownloadManagers ----------

    private fun migrateLegacy() {
        for ((k, v) in prefs.all) {
            val id = k.toLongOrNull() ?: continue
            val parts = (v as? String)?.split("|", limit = 3) ?: continue
            if (parts.size < 3) continue
            val kind = runCatching { DownloadKind.valueOf(parts[0]) }.getOrNull() ?: continue
            val (fileName, title) = parts[1] to parts[2]
            try {
                val c = dm.query(DownloadManager.Query().setFilterById(id)) ?: continue
                if (!c.moveToFirst()) {
                    c.close()
                    continue
                }
                val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val soFar = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val uri = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_URI))
                c.close()
                if (status == DownloadManager.STATUS_SUCCESSFUL || uri.isNullOrBlank()) continue
                val dir = dirFor(kind)
                val part = File(dir, "$fileName.part")
                val dl = File(dir, "$fileName.dl")
                File(dir, "$fileName.dl.state").delete()
                // Datei erst umbenennen, dann den alten Download entfernen (sonst löscht Android sie)
                var adopt = 0L
                if (part.exists()) {
                    dl.delete()
                    if (part.renameTo(dl)) adopt = soFar
                }
                dm.remove(id)
                prefs.edit().remove(k).apply()
                if (fast.value.none { it.fileName == fileName }) {
                    fast.update { it + FastJob(-System.currentTimeMillis() - fast.value.size, uri, kind, fileName, title, adoptUpTo = adopt) }
                }
                Log.i(TAG, "Alten Download übernommen: $fileName (${formatBytes(adopt)} vorhanden)")
            } catch (e: Exception) {
                Log.w(TAG, "Übernahme fehlgeschlagen: $fileName", e)
            }
        }
        saveFastJobs()
        refresh()
    }

    fun ensurePolling() {
        if (pollJob?.isActive == true) return
        if (prefs.all.isEmpty()) {
            legacy.value = emptyList()
            publish()
            return
        }
        pollJob = scope.launch {
            while (isActive) {
                val running = refresh()
                if (!running) break
                delay(1000)
            }
        }
    }

    /** Liest den Stand der alten DownloadManager-Downloads. Gibt true zurück, solange noch etwas läuft. */
    @Synchronized
    fun refresh(): Boolean {
        val entries = prefs.all.mapNotNull { (k, v) ->
            val id = k.toLongOrNull() ?: return@mapNotNull null
            val parts = (v as? String)?.split("|", limit = 3) ?: return@mapNotNull null
            if (parts.size < 3) return@mapNotNull null
            val kind = runCatching { DownloadKind.valueOf(parts[0]) }.getOrNull() ?: return@mapNotNull null
            Triple(id, kind, parts[1] to parts[2])
        }
        if (entries.isEmpty()) {
            legacy.value = emptyList()
            publish()
            return false
        }
        val infos = mutableListOf<DownloadInfo>()
        var anyRunning = false
        for ((id, kind, nameTitle) in entries) {
            val (fileName, title) = nameTitle
            val c = try {
                dm.query(DownloadManager.Query().setFilterById(id))
            } catch (e: Exception) {
                null
            }
            if (c == null || !c.moveToFirst()) {
                c?.close()
                prefs.edit().remove(id.toString()).apply()
                continue
            }
            val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
            val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            c.close()
            val info = DownloadInfo(id, kind, fileName, title, done, total, status, reason)
            if (status == DownloadManager.STATUS_SUCCESSFUL) {
                val dir = dirFor(kind)
                val part = File(dir, "$fileName.part")
                val target = File(dir, fileName)
                if (part.exists()) {
                    target.delete()
                    part.renameTo(target)
                }
                prefs.edit().remove(id.toString()).apply()
                try {
                    dm.remove(id) // Datei ist bereits umbenannt, wird also nicht gelöscht
                } catch (_: Exception) {
                }
                _finished.tryEmit(info)
            } else {
                infos += info
                if (status != DownloadManager.STATUS_FAILED) anyRunning = true
            }
        }
        legacy.value = infos
        publish()
        return anyRunning
    }

    companion object {
        private const val TAG = "Downloads"
    }
}
