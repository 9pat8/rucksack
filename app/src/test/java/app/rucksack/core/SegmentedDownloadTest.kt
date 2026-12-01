package app.rucksack.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Echte Downloads (nur mit LIVE_TESTS=1). */
class SegmentedDownloadTest {
    private val live = System.getenv("LIVE_TESTS") == "1"
    private val dir = File(System.getProperty("java.io.tmpdir"), "rk-dl-test").apply { mkdirs() }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered(1 shl 20).use { s ->
            val b = ByteArray(1 shl 20)
            while (true) {
                val n = s.read(b)
                if (n < 0) break
                md.update(b, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun kiwix(name: String): Pair<String, Metalink> {
        val url = "https://lb.download.kiwix.org/zim/wikipedia/$name"
        val m = Metalink.fetch("$url.meta4")!!
        println("$name: ${m.size} Bytes, ${m.pieceSha1.size} Stücke à ${m.pieceLength}, Spiegel: ${m.mirrors.map { it.substringAfter("//").substringBefore('/') }}")
        return url to m
    }

    private fun dl(url: String, m: Metalink, f: File) = SegmentedDownload(m.mirrors + url, m.size, f, File(f.path + ".state"), m.pieceLength, m.pieceSha1)

    @Test
    fun metalinkParses() {
        assumeTrue(live)
        val (_, m) = kiwix("wikipedia_de_all_nopic_2026-10.zim")
        assertTrue(m.size > 18_000_000_000)
        assertEquals(4 * 1024 * 1024, m.pieceLength)
        assertEquals(((m.size + m.pieceLength - 1) / m.pieceLength).toInt(), m.pieceSha1.size)
        assertTrue(m.mirrors.size >= 3)
        assertEquals(64, m.sha256!!.length)
    }

    @Test
    fun downloadCancelResumeAndAdopt() {
        assumeTrue(live)
        val (url, m) = kiwix("wikipedia_de_computer_nopic_2026-10.zim")
        val f = File(dir, "computer.zim").apply { delete() }
        File(f.path + ".state").delete()

        // 1. Nach ~40 % abbrechen
        val cancel = AtomicBoolean(false)
        val t0 = System.currentTimeMillis()
        val complete = dl(url, m, f).run(cancel) { p -> if (p.done > m.size * 0.4) cancel.set(true) }
        assertFalse(complete)
        assertTrue(File(f.path + ".state").exists())

        // 2. Fortsetzen bis zum Ende
        var maxSpeed = 0L
        var servers = 0
        assertTrue(dl(url, m, f).run(AtomicBoolean(false)) { p ->
            maxSpeed = maxOf(maxSpeed, p.bytesPerSecond)
            servers = maxOf(servers, p.servers)
        })
        val secs = (System.currentTimeMillis() - t0) / 1000.0
        println("Fertig in %.1f s, Spitze %.1f MB/s, Server gleichzeitig: %d".format(secs, maxSpeed / 1e6, servers))
        assertEquals(m.sha256, sha256(f))
        assertFalse(File(f.path + ".state").exists())

        // 3. Halben, angeblich fertigen Download übernehmen (wie vom DownloadManager): Rest mit Nullen,
        //    ein Stück darin beschädigt -> wird erkannt und neu geladen
        val g = File(dir, "adopt.zim").apply { delete() }
        File(g.path + ".state").delete()
        f.copyTo(g)
        val keep = 60L * 1024 * 1024
        RandomAccessFile(g, "rw").use { raf ->
            raf.seek(keep)
            val zeros = ByteArray(1 shl 20)
            while (raf.filePointer < raf.length()) raf.write(zeros, 0, minOf(zeros.size.toLong(), raf.length() - raf.filePointer).toInt())
            raf.seek(5L * m.pieceLength + 1000)
            raf.write(byteArrayOf(1, 2, 3, 4))
        }
        var note: String? = null
        assertTrue(dl(url, m, g).run(AtomicBoolean(false), adoptUpTo = keep) { p -> if (p.note != null) note = p.note })
        println("Übernahme: $note")
        assertEquals(m.sha256, sha256(g))
    }

    /** Dauertempo mit einer grösseren Datei (nur mit SPEED=1). */
    @Test
    fun sustainedSpeed() {
        assumeTrue(live && System.getenv("SPEED") == "1")
        val (url, m) = kiwix("wikipedia_de_history_maxi_2026-10.zim")
        val f = File(dir, "history.zim").apply { delete() }
        File(f.path + ".state").delete()
        val t0 = System.currentTimeMillis()
        var servers = 0
        assertTrue(dl(url, m, f).run(AtomicBoolean(false)) { servers = maxOf(servers, it.servers) })
        val secs = (System.currentTimeMillis() - t0) / 1000.0
        println("%.0f MB in %.1f s = %.1f MB/s im Schnitt, bis %d Server gleichzeitig".format(m.size / 1e6, secs, m.size / 1e6 / secs, servers))
        assertEquals(m.sha256, sha256(f))
        f.delete()
    }

    @Test
    fun singleSourceWithoutChecksums() {
        assumeTrue(live)
        // Arterkennungsmodell von Hugging Face (Weiterleitung auf CDN)
        val url = "https://huggingface.co/chichama/bioclip-2-onnx-int8/resolve/aedd6fb54160bdca757abb027993744604f55323/bioclip2-image-int8.onnx"
        val size = SegmentedDownload.probeSize(url)
        assertEquals(307516256L, size)
        val f = File(dir, "model.onnx").apply { delete() }
        File(f.path + ".state").delete()
        val t0 = System.currentTimeMillis()
        var maxSpeed = 0L
        assertTrue(SegmentedDownload(listOf(url), size, f, File(f.path + ".state")).run(AtomicBoolean(false)) { maxSpeed = maxOf(maxSpeed, it.bytesPerSecond) })
        println("Modell in %.1f s, Spitze %.1f MB/s".format((System.currentTimeMillis() - t0) / 1000.0, maxSpeed / 1e6))
        assertEquals("fb59cbb9c2b6118b47d74105dad9532151945fc00d02462767c58456534f9f35", sha256(f))
    }
}
