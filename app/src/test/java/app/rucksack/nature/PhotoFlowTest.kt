package app.rucksack.nature

import android.app.Application
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.rucksack.ai.ImagePrep
import app.rucksack.core.Downloads
import app.rucksack.core.Storage
import app.rucksack.wiki.WikiLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files

/**
 * Der Weg eines Fotos wie auf dem Handy, mit echtem Android-Code (Robolectric):
 * Foto öffnen → drehen/verkleinern → Bitmap → Erkennung.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoFlowTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun fixture(): File {
        val f = File(ctx.cacheDir, "baerlauch_exif6.jpg")
        javaClass.getResourceAsStream("/nature/baerlauch_exif6.jpg")!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        return f
    }

    @Test
    fun preparesPhotoWithExifRotation() {
        val out = ImagePrep.prepare(ctx, Uri.fromFile(fixture()), File(ctx.filesDir, "t").apply { mkdirs() })
        assertNotNull("Foto wurde nicht geöffnet", out)
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(out!!.absolutePath, b)
        // gespeichert hochkant 720×960 mit EXIF «90° drehen» → quer, auf 896 px verkleinert
        assertEquals(896, b.outWidth)
        assertEquals(672, b.outHeight)
    }

    @Test
    fun unreadablePhotoGivesNull() {
        val bad = File(ctx.cacheDir, "kaputt.jpg").apply { writeText("kein Bild") }
        assertEquals(null, ImagePrep.prepare(ctx, Uri.fromFile(bad), ctx.filesDir))
    }

    @Test
    fun natureEngineIdentifiesGalleryPhoto() {
        val model = System.getenv("NATURE_MODEL")
        assumeTrue("NATURE_MODEL nicht gesetzt", model != null && File(model).exists())
        val target = File(Storage.modelDir(ctx), NatureEngine.MODEL_FILE)
        target.delete()
        Files.createSymbolicLink(target.toPath(), File(model!!).toPath())
        ctx.getSharedPreferences("nature", Context.MODE_PRIVATE).edit().putBoolean("verified", true).commit()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val downloads = Downloads(ctx, scope)
        val engine = NatureEngine(ctx, scope, downloads, WikiLibrary(ctx, scope))
        assertTrue(engine.installed.value)

        engine.identifyPhoto(Uri.fromFile(fixture()))
        val deadline = System.currentTimeMillis() + 120_000
        while (System.currentTimeMillis() < deadline) {
            val c = engine.current.value
            if (engine.error.value != null || (c != null && !c.busy && c.articles.isNotEmpty() || c?.ranking != null && c.error == null && !c.busy)) break
            Thread.sleep(100)
        }
        assertEquals(null, engine.error.value)
        val r = engine.current.value?.ranking
        assertNotNull("keine Bestimmung", r)
        println("Galerie-Foto -> ${r!!.top?.species?.scientific} ${r.top?.probability} (${r.verdict})")
        assertEquals("Allium ursinum", r.top?.species?.scientific)
        assertEquals("Bärlauch", r.top?.species?.german)
    }
}
