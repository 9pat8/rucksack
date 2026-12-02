package app.rucksack.ui

import androidx.compose.foundation.layout.size

import androidx.compose.ui.graphics.asImageBitmap

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.ComponentActivity
import android.graphics.Canvas
import app.rucksack.ai.EmergencyGuide
import app.rucksack.core.AppSettings
import app.rucksack.core.Lang
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Bildschirmfotos zum Anschauen (nur mit SHOT_DIR). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h1700dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val dir = System.getenv("SHOT_DIR")

    private fun save(name: String) {
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun handbookChapter() {
        assumeTrue(dir != null)
        val english = System.getenv("SHOT_LANG") == "en"
        Lang.select(if (english) Lang.Choice.EN else Lang.Choice.DE)
        AppSettings.select(if (System.getenv("SHOT_DARK") == "1") AppSettings.Theme.DARK else AppSettings.Theme.LIGHT)
        val file = if (english) "handbook_en.txt" else "handbuch.txt"
        val guide = EmergencyGuide.parse(File("src/main/assets/notfall/$file").readText())
        val index = System.getenv("SHOT_CHAPTER")?.toIntOrNull() ?: 0
        val c = guide[index]
        rule.setContent {
            RucksackTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize()) { GuideBody(GuideFormat.parse(c.text)) }
                }
            }
        }
        save("guide_${if (english) "en" else "de"}_$index")
    }

    @Test
    fun placeCards() {
        assumeTrue(dir != null)
        Lang.select(Lang.Choice.DE)
        AppSettings.select(if (System.getenv("SHOT_DARK") == "1") AppSettings.Theme.DARK else AppSettings.Theme.LIGHT)
        val kinds = app.rucksack.places.PlaceKind.entries
        rule.setContent {
            RucksackTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    androidx.compose.foundation.layout.Column(Modifier.padding(16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                        androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                            kinds.forEach { PlaceIcon(it, 40) }
                        }
                        PlaceCard(
                            app.rucksack.places.Place(app.rucksack.places.PlaceKind.HOSPITAL, 47.5617, 7.5833, "Universitätsspital Basel",
                                "Spitalstrasse 21, 4056 Basel\nMit Notfallstation\nÖffnungszeiten: 24/7"),
                            null, onClose = {},
                        )
                        PlaceCard(
                            app.rucksack.places.Place(app.rucksack.places.PlaceKind.HELP, 47.0, 8.0, "Notfalltreffpunkt Gemeindehaus",
                                "Schulgasse 9, 4317 Wegenstetten"),
                            null, onClose = {},
                        )
                    }
                }
            }
        }
        save("places")
    }

    @Test
    fun consentLanguages() {
        assumeTrue(dir != null)
        Lang.init(rule.activity)
        AppSettings.select(AppSettings.Theme.LIGHT)
        val codes = (System.getenv("SHOT_LANGS") ?: "ar,zh,hi,ru").split(",")
        rule.setContent {
            RucksackTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    androidx.compose.foundation.layout.Column {
                        Box(Modifier.weight(1f)) { ConsentScreen(onAccept = {}) }
                        // Inhalt der Aufklappliste (das Menü selbst ist ein eigenes Fenster)
                        androidx.compose.foundation.layout.Column(Modifier.padding(horizontal = 24.dp)) {
                            Lang.Choice.entries.forEach { c ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { androidx.compose.material3.Text(c.language?.nativeName ?: "Automatisch / Automatic") },
                                    onClick = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        for (code in codes) {
            rule.runOnIdle { Lang.select(Lang.Choice.entries.first { it.language?.code == code }) }
            save("consent_$code")
        }
        Lang.select(Lang.Choice.DE)
    }

    @Test
    fun placeIcons() {
        assumeTrue(dir != null)
        rule.setContent {
            RucksackTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    androidx.compose.foundation.layout.Row(Modifier.padding(16.dp)) {
                        app.rucksack.places.PlaceKind.entries.forEach { k ->
                            androidx.compose.foundation.Image(
                                MapLayers.icon(k, 144).asImageBitmap(), null,
                                Modifier.padding(4.dp).size(40.dp),
                            )
                        }
                    }
                }
            }
        }
        save("place_icons")
        // einzelne Kartensymbole (für die Prüfung mit MapLibre GL JS)
        for (k in app.rucksack.places.PlaceKind.entries) {
            java.io.File(dir, "icon_${k.code}.png").outputStream().use {
                MapLayers.mapIcon(k).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }
}
