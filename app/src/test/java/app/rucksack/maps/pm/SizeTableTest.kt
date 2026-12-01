package app.rucksack.maps.pm

import app.rucksack.maps.Detail
import app.rucksack.maps.Regions
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Berechnet die Grössentabelle für alle Länder (nur mit SIZES=1).
 * Die Blattverzeichnisse werden dafür einmal komplett in Blöcken zwischengespeichert.
 */
class SizeTableTest {

    private class BlockCache(private val src: RangeSource, private val dir: File, private val end: Long) : RangeSource {
        private val block = 8L * 1024 * 1024
        private val mem = ConcurrentHashMap<Long, ByteArray>()

        private fun block(i: Long): ByteArray = mem.getOrPut(i) {
            val f = File(dir, "b$i")
            if (f.exists()) f.readBytes() else src.read(i * block, minOf(block, end - i * block).toInt()).also { f.writeBytes(it) }
        }

        override fun read(offset: Long, length: Int): ByteArray {
            val out = ByteArray(length)
            var pos = 0
            while (pos < length) {
                val o = offset + pos
                val bi = o / block
                val b = block(bi)
                val inBlock = (o - bi * block).toInt()
                val n = minOf(length - pos, b.size - inBlock)
                System.arraycopy(b, inBlock, out, pos, n)
                pos += n
            }
            return out
        }
    }

    /** Liest nur Kopf, Wurzel, Metadaten und Blätter aus dem Cache, alles andere direkt. */
    private class DirOnly(private val http: RangeSource, private val cache: RangeSource, private val h: Pmtiles.Header) : RangeSource {
        override fun read(offset: Long, length: Int): ByteArray =
            if (offset >= h.leafOffset && offset < h.leafOffset + h.leafLength) cache.read(offset, length)
            else http.read(offset, length)
    }

    @Test
    fun computeSizes() {
        assumeTrue(System.getenv("SIZES") == "1")
        val url = System.getenv("PM_URL") ?: "https://build.protomaps.com/20261130.pmtiles"
        val http = HttpRangeSource(url)
        val h = Extractor.readHeader(http)
        val cacheDir = File("/tmp/pmcache").apply { mkdirs() }
        val src = DirOnly(http, BlockCache(http, cacheDir, h.leafOffset + h.leafLength), h)

        val regions = Regions.parse(File("src/main/assets/maps/regions.json").readText())
        val partial = File("/tmp/sizes_partial.json")
        val sizes = if (partial.exists()) JSONObject(partial.readText()) else JSONObject()
        var maxEntries = 0
        var maxName = ""
        val t0 = System.currentTimeMillis()
        for (r in regions) {
            if (sizes.has(r.id)) continue
            val arr = JSONArray()
            for (d in Detail.entries) {
                val plan = Extractor.plan(src, r.area, 0, d.maxZoom, header = h)
                arr.put(((plan.dataBytes + plan.directoryBytes / 4) / 1_000_000L).toInt().coerceAtLeast(1))
                if (plan.entries.size > maxEntries) { maxEntries = plan.entries.size; maxName = "${r.name} ${d.name}" }
            }
            sizes.put(r.id, arr)
            partial.writeText(sizes.toString())
            println("${r.name}: $arr")
        }
        val world = JSONObject()
        for (z in 5..8) {
            val plan = Extractor.plan(src, Area.WORLD, 0, z, header = h)
            world.put(z.toString(), (plan.dataBytes / 1_000_000L).toInt())
            println("Welt z0-$z: ${plan.dataBytes / 1_000_000} MB, Einträge ${plan.entries.size}")
        }
        val out = JSONObject().put("build", url.substringAfterLast('/')).put("sizes", sizes).put("world", world)
        File("src/main/assets/maps/sizes.json").writeText(out.toString())
        println("Meiste Einträge: $maxEntries ($maxName), Dauer ${(System.currentTimeMillis() - t0) / 1000} s")
    }
}
