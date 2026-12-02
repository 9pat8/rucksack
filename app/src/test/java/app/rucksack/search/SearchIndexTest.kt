package app.rucksack.search

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.rucksack.core.Lang
import app.rucksack.maps.MapFile
import app.rucksack.places.Place
import app.rucksack.places.PlaceKind
import app.rucksack.places.PlaceSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Suchindex aus einem kleinen Kartenausschnitt von Laufen BL (Protomaps, OSM-Daten ODbL) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SearchIndexTest {
    private fun index(): SearchIndex {
        org.robolectric.shadows.ShadowLog.stream = System.out
        Lang.select(Lang.Choice.DE)
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val db = File(ctx.filesDir, "search-test.db").also { it.delete() }
        val pm = File(javaClass.classLoader!!.getResource("laufen.pmtiles").toURI())
        val idx = SearchIndex(ctx, db)
        val t0 = System.currentTimeMillis()
        idx.update(listOf(MapFile("LAUFEN", "Laufen", "max", 15, pm.length(), "test", listOf(pm))))
        println("Index gebaut in ${System.currentTimeMillis() - t0} ms")
        return idx
    }

    @Test
    fun findsPlacesStreetsAddressesAndShops() {
        val idx = index()
        val lat = 47.42
        val lon = 7.50
        val town = idx.search("Laufen", lat, lon)
        println(town.take(5))
        assertEquals(SearchIndex.Type.PLACE, town.first().type)
        assertEquals("Laufen", town.first().name)

        val street = idx.search("bahnhofstr", lat, lon)
        println(street.take(5))
        val bhf = street.first { it.type == SearchIndex.Type.STREET && it.name == "Bahnhofstrasse" }
        assertEquals("Laufen", bhf.context)

        // Adresse: eine vorhandene Hausnummer der Delsbergerstrasse
        val addr = idx.search("Delsbergerstrasse 2", lat, lon)
        println(addr.take(5))
        assertEquals(SearchIndex.Type.ADDRESS, addr.first().type)
        assertEquals("Delsbergerstrasse 2", addr.first().name)
        assertTrue(SearchIndex.meters(addr.first().lat, addr.first().lon, lat, lon) < 3000)

        // mit Postleitzahl und Ort, in beliebiger Reihenfolge
        for (q in listOf("Delsbergerstrasse 2, 4242 Laufen", "4242 Laufen, Delsbergerstrasse 2", "delsbergerstr 2 laufen")) {
            val r = idx.search(q, 46.9, 7.4) // Kartenmitte weit weg (Bern)
            println("$q -> ${r.take(2)}")
            assertEquals(q, SearchIndex.Type.ADDRESS, r.first().type)
            assertEquals(q, "Delsbergerstrasse 2", r.first().name)
        }

        val shop = idx.search("coop vitality", lat, lon)
        println(shop.take(3))
        assertEquals(SearchIndex.Type.POI, shop.first().type)

        // «Apotheke» findet Apotheken aus der Karte (Art pharmacy)
        val pharm = idx.search("apotheke", lat, lon)
        println(pharm.take(5))
        assertTrue(pharm.any { it.kind == "pharmacy" })

        // Umlaute und ß egal
        assertTrue(idx.search("Bündtenweg", lat, lon).isNotEmpty())
        assertEquals(idx.search("Bundtenweg", lat, lon).firstOrNull()?.name, idx.search("Bündtenweg", lat, lon).firstOrNull()?.name)

        // Notfall-Orte aus den geladenen Ländern
        val sets = listOf(PlaceSet("CHE", "Schweiz", 1, listOf(Place(PlaceKind.AED, 47.421, 7.502, "Defi Stadthaus", ""))))
        val defi = idx.search("defi", lat, lon, sets)
        assertEquals(SearchIndex.Type.EMERGENCY, defi.first().type)
    }

    @Test
    fun removesDeletedMaps() {
        val idx = index()
        assertTrue(idx.search("Laufen", 47.42, 7.5).isNotEmpty())
        idx.update(emptyList())
        assertTrue(idx.search("Laufen", 47.42, 7.5).isEmpty())
    }

    @Test
    fun normalizes() {
        assertEquals("bahnhofstrasse 12a", SearchIndex.norm("Bahnhofstraße 12a"))
        assertEquals("cafe du lac", SearchIndex.norm("Café du Lac"))
        assertEquals("muhle", SearchIndex.norm("Mühle"))
    }
}
