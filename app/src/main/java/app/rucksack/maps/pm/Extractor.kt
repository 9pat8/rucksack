package app.rucksack.maps.pm

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Liest Byte-Bereiche einer entfernten (oder lokalen) Datei. */
interface RangeSource {
    fun read(offset: Long, length: Int): ByteArray
}

class HttpRangeSource(private val url: String, private val userAgent: String = "Rucksack-Android/0.2") : RangeSource {
    override fun read(offset: Long, length: Int): ByteArray {
        val buf = ByteArray(length)
        var pos = 0
        var failures = 0
        var lastError: Exception? = null
        // Bricht die Verbindung ab, wird nur der fehlende Rest neu angefragt
        while (pos < length) {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 20_000
                conn.readTimeout = 60_000
                conn.setRequestProperty("User-Agent", userAgent)
                conn.setRequestProperty("Range", "bytes=${offset + pos}-${offset + length - 1}")
                try {
                    val code = conn.responseCode
                    if (code == 404) throw SourceGoneException("Kartenquelle nicht mehr verfügbar")
                    if (code != 206) throw IOException("Server antwortet mit $code")
                    conn.inputStream.use { input ->
                        while (pos < length) {
                            val n = input.read(buf, pos, length - pos)
                            if (n < 0) throw IOException("Verbindung vorzeitig beendet")
                            pos += n
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (e: SourceGoneException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (++failures > 8) throw IOException("Download fehlgeschlagen: ${e.message}", e)
                Thread.sleep(minOf(30_000L, 1000L * failures * failures))
            }
        }
        return buf
    }
}

class SourceGoneException(msg: String) : IOException(msg)

/** Wachsende Arrays für viele Einträge, ohne Millionen kleiner Objekte. */
class EntryArrays(initial: Int = 1024) {
    var ids = LongArray(initial); private set
    var runs = IntArray(initial); private set
    var offs = LongArray(initial); private set
    var lens = IntArray(initial); private set
    var size = 0; private set

    fun add(id: Long, run: Int, off: Long, len: Int) {
        if (size == ids.size) {
            val n = ids.size * 2
            ids = ids.copyOf(n); runs = runs.copyOf(n); offs = offs.copyOf(n); lens = lens.copyOf(n)
        }
        ids[size] = id; runs[size] = run; offs[size] = off; lens[size] = len
        size++
    }

    fun setOffset(i: Int, off: Long) {
        offs[i] = off
    }

    /** Verzeichnis für die Einträge [from, to) als PMTiles-Bytes (unkomprimiert). */
    fun encode(from: Int, to: Int): ByteArray {
        val out = ByteArrayOutputStream((to - from) * 4 + 16)
        fun v(value: Long) {
            var x = value
            while (x >= 0x80) {
                out.write(((x and 0x7f) or 0x80).toInt()); x = x ushr 7
            }
            out.write(x.toInt())
        }
        v((to - from).toLong())
        var last = 0L
        for (i in from until to) { v(ids[i] - last); last = ids[i] }
        for (i in from until to) v(runs[i].toLong())
        for (i in from until to) v(lens[i].toLong())
        for (i in from until to) {
            if (i > from && offs[i] == offs[i - 1] + lens[i - 1]) v(0) else v(offs[i] + 1)
        }
        return out.toByteArray()
    }
}

/** Ergebnis der Planung: was heruntergeladen werden muss und wohin es in der neuen Datei kommt. */
class ExtractPlan(
    val source: Pmtiles.Header,
    val entries: EntryArrays,          // Kacheleinträge mit neuen Offsets (sortiert)
    val blobSrc: LongArray,            // eindeutige Kacheldaten: Position in der Quelle
    val blobLen: IntArray,
    val blobNew: LongArray,            // Position in den neuen Kacheldaten
    val groupStart: IntArray,          // zusammengefasste Downloads: erster Blob
    val groupEnd: IntArray,            // letzter Blob (exklusiv)
    val metadata: ByteArray,
    val minZoom: Int,
    val maxZoom: Int,
    val bounds: DoubleArray,           // west, south, east, north
    val directoryBytes: Long,          // heruntergeladene Verzeichnisdaten
) {
    val dataBytes: Long = if (blobLen.isEmpty()) 0 else blobNew.last() + blobLen.last()
    val tileCount: Long get() = (0 until entries.size).sumOf { entries.runs[it].toLong() }
    val requestCount: Int get() = groupStart.size

    /** Bytes, die tatsächlich übertragen werden (inkl. kleiner Lücken zwischen Kacheln). */
    val transferBytes: Long
        get() {
            var t = 0L
            for (g in groupStart.indices) {
                val a = groupStart[g]; val b = groupEnd[g] - 1
                t += blobSrc[b] + blobLen[b] - blobSrc[a]
            }
            return t
        }

    fun signature(sourceKey: String): String =
        "$sourceKey|$minZoom|$maxZoom|${entries.size}|${blobSrc.size}|$dataBytes|${groupStart.size}"
}

object Extractor {
    private const val GAP = 128 * 1024          // Lücken bis 128 KB mitladen statt neue Anfrage
    private const val MAX_REQUEST = 8 * 1024 * 1024
    private const val MAX_LEAF_REQUEST = 16 * 1024 * 1024

    fun readHeader(src: RangeSource): Pmtiles.Header = Pmtiles.readHeader(src.read(0, Pmtiles.HEADER_SIZE))

    fun plan(
        src: RangeSource,
        area: Area,
        minZoom: Int,
        maxZoom: Int,
        threads: Int = 6,
        cancel: AtomicBoolean = AtomicBoolean(false),
        header: Pmtiles.Header = readHeader(src),
    ): ExtractPlan {
        val maxZ = minOf(maxZoom, header.maxZoom)
        return planRanges(
            src, TileCover.cover(area, minZoom, maxZ), minZoom, maxZ,
            doubleArrayOf(area.minLon, area.minLat, area.maxLon, area.maxLat), threads, cancel, header,
        )
    }

    /** Plant den Download für vorberechnete Kachelbereiche. */
    fun planRanges(
        src: RangeSource,
        ranges: List<LongArray>,
        minZoom: Int,
        maxZoom: Int,
        bounds: DoubleArray,
        threads: Int = 6,
        cancel: AtomicBoolean = AtomicBoolean(false),
        header: Pmtiles.Header = readHeader(src),
    ): ExtractPlan {
        val h = header
        val maxZ = minOf(maxZoom, h.maxZoom)
        val rStart = LongArray(ranges.size) { ranges[it][0] }
        val rEnd = LongArray(ranges.size) { ranges[it][1] }
        var dirBytes = h.rootLength

        fun overlaps(a: Long, b: Long): Boolean {
            // gibt es einen Bereich mit start < b und end > a ?
            var lo = 0; var hi = rStart.size - 1; var idx = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (rStart[mid] < b) { idx = mid; lo = mid + 1 } else hi = mid - 1
            }
            return idx >= 0 && rEnd[idx] > a
        }

        val out = EntryArrays(1 shl 14)
        fun emit(e: Pmtiles.Entry) {
            val a = e.tileId
            val b = e.tileId + e.runLength
            // erster Bereich mit end > a
            var lo = 0; var hi = rStart.size - 1; var first = rStart.size
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (rEnd[mid] > a) { first = mid; hi = mid - 1 } else lo = mid + 1
            }
            var i = first
            while (i < rStart.size && rStart[i] < b) {
                val s = maxOf(a, rStart[i]); val t = minOf(b, rEnd[i])
                if (t > s) out.add(s, (t - s).toInt(), e.offset, e.length)
                i++
            }
        }

        val root = Pmtiles.decodeDirectory(Pmtiles.decompress(src.read(h.rootOffset, h.rootLength.toInt()), h.internalCompression))

        // Benötigte Blattverzeichnisse bestimmen (in Reihenfolge der Kachelnummern)
        data class Leaf(val index: Int, val offset: Long, val length: Int)
        val needed = ArrayList<Leaf>()
        for (i in root.indices) {
            val e = root[i]
            if (e.runLength != 0L) continue
            val end = if (i + 1 < root.size) root[i + 1].tileId else Long.MAX_VALUE
            if (overlaps(e.tileId, end)) needed += Leaf(i, h.leafOffset + e.offset, e.length)
        }

        // Einträge der Reihe nach durchgehen (dadurch bleiben sie sortiert)
        fun walk(entries: List<Pmtiles.Entry>, spanEnd: Long, depth: Int) {
            for (i in entries.indices) {
                if (cancel.get()) throw InterruptedException()
                val e = entries[i]
                if (e.runLength > 0) {
                    emit(e)
                } else {
                    val end = if (i + 1 < entries.size) entries[i + 1].tileId else spanEnd
                    if (!overlaps(e.tileId, end)) continue
                    require(depth < 4) { "Verzeichnis zu tief verschachtelt" }
                    val raw = src.read(h.leafOffset + e.offset, e.length)
                    dirBytes += e.length
                    walk(Pmtiles.decodeDirectory(Pmtiles.decompress(raw, h.internalCompression)), end, depth + 1)
                }
            }
        }

        val leafData = HashMap<Int, ByteArray>()
        val pool = Executors.newFixedThreadPool(threads)
        try {
            // Blätter fensterweise parallel laden (benachbarte zusammengefasst), dann der Reihe nach verarbeiten.
            // So bleibt der Speicherbedarf auch bei grossen Ländern begrenzt.
            var w = 0
            var rootPos = 0
            while (w <= needed.size) {
                val window = needed.subList(w, minOf(needed.size, w + 48))
                val batches = ArrayList<List<Leaf>>()
                var cur = ArrayList<Leaf>()
                for (l in window) {
                    if (cur.isNotEmpty()) {
                        val last = cur.last()
                        if (l.offset - (last.offset + last.length) > GAP || l.offset + l.length - cur.first().offset > MAX_LEAF_REQUEST) {
                            batches += cur; cur = ArrayList()
                        }
                    }
                    cur += l
                }
                if (cur.isNotEmpty()) batches += cur
                val futures = batches.map { batch ->
                    pool.submit<Unit> {
                        if (cancel.get()) throw InterruptedException()
                        val s0 = batch.first().offset
                        val len = (batch.last().offset + batch.last().length - s0).toInt()
                        val bytes = src.read(s0, len)
                        val parts = batch.map { l -> l.index to bytes.copyOfRange((l.offset - s0).toInt(), (l.offset - s0).toInt() + l.length) }
                        synchronized(leafData) { parts.forEach { (k, v) -> leafData[k] = v } }
                    }
                }
                for (f in futures) {
                    try {
                        f.get()
                    } catch (e: java.util.concurrent.ExecutionException) {
                        throw (e.cause ?: e)
                    }
                }
                dirBytes += window.sumOf { it.length.toLong() }

                // Wurzeleinträge bis einschliesslich des letzten Blatts dieses Fensters verarbeiten
                val upTo = if (w + 48 >= needed.size) root.size else window.last().index + 1
                while (rootPos < upTo) {
                    val i = rootPos++
                    val e = root[i]
                    if (e.runLength > 0) {
                        emit(e)
                    } else {
                        val data = synchronized(leafData) { leafData.remove(i) } ?: continue
                        val end = if (i + 1 < root.size) root[i + 1].tileId else Long.MAX_VALUE
                        walk(Pmtiles.decodeDirectory(Pmtiles.decompress(data, h.internalCompression)), end, 1)
                    }
                }
                if (w + 48 >= needed.size) break
                w += 48
            }
        } finally {
            pool.shutdown()
        }

        // Gleiche Kacheln (z.B. Meer) nur einmal speichern
        val srcSorted = out.offs.copyOf(out.size)
        srcSorted.sort()
        var unique = 0
        for (i in srcSorted.indices) {
            if (i == 0 || srcSorted[i] != srcSorted[i - 1]) srcSorted[unique++] = srcSorted[i]
        }
        val blobSrc = srcSorted.copyOf(unique)
        val blobLen = IntArray(unique)
        for (i in 0 until out.size) {
            val b = java.util.Arrays.binarySearch(blobSrc, out.offs[i])
            blobLen[b] = out.lens[i]
        }
        val blobNew = LongArray(unique)
        var pos = 0L
        for (i in 0 until unique) { blobNew[i] = pos; pos += blobLen[i] }
        for (i in 0 until out.size) {
            out.setOffset(i, blobNew[java.util.Arrays.binarySearch(blobSrc, out.offs[i])])
        }

        // Downloads zusammenfassen
        val gs = ArrayList<Int>(); val ge = ArrayList<Int>()
        var g = 0
        while (g < unique) {
            var e = g + 1
            val start = blobSrc[g]
            while (e < unique &&
                blobSrc[e] - (blobSrc[e - 1] + blobLen[e - 1]) <= GAP &&
                blobSrc[e] + blobLen[e] - start <= MAX_REQUEST
            ) e++
            gs += g; ge += e
            g = e
        }

        val meta = src.read(h.metadataOffset, h.metadataLength.toInt())
        return ExtractPlan(
            source = h,
            entries = out,
            blobSrc = blobSrc, blobLen = blobLen, blobNew = blobNew,
            groupStart = gs.toIntArray(), groupEnd = ge.toIntArray(),
            metadata = meta,
            minZoom = minZoom, maxZoom = maxZ,
            bounds = bounds,
            directoryBytes = dirBytes,
        )
    }

    /** Verzeichnisse der neuen Datei (Wurzel, Blätter). */
    private fun directories(e: EntryArrays): Pair<ByteArray, ByteArray> {
        val rootOnly = Pmtiles.gzip(e.encode(0, e.size))
        if (rootOnly.size <= Pmtiles.ROOT_MAX) return rootOnly to ByteArray(0)
        var leafSize = maxOf(4096, e.size / 3000)
        while (true) {
            val leaves = ByteArrayOutputStream()
            val rootE = EntryArrays()
            var i = 0
            while (i < e.size) {
                val end = minOf(e.size, i + leafSize)
                val leaf = Pmtiles.gzip(e.encode(i, end))
                rootE.add(e.ids[i], 0, leaves.size().toLong(), leaf.size)
                leaves.write(leaf)
                i = end
            }
            val root = Pmtiles.gzip(rootE.encode(0, rootE.size))
            if (root.size <= Pmtiles.ROOT_MAX) return root to leaves.toByteArray()
            leafSize = (leafSize * 1.2).toInt() + 1
        }
    }

    fun interface Progress {
        fun update(doneBytes: Long, totalBytes: Long)
    }

    /**
     * Lädt die Kacheldaten und schreibt eine fertige PMTiles-Datei nach [part].
     * Bereits erledigte Teile (aus [progressFile]) werden übersprungen, so lässt sich ein
     * abgebrochener Download fortsetzen.
     */
    fun download(
        src: RangeSource,
        plan: ExtractPlan,
        signature: String,
        part: File,
        progressFile: File,
        threads: Int = 6,
        cancel: AtomicBoolean = AtomicBoolean(false),
        progress: Progress = Progress { _, _ -> },
    ) {
        val (root, leaves) = directories(plan.entries)
        val meta = plan.metadata
        val rootOff = Pmtiles.HEADER_SIZE.toLong()
        val metaOff = rootOff + root.size
        val leafOff = metaOff + meta.size
        val dataOff = leafOff + leaves.size
        val b = plan.bounds
        val header = plan.source.copy(
            rootOffset = rootOff, rootLength = root.size.toLong(),
            metadataOffset = metaOff, metadataLength = meta.size.toLong(),
            leafOffset = leafOff, leafLength = leaves.size.toLong(),
            dataOffset = dataOff, dataLength = plan.dataBytes,
            addressedTiles = plan.tileCount,
            tileEntries = plan.entries.size.toLong(),
            tileContents = plan.blobSrc.size.toLong(),
            clustered = true,
            minZoom = plan.minZoom, maxZoom = plan.maxZoom,
            minLonE7 = (b[0] * 1e7).toInt(), minLatE7 = (b[1] * 1e7).toInt(),
            maxLonE7 = (b[2] * 1e7).toInt(), maxLatE7 = (b[3] * 1e7).toInt(),
            centerZoom = minOf(plan.maxZoom, 8),
            centerLonE7 = (((b[0] + b[2]) / 2) * 1e7).toInt(),
            centerLatE7 = (((b[1] + b[3]) / 2) * 1e7).toInt(),
        )

        // Fortschritt laden, falls derselbe Plan schon angefangen wurde
        val done = java.util.BitSet(plan.groupStart.size)
        if (part.exists() && progressFile.exists()) {
            val lines = progressFile.readLines()
            if (lines.firstOrNull() == signature) {
                lines.drop(1).forEach { l -> l.toIntOrNull()?.let { if (it in 0 until plan.groupStart.size) done.set(it) } }
            } else {
                part.delete()
            }
        } else {
            part.delete()
        }
        if (!progressFile.exists() || progressFile.readLines().firstOrNull() != signature) {
            progressFile.writeText(signature + "\n")
        }

        val total = plan.dataBytes
        val doneBytes = AtomicLong(0)
        for (gi in 0 until plan.groupStart.size) if (done[gi]) doneBytes.addAndGet(groupBytes(plan, gi))

        RandomAccessFile(part, "rw").use { raf ->
            val ch = raf.channel
            ch.write(ByteBuffer.wrap(Pmtiles.writeHeader(header)), 0)
            ch.write(ByteBuffer.wrap(root), rootOff)
            ch.write(ByteBuffer.wrap(meta), metaOff)
            ch.write(ByteBuffer.wrap(leaves), leafOff)
            if (raf.length() < dataOff + total) raf.setLength(dataOff + total)
            progress.update(doneBytes.get(), total)

            val pool = Executors.newFixedThreadPool(threads)
            val logLock = Any()
            try {
                val futures = ArrayList<Future<*>>()
                for (gi in 0 until plan.groupStart.size) {
                    if (done[gi]) continue
                    futures += pool.submit {
                        if (cancel.get()) return@submit
                        val a = plan.groupStart[gi]; val z = plan.groupEnd[gi]
                        val start = plan.blobSrc[a]
                        val len = (plan.blobSrc[z - 1] + plan.blobLen[z - 1] - start).toInt()
                        val bytes = src.read(plan.source.dataOffset + start, len)
                        for (k in a until z) {
                            val rel = (plan.blobSrc[k] - start).toInt()
                            ch.write(ByteBuffer.wrap(bytes, rel, plan.blobLen[k]), dataOff + plan.blobNew[k])
                        }
                        synchronized(logLock) { progressFile.appendText("$gi\n") }
                        progress.update(doneBytes.addAndGet(groupBytes(plan, gi)), total)
                    }
                }
                for (f in futures) {
                    try {
                        f.get()
                    } catch (e: java.util.concurrent.ExecutionException) {
                        cancel.set(true)
                        throw (e.cause ?: e)
                    }
                }
            } finally {
                pool.shutdownNow()
            }
            ch.force(false)
        }
        if (cancel.get()) throw InterruptedException("Abgebrochen")
    }

    private fun groupBytes(plan: ExtractPlan, gi: Int): Long {
        var s = 0L
        for (k in plan.groupStart[gi] until plan.groupEnd[gi]) s += plan.blobLen[k]
        return s
    }
}
