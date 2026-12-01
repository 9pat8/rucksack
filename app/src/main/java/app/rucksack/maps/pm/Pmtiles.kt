package app.rucksack.maps.pm

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Lesen und Schreiben von PMTiles v3 (https://github.com/protomaps/PMTiles/blob/main/spec/v3/spec.md).
 * Reines Kotlin ohne Android, damit es auch auf dem PC getestet werden kann.
 */
object Pmtiles {
    const val HEADER_SIZE = 127
    const val ROOT_MAX = 16384 - HEADER_SIZE

    const val COMPRESSION_NONE = 1
    const val COMPRESSION_GZIP = 2

    data class Header(
        val rootOffset: Long,
        val rootLength: Long,
        val metadataOffset: Long,
        val metadataLength: Long,
        val leafOffset: Long,
        val leafLength: Long,
        val dataOffset: Long,
        val dataLength: Long,
        val addressedTiles: Long,
        val tileEntries: Long,
        val tileContents: Long,
        val clustered: Boolean,
        val internalCompression: Int,
        val tileCompression: Int,
        val tileType: Int,
        val minZoom: Int,
        val maxZoom: Int,
        val minLonE7: Int,
        val minLatE7: Int,
        val maxLonE7: Int,
        val maxLatE7: Int,
        val centerZoom: Int,
        val centerLonE7: Int,
        val centerLatE7: Int,
    )

    /** Ein Verzeichniseintrag. runLength == 0 bedeutet: Verweis auf ein Unterverzeichnis. */
    data class Entry(val tileId: Long, val offset: Long, val length: Int, val runLength: Long)

    fun readHeader(b: ByteArray): Header {
        require(b.size >= HEADER_SIZE) { "Header zu kurz" }
        require(String(b, 0, 7, Charsets.US_ASCII) == "PMTiles") { "Keine PMTiles-Datei" }
        require(b[7].toInt() == 3) { "Nur PMTiles Version 3 wird unterstützt" }
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        bb.position(8)
        return Header(
            rootOffset = bb.long, rootLength = bb.long,
            metadataOffset = bb.long, metadataLength = bb.long,
            leafOffset = bb.long, leafLength = bb.long,
            dataOffset = bb.long, dataLength = bb.long,
            addressedTiles = bb.long, tileEntries = bb.long, tileContents = bb.long,
            clustered = bb.get().toInt() == 1,
            internalCompression = bb.get().toInt(),
            tileCompression = bb.get().toInt(),
            tileType = bb.get().toInt(),
            minZoom = bb.get().toInt() and 0xff,
            maxZoom = bb.get().toInt() and 0xff,
            minLonE7 = bb.int, minLatE7 = bb.int, maxLonE7 = bb.int, maxLatE7 = bb.int,
            centerZoom = bb.get().toInt() and 0xff,
            centerLonE7 = bb.int, centerLatE7 = bb.int,
        )
    }

    fun writeHeader(h: Header): ByteArray {
        val bb = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("PMTiles".toByteArray(Charsets.US_ASCII))
        bb.put(3)
        bb.putLong(h.rootOffset); bb.putLong(h.rootLength)
        bb.putLong(h.metadataOffset); bb.putLong(h.metadataLength)
        bb.putLong(h.leafOffset); bb.putLong(h.leafLength)
        bb.putLong(h.dataOffset); bb.putLong(h.dataLength)
        bb.putLong(h.addressedTiles); bb.putLong(h.tileEntries); bb.putLong(h.tileContents)
        bb.put(if (h.clustered) 1 else 0)
        bb.put(h.internalCompression.toByte())
        bb.put(h.tileCompression.toByte())
        bb.put(h.tileType.toByte())
        bb.put(h.minZoom.toByte())
        bb.put(h.maxZoom.toByte())
        bb.putInt(h.minLonE7); bb.putInt(h.minLatE7); bb.putInt(h.maxLonE7); bb.putInt(h.maxLatE7)
        bb.put(h.centerZoom.toByte())
        bb.putInt(h.centerLonE7); bb.putInt(h.centerLatE7)
        return bb.array()
    }

    // ---------- Kompression ----------

    fun decompress(data: ByteArray, compression: Int): ByteArray = when (compression) {
        COMPRESSION_NONE, 0 -> data
        COMPRESSION_GZIP -> GZIPInputStream(ByteArrayInputStream(data)).use { it.readBytes() }
        else -> throw IllegalArgumentException("Kompression $compression wird nicht unterstützt")
    }

    fun gzip(data: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream(data.size / 2 + 64)
        GZIPOutputStream(bos).use { it.write(data) }
        return bos.toByteArray()
    }

    // ---------- Verzeichnisse ----------

    private class Reader(val b: ByteArray) {
        var pos = 0
        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                val v = b[pos++].toInt() and 0xff
                result = result or ((v and 0x7f).toLong() shl shift)
                if (v and 0x80 == 0) return result
                shift += 7
                require(shift < 64) { "Ungültiger Varint" }
            }
        }
    }

    fun decodeDirectory(raw: ByteArray): List<Entry> {
        val r = Reader(raw)
        val n = r.varint().toInt()
        val ids = LongArray(n)
        var last = 0L
        for (i in 0 until n) {
            last += r.varint()
            ids[i] = last
        }
        val runs = LongArray(n) { r.varint() }
        val lengths = IntArray(n) { r.varint().toInt() }
        val offsets = LongArray(n)
        for (i in 0 until n) {
            val v = r.varint()
            offsets[i] = if (v == 0L && i > 0) offsets[i - 1] + lengths[i - 1] else v - 1
        }
        return List(n) { Entry(ids[it], offsets[it], lengths[it], runs[it]) }
    }

    private fun ByteArrayOutputStream.varint(value: Long) {
        var v = value
        while (v >= 0x80) {
            write(((v and 0x7f) or 0x80).toInt())
            v = v ushr 7
        }
        write(v.toInt())
    }

    fun encodeDirectory(entries: List<Entry>): ByteArray {
        val out = ByteArrayOutputStream(entries.size * 4 + 16)
        out.varint(entries.size.toLong())
        var last = 0L
        for (e in entries) {
            out.varint(e.tileId - last)
            last = e.tileId
        }
        for (e in entries) out.varint(e.runLength)
        for (e in entries) out.varint(e.length.toLong())
        for (i in entries.indices) {
            val e = entries[i]
            if (i > 0 && e.offset == entries[i - 1].offset + entries[i - 1].length) out.varint(0)
            else out.varint(e.offset + 1)
        }
        return out.toByteArray()
    }

    /** Sucht den Eintrag, der die Kachel enthält (oder das passende Unterverzeichnis). */
    fun findTile(entries: List<Entry>, tileId: Long): Entry? {
        var lo = 0
        var hi = entries.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val c = entries[mid].tileId
            when {
                tileId > c -> lo = mid + 1
                tileId < c -> hi = mid - 1
                else -> return entries[mid]
            }
        }
        if (hi >= 0) {
            val e = entries[hi]
            if (e.runLength == 0L) return e
            if (tileId - e.tileId < e.runLength) return e
        }
        return null
    }

    /**
     * Baut Wurzel- und Blattverzeichnisse so, dass die Wurzel in die ersten 16 KB passt
     * (gleiches Verfahren wie go-pmtiles).
     */
    fun buildDirectories(entries: List<Entry>): Pair<ByteArray, ByteArray> {
        val rootOnly = gzip(encodeDirectory(entries))
        if (rootOnly.size <= ROOT_MAX) return rootOnly to ByteArray(0)

        var leafSize = maxOf(4096, entries.size / 3500)
        while (true) {
            val leaves = ByteArrayOutputStream()
            val rootEntries = ArrayList<Entry>()
            var i = 0
            while (i < entries.size) {
                val end = minOf(entries.size, i + leafSize)
                val leaf = gzip(encodeDirectory(entries.subList(i, end)))
                rootEntries += Entry(entries[i].tileId, leaves.size().toLong(), leaf.size, 0)
                leaves.write(leaf)
                i = end
            }
            val root = gzip(encodeDirectory(rootEntries))
            if (root.size <= ROOT_MAX) return root to leaves.toByteArray()
            leafSize = (leafSize * 1.2).toInt() + 1
        }
    }

    // ---------- Kachelnummern (Hilbert-Kurve) ----------

    /** Anzahl Kacheln aller Zoomstufen unterhalb von z, also die erste Kachelnummer von z. */
    fun zoomBase(z: Int): Long = ((1L shl (2 * z)) - 1) / 3

    /** Hilbert-Index innerhalb einer Zoomstufe. */
    fun hilbert(z: Int, xIn: Long, yIn: Long): Long {
        var x = xIn
        var y = yIn
        val n = 1L shl z
        var d = 0L
        var s = n shr 1
        while (s > 0) {
            val rx = if ((x and s) > 0) 1L else 0L
            val ry = if ((y and s) > 0) 1L else 0L
            d += s * s * ((3 * rx) xor ry)
            // Drehen
            if (ry == 0L) {
                if (rx == 1L) {
                    x = s - 1 - x
                    y = s - 1 - y
                }
                val t = x
                x = y
                y = t
            }
            s = s shr 1
        }
        return d
    }

    fun zxyToId(z: Int, x: Long, y: Long): Long = zoomBase(z) + hilbert(z, x, y)

    fun idToZxy(id: Long): Triple<Int, Long, Long> {
        var z = 0
        while (zoomBase(z + 1) <= id) z++
        var t = id - zoomBase(z)
        val n = 1L shl z
        var x = 0L
        var y = 0L
        var s = 1L
        while (s < n) {
            val rx = 1L and (t / 2)
            val ry = 1L and (t xor rx)
            if (ry == 0L) {
                if (rx == 1L) {
                    x = s - 1 - x
                    y = s - 1 - y
                }
                val tmp = x
                x = y
                y = tmp
            }
            x += s * rx
            y += s * ry
            t /= 4
            s *= 2
        }
        return Triple(z, x, y)
    }
}
