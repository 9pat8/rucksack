package app.rucksack.maps.pm

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** Liest Kacheln aus einer lokalen PMTiles-Datei. Thread-sicher. */
class PmtilesFile(val file: File) : AutoCloseable {
    private val raf = RandomAccessFile(file, "r")
    private val channel: FileChannel = raf.channel
    val header: Pmtiles.Header
    private val root: List<Pmtiles.Entry>
    private val leafCache = object : LinkedHashMap<Long, List<Pmtiles.Entry>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<Pmtiles.Entry>>?) = size > 64
    }

    init {
        header = Pmtiles.readHeader(read(0, Pmtiles.HEADER_SIZE))
        root = Pmtiles.decodeDirectory(
            Pmtiles.decompress(read(header.rootOffset, header.rootLength.toInt()), header.internalCompression)
        )
    }

    val west get() = header.minLonE7 / 1e7
    val south get() = header.minLatE7 / 1e7
    val east get() = header.maxLonE7 / 1e7
    val north get() = header.maxLatE7 / 1e7

    private fun read(offset: Long, length: Int): ByteArray {
        val buf = ByteBuffer.allocate(length)
        var pos = offset
        while (buf.hasRemaining()) {
            val n = channel.read(buf, pos)
            if (n < 0) break
            pos += n
        }
        return buf.array()
    }

    private fun leaf(offset: Long, length: Int): List<Pmtiles.Entry> {
        synchronized(leafCache) { leafCache[offset]?.let { return it } }
        val d = Pmtiles.decodeDirectory(Pmtiles.decompress(read(header.leafOffset + offset, length), header.internalCompression))
        synchronized(leafCache) { leafCache[offset] = d }
        return d
    }

    /** Liefert die (meist gzip-komprimierten) Rohdaten einer Kachel oder null. */
    fun tile(z: Int, x: Long, y: Long): ByteArray? {
        if (z < header.minZoom || z > header.maxZoom) return null
        val id = Pmtiles.zxyToId(z, x, y)
        var dir = root
        for (depth in 0..3) {
            val e = Pmtiles.findTile(dir, id) ?: return null
            if (e.runLength > 0) return read(header.dataOffset + e.offset, e.length)
            dir = leaf(e.offset, e.length)
        }
        return null
    }

    /**
     * Alle Kacheln einer Zoomstufe der Reihe nach (für den Suchindex). Wiederholte Kacheln (z.B. Meer) werden
     * übersprungen, sie enthalten keine Namen.
     */
    fun forEachTile(z: Int, action: (x: Long, y: Long, data: ByteArray) -> Unit) = walkTiles(z, action)

    /** Anzahl Kacheln einer Zoomstufe (ohne Wiederholungen), für die Fortschrittsanzeige */
    fun tileCount(z: Int): Int {
        var n = 0
        walkTiles(z, null) { _, _, _ -> n++ }
        return n
    }

    private fun walkTiles(z: Int, action: ((x: Long, y: Long, data: ByteArray) -> Unit)?, count: ((Long, Long, ByteArray) -> Unit)? = null) {
        if (z < header.minZoom || z > header.maxZoom) return
        val from = Pmtiles.zoomBase(z)
        val to = Pmtiles.zoomBase(z + 1)
        fun walk(dir: List<Pmtiles.Entry>, depth: Int) {
            for ((i, e) in dir.withIndex()) {
                val end = if (i + 1 < dir.size) dir[i + 1].tileId else Long.MAX_VALUE
                if (end <= from || e.tileId >= to) continue
                if (e.runLength == 0L) {
                    if (depth < 4) walk(leaf(e.offset, e.length), depth + 1)
                } else if (e.runLength == 1L && e.tileId in from until to) {
                    if (action == null) {
                        count?.invoke(0, 0, EMPTY)
                    } else {
                        val (_, x, y) = Pmtiles.idToZxy(e.tileId)
                        action(x, y, Pmtiles.decompress(read(header.dataOffset + e.offset, e.length), header.tileCompression))
                    }
                }
            }
        }
        walk(root, 0)
    }

    private companion object {
        val EMPTY = ByteArray(0)
    }

    override fun close() {
        try {
            channel.close()
            raf.close()
        } catch (_: Exception) {
        }
    }
}
