package app.rucksack.maps

import app.rucksack.core.tr

import app.rucksack.maps.pm.Area
import org.json.JSONArray
import org.json.JSONObject

/** Ein Land bzw. Gebiet aus der mitgelieferten Liste (Umrisse von Natural Earth, gemeinfrei). */
data class RegionDef(
    val id: String,
    val iso: String,
    val name: String,
    val continent: String,
    val population: Long,
    val area: Area,
) {
    /** Ungefährer Abstand in Grad von einem Punkt (0 = im Land) */
    fun distanceTo(lat: Double, lon: Double): Double {
        if (area.contains(lon, lat)) return 0.0
        val dx = maxOf(area.minLon - lon, 0.0, lon - area.maxLon)
        val dy = maxOf(area.minLat - lat, 0.0, lat - area.maxLat)
        return Math.sqrt(dx * dx + dy * dy) + 0.001
    }

    /** Name in der gewählten Sprache (Ländernamen der anderen Sprachen liefert Android selbst, über den ISO-Code). */
    val displayName: String
        get() {
            val lang = app.rucksack.core.Lang.code
            if (lang == "de" || iso.length != 2) return name
            val n = java.util.Locale("", iso).getDisplayCountry(java.util.Locale(lang))
            return if (n.isBlank() || n.equals(iso, ignoreCase = true)) name else n
        }
}

/** Detailstufen der Offline-Karten. */
enum class Detail(val maxZoom: Int, private val de: Pair<String, String>, private val en: Pair<String, String>) {
    OVERVIEW(10, "Übersicht" to "Orte, Haupt- und Nebenstrassen, Seen und Wälder",
        "Overview" to "Places, main and minor roads, lakes and forests"),
    DETAILED(14, "Detailliert" to "Alle Strassen und Wege, wichtige Gebäude und Orte",
        "Detailed" to "All roads and paths, important buildings and places"),
    MAXIMUM(15, "Maximal" to "Zusätzlich jedes Gebäude und alle Geschäfte, Restaurants usw.",
        "Maximum" to "Also every building and all shops, restaurants etc."),
    ;

    val label: String get() = tr(de.first, en.first)
    val description: String get() = tr(de.second, en.second)
}

/** Kontinente: intern mit deutschem Namen, angezeigt in der gewählten Sprache. */
fun continentLabel(c: String): String = tr(c, when (c) {
    "Europa" -> "Europe"
    "Asien" -> "Asia"
    "Afrika" -> "Africa"
    "Nordamerika" -> "North America"
    "Südamerika" -> "South America"
    "Ozeanien" -> "Oceania"
    "Inseln im Ozean" -> "Ocean islands"
    "Antarktis" -> "Antarctica"
    else -> c
})

/** Geschätzte Grössen (in MB) pro Land und Detailstufe, vorab berechnet. */
class SizeTable(private val sizes: Map<String, IntArray>, val worldOverview: Map<Int, Int>, val build: String) {
    fun megabytes(id: String, detail: Detail): Int? = sizes[id]?.get(detail.ordinal)

    companion object {
        val EMPTY = SizeTable(emptyMap(), emptyMap(), "")

        fun parse(json: String): SizeTable {
            val o = JSONObject(json)
            val s = o.getJSONObject("sizes")
            val map = HashMap<String, IntArray>()
            for (k in s.keys()) {
                val a = s.getJSONArray(k)
                map[k] = IntArray(a.length()) { a.getInt(it) }
            }
            val w = o.optJSONObject("world")
            val world = HashMap<Int, Int>()
            if (w != null) for (k in w.keys()) world[k.toInt()] = w.getInt(k)
            return SizeTable(map, world, o.optString("build"))
        }
    }
}

object Regions {
    fun parse(json: String): List<RegionDef> {
        val arr = JSONArray(json)
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val polys = o.getJSONArray("polygons")
            val rings = List(polys.length()) { p ->
                val r = polys.getJSONArray(p)
                DoubleArray(r.length()) { r.getDouble(it) }
            }
            RegionDef(
                id = o.getString("id"),
                iso = o.optString("iso"),
                name = o.getString("name"),
                continent = o.getString("continent"),
                population = o.optLong("pop"),
                area = Area(rings),
            )
        }
    }
}
