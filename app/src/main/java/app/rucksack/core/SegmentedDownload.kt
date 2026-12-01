package app.rucksack.core

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.BitSet
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Lädt eine grosse Datei in Stücken über mehrere Verbindungen gleichzeitig, auf Wunsch von mehreren
 * Spiegelservern. Schnelle Server bekommen mehr Arbeit, fehlerhafte werden eine Weile gemieden.
 * Mit Prüfsummen (Kiwix-Metalink) wird jedes 4-MB-Stück einzeln geprüft. Der Stand wird laufend
 * gespeichert, ein Abbruch kostet also höchstens die Stücke, die gerade unterwegs waren.
 */
class SegmentedDownload(
    sources: List<String>,
    val size: Long,
    private val file: File,
    private val stateFile: File,
    pieceLength: Int = 0,
    private val pieceSha1: List<ByteArray> = emptyList(),
    connections: Int = 0,
    private val userAgent: String = USER_AGENT,
) {
    val pieceLength: Int = if (pieceSha1.isNotEmpty() && pieceLength > 0) pieceLength else DEFAULT_PIECE
    val pieceCount: Int = ((size + this.pieceLength - 1) / this.pieceLength).toInt()

    data class Progress(
        val done: Long,
        val total: Long,
        val bytesPerSecond: Long = 0,
        val servers: Int = 0,
        val note: String? = null,
    )

    private class Source(val url: String) {
        var speed = 0.0        // Bytes pro Sekunde und Verbindung (gleitender Mittelwert)
        var active = 0
        var errors = 0
        var disabledUntil = 0L
    }

    private val sources = sources.distinct().map { Source(it) }
    private val connections = if (connections > 0) connections else if (this.sources.size > 1) 8 else 6
    private val maxPerSource = if (this.sources.size > 1) 4 else this.connections
    private val lock = Object()
    private val done = BitSet(pieceCount)
    private val claimed = BitSet(pieceCount)   // erledigt oder gerade unterwegs
    private val doneBytes = AtomicLong()
    private val stop = AtomicBoolean(false)
    @Volatile private var lastPieceAt = 0L
    @Volatile private var fatal: IOException? = null

    init {
        require(size > 0)
    }

    private fun pieceSize(i: Int): Int =
        if (i == pieceCount - 1) (size - i.toLong() * pieceLength).toInt() else pieceLength

    /**
     * Lädt alles, was noch fehlt. [adoptUpTo]: so viele Bytes am Anfang der Datei stammen von einem
     * früheren Download (z.B. vom Android-DownloadManager) und werden geprüft und übernommen.
     * Gibt true zurück, wenn die Datei vollständig ist, false bei Abbruch über [cancel].
     */
    fun run(cancel: AtomicBoolean, adoptUpTo: Long = 0, onProgress: (Progress) -> Unit = {}): Boolean {
        val hadState = loadState()
        RandomAccessFile(file, "rw").use { raf ->
            if (raf.length() != size) raf.setLength(size)
            val ch = raf.channel
            if (!hadState && adoptUpTo > 0) {
                adopt(ch, adoptUpTo, cancel, onProgress)
                saveState()
            }
            if (cancel.get()) return false
            if (done.cardinality() < pieceCount) {
                onProgress(Progress(doneBytes.get(), size, note = tr("Sucht die schnellsten Server …", "Finding the fastest servers …")))
                probe()
                download(ch, cancel, onProgress)
            }
            ch.force(false)
        }
        saveState()
        fatal?.let { throw it }
        if (done.cardinality() < pieceCount) {
            if (cancel.get()) return false
            throw IOException(tr("Download unvollständig", "Download incomplete"))
        }
        stateFile.delete()
        return true
    }

    private fun download(ch: FileChannel, cancel: AtomicBoolean, onProgress: (Progress) -> Unit) {
        lastPieceAt = System.currentTimeMillis()
        val workers = (0 until connections).map { n -> Thread({ worker(ch, cancel) }, "download-$n").apply { start() } }
        val window = ArrayDeque<Pair<Long, Long>>()
        var lastSave = System.currentTimeMillis()
        while (workers.any { it.isAlive }) {
            Thread.sleep(500)
            val now = System.currentTimeMillis()
            val d = doneBytes.get()
            window.addLast(now to d)
            while (window.size > 2 && now - window.first().first > 6000) window.removeFirst()
            val (t0, d0) = window.first()
            val speed = if (now > t0) (d - d0) * 1000 / (now - t0) else 0
            val servers = synchronized(lock) { sources.count { it.active > 0 } }
            onProgress(Progress(d, size, speed, servers))
            if (now - lastSave > 3000) {
                saveState()
                lastSave = now
            }
            if (cancel.get()) stop.set(true)
            if (now - lastPieceAt > STALL_MS) {
                fatal = IOException(tr("Keine Verbindung zu den Download-Servern", "No connection to the download servers"))
                stop.set(true)
            }
        }
    }

    private fun worker(ch: FileChannel, cancel: AtomicBoolean) {
        val buf = ByteArray(pieceLength)
        val sha1 = if (pieceSha1.isNotEmpty()) MessageDigest.getInstance("SHA-1") else null
        while (!stop.get() && !cancel.get()) {
            val range = claim() ?: return
            val src = pickSource()
            if (src == null) {
                release(range.first, range.last)
                Thread.sleep(1000)
                continue
            }
            var next = range.first
            try {
                fetch(src, range, ch, buf, sha1) { next = it + 1 }
                synchronized(lock) { src.errors = 0 }
            } catch (e: Exception) {
                synchronized(lock) {
                    src.errors++
                    // nach wiederholten Fehlern den Server eine Weile meiden
                    if (src.errors >= 3) src.disabledUntil = System.currentTimeMillis() + 60_000L * minOf(src.errors - 2, 5)
                }
                if (!stop.get()) Thread.sleep(minOf(10_000L, 500L * src.errors))
            } finally {
                synchronized(lock) { src.active-- }
                if (next <= range.last) release(next, range.last)
            }
        }
    }

    private fun claim(): IntRange? = synchronized(lock) {
        val first = claimed.nextClearBit(0)
        if (first >= pieceCount) return null
        var last = first
        while (last + 1 < pieceCount && last + 1 - first < BATCH && !claimed[last + 1]) last++
        claimed.set(first, last + 1)
        first..last
    }

    private fun release(from: Int, to: Int) = synchronized(lock) {
        for (i in from..to) if (!done[i]) claimed.clear(i)
    }

    /** Server mit dem besten Tempo pro Verbindung, gemessen an seiner aktuellen Auslastung. */
    private fun pickSource(): Source? = synchronized(lock) {
        val now = System.currentTimeMillis()
        val s = sources.filter { it.disabledUntil <= now && it.active < maxPerSource }
            .maxByOrNull { (it.speed + 1.0) / (it.active + 1) } ?: return null
        s.active++
        s
    }

    private fun fetch(src: Source, range: IntRange, ch: FileChannel, buf: ByteArray, sha1: MessageDigest?, onPiece: (Int) -> Unit) {
        val start = range.first.toLong() * pieceLength
        val end = minOf(size, (range.last + 1).toLong() * pieceLength) - 1
        val conn = open(src.url, start, end)
        var ok = false
        try {
            conn.inputStream.use { input ->
                for (i in range) {
                    val len = pieceSize(i)
                    val t0 = System.nanoTime()
                    var pos = 0
                    while (pos < len) {
                        if (stop.get()) throw IOException("abgebrochen")
                        val n = input.read(buf, pos, len - pos)
                        if (n < 0) throw IOException(tr("Verbindung vorzeitig beendet", "Connection closed early"))
                        pos += n
                    }
                    if (sha1 != null) {
                        sha1.reset()
                        sha1.update(buf, 0, len)
                        if (!sha1.digest().contentEquals(pieceSha1[i])) throw IOException(tr("Prüfsumme falsch (Stück $i)", "Checksum mismatch (piece $i)"))
                    }
                    val bb = ByteBuffer.wrap(buf, 0, len)
                    var p = i.toLong() * pieceLength
                    while (bb.hasRemaining()) p += ch.write(bb, p)
                    synchronized(lock) {
                        done.set(i)
                        val secs = (System.nanoTime() - t0) / 1e9
                        if (secs > 0) {
                            val v = len / secs
                            src.speed = if (src.speed == 0.0) v else 0.7 * src.speed + 0.3 * v
                        }
                    }
                    doneBytes.addAndGet(len.toLong())
                    lastPieceAt = System.currentTimeMillis()
                    onPiece(i)
                }
            }
            ok = true
        } finally {
            // Bei Erfolg bleibt die Verbindung für die nächste Anfrage offen (keep-alive)
            if (!ok) conn.disconnect()
        }
    }

    private fun open(url: String, start: Long, end: Long): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("User-Agent", userAgent)
        conn.setRequestProperty("Range", "bytes=$start-$end")
        val code = conn.responseCode
        val cr = conn.getHeaderField("Content-Range")
        if (code != 206 || cr == null || !cr.startsWith("bytes $start-$end/")) {
            conn.disconnect()
            throw IOException(tr("Server liefert keinen passenden Teil (HTTP $code, $cr)", "Server did not return the requested part (HTTP $code, $cr)"))
        }
        return conn
    }

    /** Alle Server kurz anfragen und nach Tempo ordnen; nicht erreichbare werden vorerst gemieden. */
    private fun probe() {
        val first = synchronized(lock) { done.nextClearBit(0) }
        val start = first.toLong() * pieceLength
        val end = minOf(size, start + PROBE_BYTES) - 1
        val threads = sources.map { s ->
            Thread {
                try {
                    val t0 = System.nanoTime()
                    val c = open(s.url, start, end)
                    val n = c.inputStream.use { it.readBytes().size }
                    val secs = (System.nanoTime() - t0) / 1e9
                    synchronized(lock) { s.speed = n / secs }
                } catch (e: Exception) {
                    synchronized(lock) {
                        s.errors = 1
                        s.disabledUntil = System.currentTimeMillis() + 60_000
                    }
                }
            }.apply { start() }
        }
        threads.forEach { it.join(20_000) }
        if (synchronized(lock) { sources.none { it.speed > 0 } }) {
            throw IOException(tr("Kein Download-Server erreichbar", "No download server reachable"))
        }
    }

    /** Daten eines früheren Downloads prüfen und übernehmen. */
    private fun adopt(ch: FileChannel, upTo: Long, cancel: AtomicBoolean, onProgress: (Progress) -> Unit) {
        val limit = minOf(upTo, size)
        var count = if (limit >= size) pieceCount else (limit / pieceLength).toInt()
        // Ohne Prüfsummen ein Stück Sicherheitsabstand lassen
        if (pieceSha1.isEmpty() && limit < size) count = maxOf(0, count - 1)
        val bb = ByteBuffer.allocate(pieceLength)
        val sha1 = if (pieceSha1.isNotEmpty()) MessageDigest.getInstance("SHA-1") else null
        var lastUi = 0L
        for (i in 0 until count) {
            if (cancel.get()) break
            val len = pieceSize(i)
            bb.clear()
            bb.limit(len)
            var p = i.toLong() * pieceLength
            while (bb.hasRemaining()) {
                val n = ch.read(bb, p)
                if (n < 0) break
                p += n
            }
            if (bb.hasRemaining()) break
            val good = sha1 == null || run {
                sha1.reset()
                sha1.update(bb.array(), 0, len)
                sha1.digest().contentEquals(pieceSha1[i])
            }
            if (good) {
                done.set(i)
                claimed.set(i)
                doneBytes.addAndGet(len.toLong())
            }
            val now = System.currentTimeMillis()
            if (now - lastUi > 500) {
                lastUi = now
                onProgress(Progress(doneBytes.get(), size, note = tr("Bisherigen Download prüfen … ${i * 100 / maxOf(1, count)} %", "Checking previous download … ${i * 100 / maxOf(1, count)} %")))
            }
        }
    }

    private fun loadState(): Boolean {
        if (!stateFile.exists() || !file.exists() || file.length() != size) return false
        return try {
            val b = ByteBuffer.wrap(stateFile.readBytes())
            val magic = ByteArray(4).also { b.get(it) }
            if (String(magic, Charsets.US_ASCII) != "RKDL" || b.int != 1) return false
            if (b.long != size || b.int != pieceLength || b.int != pieceCount) return false
            val bits = ByteArray(b.int).also { b.get(it) }
            val loaded = BitSet.valueOf(bits)
            synchronized(lock) {
                done.clear()
                done.or(loaded)
                claimed.clear()
                claimed.or(loaded)
            }
            var bytes = 0L
            var i = done.nextSetBit(0)
            while (i in 0 until pieceCount) {
                bytes += pieceSize(i)
                i = done.nextSetBit(i + 1)
            }
            doneBytes.set(bytes)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun saveState() {
        val bits = synchronized(lock) { done.toByteArray() }
        val b = ByteBuffer.allocate(4 + 4 + 8 + 4 + 4 + 4 + bits.size)
        b.put("RKDL".toByteArray(Charsets.US_ASCII)).putInt(1).putLong(size).putInt(pieceLength).putInt(pieceCount)
        b.putInt(bits.size).put(bits)
        val tmp = File(stateFile.path + ".tmp")
        try {
            tmp.writeBytes(b.array())
            if (!tmp.renameTo(stateFile)) {
                stateFile.delete()
                tmp.renameTo(stateFile)
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        const val USER_AGENT = "Rucksack-Android/0.4"
        const val DEFAULT_PIECE = 4 * 1024 * 1024
        private const val BATCH = 4                 // Stücke pro Anfrage (16 MB)
        private const val PROBE_BYTES = 512 * 1024L
        private const val STALL_MS = 120_000L

        /** Grösse einer Datei über eine Teilanfrage (funktioniert auch hinter Weiterleitungen). */
        fun probeSize(url: String, userAgent: String = USER_AGENT): Long {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("Range", "bytes=0-0")
            try {
                val code = c.responseCode
                val cr = c.getHeaderField("Content-Range")
                if (code == 206 && cr != null) return cr.substringAfterLast('/').trim().toLong()
                if (code == 200 && c.contentLengthLong > 0) throw IOException(tr("Server unterstützt keine Teil-Downloads", "Server does not support partial downloads"))
                throw IOException(tr("Datei nicht verfügbar (HTTP $code)", "File not available (HTTP $code)"))
            } finally {
                c.disconnect()
            }
        }
    }
}
