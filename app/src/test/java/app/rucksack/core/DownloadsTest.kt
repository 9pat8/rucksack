package app.rucksack.core

import android.app.Application
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Collections

/** Download-Ablauf der App mit echtem Android-Code (Robolectric) und echten Servern (LIVE_TESTS=1). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DownloadsTest {
    private val live = System.getenv("LIVE_TESTS") == "1"
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val name = "wikipedia_de_climate-change_nopic_2026-10.zim"
    private val url = "https://lb.download.kiwix.org/zim/wikipedia/$name"

    @Before
    fun space() {
        Lang.select(Lang.Choice.DE)
        ShadowStatFs.registerStats(Storage.zimDir(ctx), 10_000_000, 10_000_000, 10_000_000)
        ShadowStatFs.registerStats(Storage.modelDir(ctx), 10_000_000, 10_000_000, 10_000_000)
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(f.readBytes())
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    @Test
    fun downloadRunsAndFinishes() {
        assumeTrue(live)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val d = Downloads(ctx, scope)
        val finished = Collections.synchronizedList(mutableListOf<DownloadInfo>())
        scope.launch { d.finished.collect { finished += it } }

        val id = d.start(url, DownloadKind.ZIM, name, "Klimawandel")
        assertTrue(id < 0)
        assertTrue(d.isDownloading(name))
        assertEquals("Wartet …", d.active.value.single().statusText())

        val texts = mutableListOf<String>()
        d.run(d.nextJob()!!) { j -> texts += "${j.done}/${j.total} ${j.speed}" }
        val f = File(Storage.zimDir(ctx), name)
        assertTrue(f.exists())
        assertFalse(File(Storage.zimDir(ctx), "$name.dl").exists())
        assertEquals(Metalink.fetch("$url.meta4")!!.sha256, sha256(f))
        Thread.sleep(300)
        assertEquals(name, finished.single().fileName)
        assertTrue(d.active.value.isEmpty())
        println("Fortschritt: ${texts.takeLast(3)}")
        f.delete()
    }

    @Test
    fun takesOverOldDownloadManagerDownload() {
        assumeTrue(live)
        val meta = Metalink.fetch("$url.meta4")!!
        // Fertige Datei als Vorlage
        val full = File(ctx.cacheDir, "full.zim")
        assertTrue(SegmentedDownload(meta.mirrors + url, meta.size, full, File(ctx.cacheDir, "full.state"), meta.pieceLength, meta.pieceSha1)
            .run(java.util.concurrent.atomic.AtomicBoolean(false)))

        // So sieht ein halb fertiger Download des Android-DownloadManagers aus: volle Grösse, Rest Nullen
        val soFar = 12L * 1024 * 1024
        val part = File(Storage.zimDir(ctx), "$name.part")
        full.copyTo(part, overwrite = true)
        RandomAccessFile(part, "rw").use { raf ->
            raf.seek(soFar)
            raf.write(ByteArray((meta.size - soFar).toInt()))
        }
        val dm = ctx.getSystemService(DownloadManager::class.java)
        val dmId = dm.enqueue(DownloadManager.Request(Uri.parse(url)))
        val req = shadowOf(dm).getRequest(dmId)
        shadowOf(req).setStatus(DownloadManager.STATUS_RUNNING)
        shadowOf(req).setBytesSoFar(soFar)
        shadowOf(req).setTotalSize(meta.size)
        ctx.getSharedPreferences("downloads", Context.MODE_PRIVATE).edit().putString(dmId.toString(), "ZIM|$name|Klimawandel").commit()

        val d = Downloads(ctx, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        d.resume()
        assertEquals(0, shadowOf(dm).requestCount)          // alter Download entfernt
        assertFalse(part.exists())                            // Datei übernommen, nicht gelöscht
        val job = d.nextJob()!!
        assertEquals(soFar, job.adoptUpTo)

        val notes = mutableListOf<String>()
        d.run(job) { j -> j.note?.let { notes += it } }
        val f = File(Storage.zimDir(ctx), name)
        assertEquals(meta.sha256, sha256(f))
        println("Übernahme: ${notes.distinct()}")
        f.delete()
    }
}
