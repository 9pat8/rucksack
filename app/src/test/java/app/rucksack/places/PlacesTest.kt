package app.rucksack.places

import android.app.Application
import app.rucksack.core.Lang
import app.rucksack.maps.pm.Area
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PlacesTest {
    @Test
    fun overpassAnswerIsParsed() {
        Lang.select(Lang.Choice.DE)
        val places = mutableListOf<Place>()
        javaClass.getResourceAsStream("/overpass_ch_sample.json")!!.use { PlaceParser.parseOverpass(it) { p -> places += p } }
        val kinds = places.groupingBy { it.kind }.eachCount()
        assertTrue(kinds.getValue(PlaceKind.HOSPITAL) >= 3)
        assertEquals(3, kinds[PlaceKind.HELP])
        assertEquals(2, kinds[PlaceKind.SHELTER])
        assertTrue(kinds.getValue(PlaceKind.BUNKER) >= 3)
        // Bank ohne passendes Merkmal wird übersprungen, Wege haben einen Mittelpunkt
        assertTrue(places.all { it.lat in 45.0..48.5 && it.lon in 5.5..11.0 })
        val help = places.first { it.kind == PlaceKind.HELP && it.details.isNotEmpty() }
        assertTrue(help.details.joinToString(), help.details.any { it.contains(Regex("\\d{4}")) || it.isNotBlank() })
        // Speicherformat hin und zurück
        val set = PlaceSet("CHE", "Schweiz", 1L, places)
        val back = PlaceParser.fromJson(PlaceParser.toJson(set))
        assertEquals(places, back.places)
    }

    @Test
    fun preparedCountryFile() {
        // Datei aus tools/places/build_places.py (gzip, gleiches Format wie Overpass)
        Lang.select(Lang.Choice.DE)
        val found = LinkedHashMap<String, Place>()
        java.util.zip.GZIPInputStream(javaClass.getResourceAsStream("/places_LI.json.gz")!!).use {
            PlaceParser.parseOverpass(it) { key, p -> found[key] = p }
        }
        val kinds = found.values.groupingBy { it.kind }.eachCount()
        assertTrue(found.size.toString(), found.size > 300)
        assertTrue(kinds.toString(), kinds.getValue(PlaceKind.HOSPITAL) >= 2)
        assertTrue(kinds.toString(), kinds.getValue(PlaceKind.AED) >= 20)
        assertTrue(kinds.toString(), kinds.getValue(PlaceKind.PHARMACY) >= 5)
        // Wege und Relationen haben einen Mittelpunkt
        assertTrue(found.keys.any { it.startsWith("w") || it.startsWith("way") })
        assertTrue(found.values.all { it.lat in 46.9..47.4 && it.lon in 9.3..9.8 })
    }

    @Test
    fun kinds() {
        Lang.select(Lang.Choice.DE)
        assertEquals(PlaceKind.SHELTER, PlaceParser.kindOf(mapOf("amenity" to "shelter", "shelter_type" to "bomb_shelter")))
        assertEquals(null, PlaceParser.kindOf(mapOf("amenity" to "shelter", "shelter_type" to "picnic_shelter")))
        assertEquals(PlaceKind.SHELTER, PlaceParser.kindOf(mapOf("building" to "bunker", "bunker_type" to "nuclear")))
        assertEquals(PlaceKind.BUNKER, PlaceParser.kindOf(mapOf("military" to "bunker", "bunker_type" to "pillbox")))
        assertEquals(PlaceKind.CHEMIST, PlaceParser.kindOf(mapOf("shop" to "chemist")))
        val d = PlaceParser.details(PlaceKind.HOSPITAL, mapOf("addr:street" to "Spitalstrasse", "addr:housenumber" to "21", "addr:postcode" to "4056", "addr:city" to "Basel", "emergency" to "yes"))
        assertEquals("Spitalstrasse 21, 4056 Basel", d[0])
        assertTrue(d[1].contains("Notfall"))
    }

    @Test
    fun queryUsesBoxes() {
        val r = app.rucksack.maps.RegionDef("CHE", "CH", "Schweiz", "Europa", 0, Area.bbox(5.9, 45.8, 10.5, 47.8))
        val q = PlaceParser.query(r)
        assertTrue(q.contains("(45.8000,5.9000,47.8000,10.5000)"))
        assertTrue(q.contains("disaster_help_point") && q.contains("defibrillator") && q.contains("military"))
        assertFalse(q.contains("area["))
        // Orte knapp ausserhalb (vereinfachte Grenze) zählen noch dazu, weit weg nicht
        assertTrue(PlaceParser.inRegion(r, 46.5, 8.0))
        assertTrue(PlaceParser.inRegion(r, 47.81, 8.0))
        assertFalse(PlaceParser.inRegion(r, 48.2, 8.0))
    }

    @Test
    fun countriesAreSplit() {
        // Liechtenstein: eine einzige Abfrage
        val tiny = app.rucksack.maps.RegionDef("LIE", "LI", "Liechtenstein", "Europa", 0, Area.bbox(9.47, 47.05, 9.64, 47.27))
        assertEquals(null, PlaceParser.tiles(tiny))
        // Schweiz: 1°-Felder, nur solche, die das Land berühren
        val ch = app.rucksack.maps.RegionDef("CHE", "CH", "Schweiz", "Europa", 0, Area.bbox(5.9, 45.8, 10.5, 47.8))
        val tc = PlaceParser.tiles(ch)!!
        assertTrue(tc.size in 10..20)
        assertTrue(tc.all { it[2] - it[0] == 1.0 })
        // grob wie die USA ohne Alaska: 4°-Felder
        val big = app.rucksack.maps.RegionDef("USA", "US", "USA", "Nordamerika", 0, Area.bbox(-125.0, 25.0, -67.0, 49.0))
        val t = PlaceParser.tiles(big)!!
        assertTrue(t.all { it[2] - it[0] == 4.0 })
        assertTrue(t.size in 60..120)
        val q = PlaceParser.query(big, t[0])
        assertTrue(q.contains(String.format(java.util.Locale.ROOT, "(%.4f,", t[0][0])))
        // mittelgross wie Deutschland: 2°-Felder
        val de = app.rucksack.maps.RegionDef("DEU", "DE", "Deutschland", "Europa", 0, Area.bbox(5.9, 47.3, 15.0, 55.1))
        assertTrue(PlaceParser.tiles(de)!!.all { it[2] - it[0] == 2.0 })
    }

    @Test
    fun newKinds() {
        assertEquals(PlaceKind.DOCTOR, PlaceParser.kindOf(mapOf("amenity" to "doctors", "healthcare" to "doctor")))
        assertEquals(PlaceKind.DOCTOR, PlaceParser.kindOf(mapOf("healthcare" to "centre")))
        assertEquals(PlaceKind.AED, PlaceParser.kindOf(mapOf("emergency" to "defibrillator")))
        assertEquals(PlaceKind.RESCUE, PlaceParser.kindOf(mapOf("emergency" to "ambulance_station", "name" to "Rettungswache Laufen")))
        assertEquals(PlaceKind.RESCUE, PlaceParser.kindOf(mapOf("amenity" to "police")))
        assertEquals(PlaceKind.HOSPITAL, PlaceParser.kindOf(mapOf("healthcare" to "hospital")))
        // Hydranten und Zahnärzte bleiben weg
        assertEquals(null, PlaceParser.kindOf(mapOf("emergency" to "fire_hydrant")))
        assertEquals(null, PlaceParser.kindOf(mapOf("amenity" to "dentist", "healthcare" to "dentist")))
        val aed = PlaceParser.details(PlaceKind.AED, mapOf("emergency" to "defibrillator", "defibrillator:location" to "Eingang Gemeindehaus", "indoor" to "yes"))
        assertTrue(aed.any { it.contains("Eingang Gemeindehaus") })
        val q = PlaceParser.query(app.rucksack.maps.RegionDef("CHE", "CH", "Schweiz", "Europa", 0, Area.bbox(5.9, 45.8, 10.5, 47.8)))
        assertTrue(q.contains("defibrillator") && q.contains("doctors") && q.contains("ambulance_station"))

        // altes Speicherformat ohne Version
        val old = PlaceParser.fromJson("""{"id":"CHE","name":"Schweiz","date":1,"places":[["h",47.5,7.5,"A",""]]}""")
        assertEquals(1, old.format)
        assertEquals(PlaceParser.FORMAT, PlaceParser.fromJson(PlaceParser.toJson(old.copy(format = PlaceParser.FORMAT))).format)
        // Teilweise geladen bleibt gespeichert
        assertTrue(PlaceParser.fromJson(PlaceParser.toJson(old.copy(partial = true))).partial)
    }

    @Test
    fun geoJson() {
        val set = PlaceSet("CHE", "Schweiz", 1L, listOf(Place(PlaceKind.HOSPITAL, 47.5, 7.5, "Spital \"A\"\nB", "x")))
        val w = java.io.StringWriter()
        PlaceParser.writeGeoJson(listOf(set), w)
        val o = org.json.JSONObject(w.toString())
        val f = o.getJSONArray("features").getJSONObject(0)
        assertEquals("Spital \"A\"\nB", f.getJSONObject("properties").getString("n"))
        assertEquals("CHE:0", f.getJSONObject("properties").getString("id"))
        assertEquals(7.5, f.getJSONObject("geometry").getJSONArray("coordinates").getDouble(0), 1e-6)
    }

    @Test
    fun pointInArea() {
        val a = Area(listOf(doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, 0.0, 10.0)))
        assertTrue(a.contains(5.0, 5.0))
        assertFalse(a.contains(11.0, 5.0))
        // Loch: zweiter Umriss innen
        val holed = Area(listOf(doubleArrayOf(0.0, 0.0, 10.0, 0.0, 10.0, 10.0, 0.0, 10.0), doubleArrayOf(4.0, 4.0, 6.0, 4.0, 6.0, 6.0, 4.0, 6.0)))
        assertFalse(holed.contains(5.0, 5.0))
        assertTrue(holed.contains(2.0, 2.0))
    }
}
