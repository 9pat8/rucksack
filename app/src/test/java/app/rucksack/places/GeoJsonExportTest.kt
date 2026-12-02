package app.rucksack.places

import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Hilfstest: Overpass-Antwort (PLACES_IN) → GeoJSON wie in der App (PLACES_OUT), z.B. zum Prüfen mit MapLibre GL JS */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class GeoJsonExportTest {
    @Test
    fun export() {
        val inp = System.getenv("PLACES_IN")
        val out = System.getenv("PLACES_OUT")
        assumeTrue(inp != null && out != null)
        val found = LinkedHashMap<String, Place>()
        File(inp!!).inputStream().use { PlaceParser.parseOverpass(it) { k, p -> found[k] = p } }
        val set = PlaceSet("CHE", "Schweiz", 1L, found.values.toList())
        File(out!!).bufferedWriter().use { PlaceParser.writeGeoJson(listOf(set), it) }
        println("Orte: " + found.size + " " + found.values.groupingBy { it.kind }.eachCount())
    }
}
