package app.rucksack.maps.pm

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean

class PmtilesTest {

    private fun check(z: Int, x: Long, y: Long, id: Long) {
        assertEquals("id z=$z x=$x y=$y", id, Pmtiles.zxyToId(z, x, y))
        assertEquals(Triple(z, x, y), Pmtiles.idToZxy(id))
    }

    @Test
    fun tileIdsMatchReference() {
        check(0, 0L, 0L, 0L)
        check(1, 0L, 0L, 1L)
        check(1, 1L, 0L, 4L)
        check(3, 3L, 0L, 26L)
        check(3, 1L, 6L, 44L)
        check(8, 214L, 35L, 85262L)
        check(8, 123L, 46L, 28424L)
        check(12, 3477L, 484L, 21500534L)
        check(12, 1014L, 1828L, 8759417L)
        check(14, 2027L, 12998L, 175045158L)
        check(14, 1624L, 7244L, 154761349L)
        check(15, 3052L, 8727L, 599348026L)
        check(15, 18979L, 27468L, 970886218L)
    }

    @Test
    fun hilbertIsNested() {
        val r = Random(1)
        repeat(2000) {
            val x = r.nextInt(1 shl 15).toLong()
            val y = r.nextInt(1 shl 15).toLong()
            for (d in 1..5) {
                assertEquals(Pmtiles.hilbert(15 - d, x shr d, y shr d), Pmtiles.hilbert(15, x, y) shr (2 * d))
            }
        }
    }

    @Test
    fun directoryRoundTrip() {
        val e = listOf(
            Pmtiles.Entry(0, 0, 100, 1),
            Pmtiles.Entry(1, 100, 50, 3),
            Pmtiles.Entry(10, 500, 20, 1),
            Pmtiles.Entry(11, 0, 100, 1),
        )
        assertEquals(e, Pmtiles.decodeDirectory(Pmtiles.encodeDirectory(e)))
        assertEquals(e[1], Pmtiles.findTile(e, 2))
        assertEquals(null, Pmtiles.findTile(e, 5))
    }

    @Test
    fun coverSmallArea() {
        // Basel-Stadt, grob
        val area = Area.bbox(7.55, 47.52, 7.65, 47.60)
        val ranges = TileCover.cover(area, 0, 14)
        val n = TileCover.tileCount(ranges)
        // Bei Zoom 12 deckt das Raster ganze Zellen ab, daher grosszügig
        assertTrue("Kacheln: $n", n in 15..2000)
        // Die Kachel mit dem Basler Münster muss dabei sein
        val x = TileCover.lonToX(7.5925, 14).toLong()
        val y = TileCover.latToY(47.5565, 14).toLong()
        val id = Pmtiles.zxyToId(14, x, y)
        assertTrue(ranges.any { id >= it[0] && id < it[1] })
    }

    // ---------- Tests mit echten Daten (nur mit LIVE_TESTS=1) ----------

    private val live = System.getenv("LIVE_TESTS") == "1"
    private val url = System.getenv("PM_URL") ?: "https://build.protomaps.com/20261130.pmtiles"

    @Test
    fun livePlanSwitzerland() {
        assumeTrue(live)
        val src = HttpRangeSource(url)
        val area = Area.bbox(5.956, 45.818, 10.492, 47.808)
        for (maxZ in listOf(10, 14)) {
            val t0 = System.currentTimeMillis()
            val plan = Extractor.plan(src, area, 0, maxZ)
            val t1 = System.currentTimeMillis()
            println(
                "CH z0-$maxZ: Einträge=${plan.entries.size} Kacheln=${plan.tileCount} Daten=${plan.dataBytes / 1_000_000} MB " +
                    "Anfragen=${plan.requestCount} Übertragung=${plan.transferBytes / 1_000_000} MB " +
                    "Verzeichnisse=${plan.directoryBytes / 1000} KB Planung=${t1 - t0} ms"
            )
        }
    }

    @Test
    fun liveDownloadSmall() {
        assumeTrue(live)
        val src = HttpRangeSource(url)
        val area = Area.bbox(7.50, 47.50, 7.70, 47.62) // Basel
        val plan = Extractor.plan(src, area, 0, 15)
        val part = File("/tmp/basel.pmtiles.part")
        val prog = File("/tmp/basel.progress")
        part.delete(); prog.delete()
        val t0 = System.currentTimeMillis()
        Extractor.download(src, plan, plan.signature(url), part, prog, progress = { d, t -> })
        println("Basel z0-15: ${plan.dataBytes / 1000} KB in ${System.currentTimeMillis() - t0} ms, Anfragen=${plan.requestCount}")

        // Zurücklesen und mit der Quelle vergleichen
        PmtilesFile(part).use { f ->
            val x = TileCover.lonToX(7.5925, 15).toLong()
            val y = TileCover.latToY(47.5565, 15).toLong()
            for ((z, tx, ty) in listOf(Triple(15, x, y), Triple(14, x / 2, y / 2), Triple(10, x shr 5, y shr 5), Triple(0, 0L, 0L))) {
                val mine = f.tile(z, tx, ty)
                assertNotNull("Kachel $z/$tx/$ty fehlt", mine)
                val remote = remoteTile(src, z, tx, ty)
                assertArrayEquals("Kachel $z/$tx/$ty unterschiedlich", remote, mine)
            }
        }
        File("/tmp/basel.pmtiles").delete()
        part.renameTo(File("/tmp/basel.pmtiles"))
    }

    private fun remoteTile(src: RangeSource, z: Int, x: Long, y: Long): ByteArray? {
        val h = Extractor.readHeader(src)
        var dir = Pmtiles.decodeDirectory(Pmtiles.decompress(src.read(h.rootOffset, h.rootLength.toInt()), h.internalCompression))
        val id = Pmtiles.zxyToId(z, x, y)
        repeat(4) {
            val e = Pmtiles.findTile(dir, id) ?: return null
            if (e.runLength > 0) return src.read(h.dataOffset + e.offset, e.length)
            dir = Pmtiles.decodeDirectory(Pmtiles.decompress(src.read(h.leafOffset + e.offset, e.length), h.internalCompression))
        }
        return null
    }

    @Test
    fun liveResume() {
        assumeTrue(live)
        val src = HttpRangeSource(url)
        val area = Area.bbox(7.50, 47.50, 7.70, 47.62)
        val plan = Extractor.plan(src, area, 0, 14)
        val part = File("/tmp/resume.pmtiles.part")
        val prog = File("/tmp/resume.progress")
        part.delete(); prog.delete()
        val cancel = AtomicBoolean(false)
        var calls = 0
        try {
            Extractor.download(src, plan, plan.signature(url), part, prog, threads = 1, cancel = cancel, progress = { _, _ ->
                if (++calls == 2) cancel.set(true)
            })
        } catch (e: InterruptedException) {
            // erwartet
        }
        val doneBefore = prog.readLines().size - 1
        println("Abgebrochen nach $doneBefore von ${plan.requestCount} Teilen")
        Extractor.download(src, plan, plan.signature(url), part, prog)
        PmtilesFile(part).use { f ->
            val x = TileCover.lonToX(7.5925, 14).toLong()
            val y = TileCover.latToY(47.5565, 14).toLong()
            assertArrayEquals(remoteTile(src, 14, x, y), f.tile(14, x, y))
        }
    }

    @Test
    fun livePlanGermanyMaximum() {
        assumeTrue(live)
        val regions = app.rucksack.maps.Regions.parse(File("src/main/assets/maps/regions.json").readText())
        val de = regions.first { it.id == "DEU" }
        val rt = Runtime.getRuntime()
        System.gc()
        val before = rt.totalMemory() - rt.freeMemory()
        val t0 = System.currentTimeMillis()
        val plan = Extractor.plan(HttpRangeSource(url), de.area, 0, 15)
        val used = (rt.totalMemory() - rt.freeMemory() - before) / 1_000_000
        println(
            "DE z0-15: Einträge=${plan.entries.size} Daten=${plan.dataBytes / 1_000_000} MB Anfragen=${plan.requestCount} " +
                "Verzeichnisse=${plan.directoryBytes / 1_000_000} MB Planung=${System.currentTimeMillis() - t0} ms Speicher~${used} MB"
        )
    }
}
