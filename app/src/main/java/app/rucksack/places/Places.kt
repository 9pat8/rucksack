package app.rucksack.places

import android.content.Context
import android.util.JsonReader
import android.util.Log
import app.rucksack.core.tr
import app.rucksack.maps.RegionDef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Arten von Notfall-Orten auf der Karte. [code] steht in den Kartendaten. */
enum class PlaceKind(val code: String, val minZoom: Float, val color: Int, private val de: String, private val en: String) {
    HOSPITAL("h", 6f, 0xFFD32F2F.toInt(), "Spital", "Hospital"),
    HELP("n", 8f, 0xFF1565C0.toInt(), "Notfalltreffpunkt", "Emergency meeting point"),
    SHELTER("s", 8f, 0xFFF57C00.toInt(), "Schutzraum", "Shelter"),
    PHARMACY("p", 10f, 0xFF2E7D32.toInt(), "Apotheke", "Pharmacy"),
    CHEMIST("c", 11f, 0xFF00897B.toInt(), "Drogerie", "Drugstore"),
    DOCTOR("d", 11f, 0xFF7B1FA2.toInt(), "Arztpraxis", "Doctor"),
    AED("a", 12f, 0xFF00A651.toInt(), "Defibrillator", "Defibrillator (AED)"),
    RESCUE("r", 9f, 0xFF283593.toInt(), "Rettung, Feuerwehr, Polizei", "Ambulance, fire, police"),
    BUNKER("b", 10f, 0xFF616161.toInt(), "Bunker", "Bunker");

    val label: String get() = tr(de, en)

    companion object {
        fun of(code: String) = entries.firstOrNull { it.code == code }

        /** Ab 0.10.0 geladen; ältere gespeicherte Länder haben sie noch nicht */
        val SINCE_V2 = setOf(DOCTOR, AED, RESCUE)
    }
}

data class Place(
    val kind: PlaceKind,
    val lat: Double,
    val lon: Double,
    val name: String,
    /** Adresse, Öffnungszeiten usw., eine Angabe pro Zeile (als ein Text, spart Speicher bei vielen Orten) */
    val info: String,
) {
    val details: List<String> get() = if (info.isEmpty()) emptyList() else info.split('\n')
}

/** Ein geladenes Land. [format] 1 = vor 0.10.0 (ohne Arztpraxen, Defibrillatoren, Rettung) */
data class PlaceSet(val id: String, val name: String, val date: Long, val places: List<Place>, val format: Int = PlaceParser.FORMAT)

/**
 * Notfall-Orte aus OpenStreetMap: Spitäler, Apotheken, Drogerien, Schutzräume, Bunker, Notfalltreffpunkte.
 * Pro Land einmal über die Overpass-API geladen (nur auf Wunsch, wie die Karten) und dann offline gespeichert.
 */
object PlaceParser {
    /** Version des Speicherformats bzw. der geladenen Arten */
    const val FORMAT = 2

    private val SHELTER_BUNKERS = setOf("bomb_shelter", "air_raid_shelter", "nuclear")
    private val RESCUE_AMENITIES = setOf("fire_station", "police")
    private val DOCTOR_AMENITIES = setOf("doctors", "clinic")
    private val DOCTOR_HEALTHCARE = setOf("doctor", "clinic", "centre")

    fun kindOf(t: Map<String, String>): PlaceKind? = when {
        t["amenity"] == "hospital" || t["healthcare"] == "hospital" -> PlaceKind.HOSPITAL
        t["emergency"] == "disaster_help_point" -> PlaceKind.HELP
        t["amenity"] == "pharmacy" -> PlaceKind.PHARMACY
        t["shop"] == "chemist" -> PlaceKind.CHEMIST
        t["shelter_type"] == "bomb_shelter" || t["bunker_type"] in SHELTER_BUNKERS -> PlaceKind.SHELTER
        t["military"] == "bunker" || t["building"] == "bunker" -> PlaceKind.BUNKER
        t["emergency"] == "defibrillator" -> PlaceKind.AED
        t["emergency"] == "ambulance_station" || t["amenity"] in RESCUE_AMENITIES -> PlaceKind.RESCUE
        t["amenity"] in DOCTOR_AMENITIES || t["healthcare"] in DOCTOR_HEALTHCARE -> PlaceKind.DOCTOR
        else -> null
    }

    /** Angaben für die Infokarte. Telefonnummern stehen nur als Text da – die App ruft nie selbst an. */
    fun details(kind: PlaceKind, t: Map<String, String>): List<String> {
        val out = mutableListOf<String>()
        fun a(k: String) = t["addr:$k"] ?: t["contact:$k"]
        val street = listOfNotNull(a("street") ?: a("place"), a("housenumber")).joinToString(" ")
        val city = listOfNotNull(a("postcode"), a("city")).joinToString(" ")
        val addr = listOf(street, city).filter { it.isNotBlank() }.joinToString(", ")
        if (addr.isNotBlank()) out += addr
        if (kind == PlaceKind.HOSPITAL) {
            when (t["emergency"]) {
                "yes" -> out += tr("Mit Notfallstation", "With emergency department")
                "no" -> out += tr("Ohne Notfallstation", "No emergency department")
            }
        }
        if (kind == PlaceKind.BUNKER || kind == PlaceKind.SHELTER) {
            val closed = t["abandoned"] == "yes" || t["disused"] == "yes" || t.keys.any { it.startsWith("disused:") || it.startsWith("abandoned:") }
            if (closed) out += tr("Stillgelegt oder verlassen", "Disused or abandoned")
            else if (t["historic"] != null || t["historic:military"] != null) out += tr("Historische Anlage", "Historic site")
            if (kind == PlaceKind.BUNKER) out += tr("Meist militärisch, oft nicht öffentlich zugänglich", "Mostly military, often not publicly accessible")
            t["access"]?.let { if (it == "private" || it == "no") out += tr("Kein öffentlicher Zugang", "No public access") }
        }
        if (kind == PlaceKind.RESCUE) {
            when {
                t["emergency"] == "ambulance_station" -> out += tr("Rettungswache", "Ambulance station")
                t["amenity"] == "fire_station" -> out += tr("Feuerwehr", "Fire station")
                t["amenity"] == "police" -> out += tr("Polizei", "Police")
            }
        }
        if (kind == PlaceKind.AED) {
            (t["defibrillator:location"] ?: t["defibrillator:location:${app.rucksack.core.Lang.code}"] ?: t["description"])
                ?.takeIf { it.length < 200 }?.let { out += tr("Standort: ", "Location: ") + it }
            if (t["indoor"] == "yes") out += tr("Im Gebäude", "Indoors")
            t["access"]?.let { if (it == "private" || it == "no" || it == "customers") out += tr("Kein öffentlicher Zugang", "No public access") }
        }
        if (kind == PlaceKind.HELP && t["description"] != null) out += t["description"]!!
        t["opening_hours"]?.let { out += tr("Öffnungszeiten: ", "Opening hours: ") + it }
        t["operator"]?.let { if (it.length < 80) out += tr("Betreiber: ", "Operator: ") + it }
        (t["phone"] ?: t["contact:phone"])?.let { out += tr("Tel. ", "Phone ") + it }
        return out
    }

    fun nameOf(kind: PlaceKind, t: Map<String, String>): String =
        (t["name:${app.rucksack.core.Lang.code}"] ?: t["name"] ?: t["short_name"]
            // bei Defibrillatoren steht in der Beschreibung meist die Verfügbarkeit, kein Name
            ?: t["description"]?.takeIf { it.length < 60 && kind != PlaceKind.AED } ?: "").trim()

    /** Liest die Antwort der Overpass-API (JSON) Element für Element, ohne alles im Speicher zu halten. */
    fun parseOverpass(input: InputStream, onElement: (Place) -> Unit) = parseOverpass(input) { _, p -> onElement(p) }

    /** Wie oben, mit OSM-Schlüssel (z.B. «way/123») zum Entfernen doppelter Treffer aus mehreren Teilen. */
    fun parseOverpass(input: InputStream, onElement: (String, Place) -> Unit) {
        JsonReader(InputStreamReader(input, Charsets.UTF_8)).use { r ->
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() != "elements") {
                    r.skipValue()
                    continue
                }
                r.beginArray()
                while (r.hasNext()) {
                    var lat = Double.NaN
                    var lon = Double.NaN
                    var type = ""
                    var id = ""
                    val tags = HashMap<String, String>()
                    r.beginObject()
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "lat" -> lat = r.nextDouble()
                            "lon" -> lon = r.nextDouble()
                            "type" -> type = r.nextString()
                            "id" -> id = r.nextString()
                            "center" -> {
                                r.beginObject()
                                while (r.hasNext()) when (r.nextName()) {
                                    "lat" -> lat = r.nextDouble()
                                    "lon" -> lon = r.nextDouble()
                                    else -> r.skipValue()
                                }
                                r.endObject()
                            }
                            "tags" -> {
                                r.beginObject()
                                while (r.hasNext()) {
                                    val k = r.nextName()
                                    tags[k] = r.nextString()
                                }
                                r.endObject()
                            }
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    if (lat.isNaN() || lon.isNaN()) continue
                    val kind = kindOf(tags) ?: continue
                    onElement("$type/$id", Place(kind, lat, lon, nameOf(kind, tags), details(kind, tags).joinToString("\n")))
                }
                r.endArray()
            }
            r.endObject()
        }
    }

    /**
     * Grössere Länder in Teile zerlegen, sonst bricht der Server ab: mittelgrosse (Deutschland, Frankreich …)
     * in 5°-Felder, sehr grosse (USA, Russland, Brasilien …) in 10°-Felder.
     * Nur Teile, die das Land berühren. Kleine Länder: eine einzige Abfrage (null).
     */
    fun tiles(r: RegionDef): List<DoubleArray>? {
        val a = r.area
        val w = a.maxLon - a.minLon
        val h = a.maxLat - a.minLat
        if (w * h <= 40.0) return null
        val step = if (w * h > 600.0) 10.0 else 5.0
        val out = mutableListOf<DoubleArray>()
        var lat = Math.floor(a.minLat / step) * step
        while (lat < a.maxLat) {
            var lon = Math.floor(a.minLon / step) * step
            while (lon < a.maxLon) {
                val s = lat
                val n = lat + step
                val west = lon
                val e = lon + step
                val touches = a.polygons.any { p -> (p.indices step 2).any { i -> p[i] in west..e && p[i + 1] in s..n } } ||
                    a.contains((west + e) / 2, (s + n) / 2)
                if (touches) out += doubleArrayOf(s, west, n, e)
                lon += step
            }
            lat += step
        }
        return out
    }

    fun query(r: RegionDef, tile: DoubleArray? = null): String {
        val filters = listOf(
            "nwr[\"amenity\"=\"hospital\"]",
            "nwr[\"amenity\"=\"pharmacy\"]",
            "nwr[\"shop\"=\"chemist\"]",
            "nwr[\"emergency\"=\"disaster_help_point\"]",
            "nwr[\"amenity\"=\"shelter\"][\"shelter_type\"=\"bomb_shelter\"]",
            "nwr[\"bunker_type\"~\"^(bomb_shelter|air_raid_shelter|nuclear)$\"]",
            "nwr[\"military\"=\"bunker\"]",
            "nwr[\"building\"=\"bunker\"]",
            "nwr[\"healthcare\"=\"hospital\"]",
            "nwr[\"amenity\"~\"^(doctors|clinic|fire_station|police)$\"]",
            "nwr[\"healthcare\"~\"^(doctor|clinic|centre)$\"]",
            "nwr[\"emergency\"~\"^(defibrillator|ambulance_station)$\"]",
        )
        val iso = r.iso.uppercase()
        val box = tile?.let { "(${it[0]},${it[1]},${it[2]},${it[3]})" } ?: ""
        return if (iso.length == 2 && iso.all { it in 'A'..'Z' }) {
            "[out:json][timeout:300];area[\"ISO3166-1\"=\"$iso\"][admin_level=2]->.a;(" +
                filters.joinToString("") { "$it(area.a)$box;" } + ");out center tags;"
        } else {
            val a = r.area
            val bbox = box.ifEmpty { "(${a.minLat},${a.minLon},${a.maxLat},${a.maxLon})" }
            "[out:json][timeout:300];(" + filters.joinToString("") { "$it$bbox;" } + ");out center tags;"
        }
    }

    private fun jsonString(s: String): String {
        val sb = StringBuilder(s.length + 2).append('"')
        for (c in s) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c < ' ' -> sb.append(String.format("\\u%04x", c.code))
            else -> sb.append(c)
        }
        return sb.append('"').toString()
    }

    /** Alle Orte als GeoJSON für die Karte (Name, Art, Schlüssel zum Nachschlagen) */
    fun writeGeoJson(sets: List<PlaceSet>, out: java.io.Writer) {
        out.write("{\"type\":\"FeatureCollection\",\"features\":[")
        var first = true
        for (s in sets) {
            s.places.forEachIndexed { i, p ->
                if (!first) out.write(",")
                first = false
                out.write("{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[")
                out.write(String.format(java.util.Locale.ROOT, "%.6f,%.6f", p.lon, p.lat))
                out.write("]},\"properties\":{\"k\":\"${p.kind.code}\",\"n\":")
                out.write(jsonString(p.name))
                out.write(",\"id\":")
                out.write(jsonString("${s.id}:$i"))
                out.write("}}")
            }
        }
        out.write("]}")
    }

    // Eigenes, kompaktes Speicherformat
    fun toJson(set: PlaceSet): String {
        val arr = JSONArray()
        for (p in set.places) {
            arr.put(JSONArray().put(p.kind.code).put(p.lat).put(p.lon).put(p.name).put(p.info))
        }
        return JSONObject().put("id", set.id).put("name", set.name).put("date", set.date).put("v", set.format)
            .put("places", arr).toString()
    }

    fun fromJson(s: String): PlaceSet {
        val o = JSONObject(s)
        val arr = o.getJSONArray("places")
        val list = ArrayList<Place>(arr.length())
        for (i in 0 until arr.length()) {
            val a = arr.getJSONArray(i)
            val kind = PlaceKind.of(a.getString(0)) ?: continue
            // Format 0.7.0: Liste; danach: ein Text
            val info = a.optJSONArray(4)?.let { d -> List(d.length()) { d.getString(it) }.joinToString("\n") } ?: a.optString(4)
            list += Place(kind, a.getDouble(1), a.getDouble(2), a.getString(3), info)
        }
        return PlaceSet(o.getString("id"), o.optString("name"), o.optLong("date"), list, o.optInt("v", 1))
    }
}

class PlacesLibrary(private val ctx: Context, private val scope: CoroutineScope) {
    private val dir: File get() = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "places").apply { mkdirs() }

    /** GeoJSON für die Karte, wird vom lokalen Kartenserver ausgeliefert */
    val geoJsonFile: File get() = File(dir, "all.geojson")

    private val _sets = MutableStateFlow<List<PlaceSet>>(emptyList())
    val sets = _sets.asStateFlow()

    sealed class Status {
        object Waiting : Status()
        data class Running(val bytes: Long, val part: Int, val parts: Int) : Status()
        data class Failed(val message: String) : Status()
    }

    /** Wartende, laufende oder fehlgeschlagene Downloads je Region-ID */
    private val _status = MutableStateFlow<Map<String, Status>>(emptyMap())
    val status = _status.asStateFlow()

    /** Wird erhöht, wenn sich die Orte ändern (Karte neu zeichnen) */
    private val _version = MutableStateFlow(0)
    val version = _version.asStateFlow()

    private val prefs = ctx.getSharedPreferences("map", Context.MODE_PRIVATE)

    /** Welche Arten von Orten auf der Karte zu sehen sind */
    private val _visible = MutableStateFlow(loadVisible())
    val visible = _visible.asStateFlow()

    private fun loadVisible(): Set<PlaceKind> {
        // Ab 0.11.0 alle Arten sichtbar (auch Bunker); frühere Auswahl wird einmal zurückgesetzt
        val default = PlaceKind.entries.toSet()
        val saved = prefs.getString("placeKinds2", null) ?: return default
        val codes = saved.split(',')
        // Arten, die es bei der letzten Auswahl noch nicht gab, sind sichtbar
        val known = prefs.getString("placeKindsKnown2", null)?.split(',') ?: PlaceKind.entries.map { it.code }
        return PlaceKind.entries.filter { it.code in codes || (it.code !in known && it in default) }.toSet()
    }

    fun setVisible(kind: PlaceKind, on: Boolean) {
        _visible.update { if (on) it + kind else it - kind }
        prefs.edit()
            .putString("placeKinds2", _visible.value.joinToString(",") { it.code })
            .putString("placeKindsKnown2", PlaceKind.entries.joinToString(",") { it.code })
            .apply()
    }

    // Warteschlange: immer nur eine Anfrage an die Overpass-Server (die öffentlichen Server erlauben wenige gleichzeitig)
    private val queue = ArrayDeque<RegionDef>()
    private var worker: Job? = null

    fun init() {
        scope.launch(Dispatchers.IO) {
            val loaded = dir.listFiles { f -> f.name.endsWith(".json") }?.mapNotNull { f ->
                try {
                    PlaceParser.fromJson(f.readText())
                } catch (e: Exception) {
                    Log.w(TAG, "Orte ${f.name}", e)
                    null
                }
            }.orEmpty()
            _sets.value = loaded.sortedBy { it.name }
            writeMapFile()
        }
    }

    private fun fileFor(id: String) = File(dir, "$id.json")

    fun has(r: RegionDef) = _sets.value.any { it.id == r.id }

    val totalPlaces: Int get() = _sets.value.sumOf { it.places.size }

    /** Land in die Warteschlange stellen */
    fun download(r: RegionDef) = downloadAll(listOf(r))

    fun downloadAll(regions: List<RegionDef>) {
        synchronized(queue) {
            for (r in regions) {
                if (queue.any { it.id == r.id } || _status.value[r.id] is Status.Running) continue
                queue.addLast(r)
                _status.update { it + (r.id to Status.Waiting) }
            }
            if (worker?.isActive != true) worker = scope.launch(Dispatchers.IO) { work() }
        }
    }

    /** Wartende Downloads abbrechen (der laufende wird fertig geladen) */
    fun cancelWaiting() {
        synchronized(queue) {
            queue.forEach { r -> _status.update { it - r.id } }
            queue.clear()
        }
    }

    private suspend fun work() {
        while (true) {
            val r = synchronized(queue) { queue.removeFirstOrNull() } ?: return
            fetch(r)
        }
    }

    private fun fetch(r: RegionDef) {
        val tiles = PlaceParser.tiles(r)
        val parts: List<DoubleArray?> = tiles ?: listOf(null)
        val found = LinkedHashMap<String, Place>()
        var bytes = 0L
        _status.update { it + (r.id to Status.Running(0, 1, parts.size)) }
        for ((i, tile) in parts.withIndex()) {
            val done = bytes
            val res = fetchPart(r, tile, { b -> _status.update { it + (r.id to Status.Running(done + b, i + 1, parts.size)) } }) { key, p -> found[key] = p }
            if (res >= 0) bytes += res
            else {
                _status.update {
                    it + (r.id to Status.Failed(tr(
                        "Laden fehlgeschlagen ($lastError). Bist du online? Später nochmals versuchen.",
                        "Download failed ($lastError). Are you online? Try again later.",
                    )))
                }
                return
            }
        }
        val set = PlaceSet(r.id, r.name, System.currentTimeMillis(), found.values.toList())
        val tmp = File(dir, "${r.id}.tmp")
        tmp.writeText(PlaceParser.toJson(set))
        tmp.renameTo(fileFor(r.id))
        _sets.update { l -> (l.filter { it.id != r.id } + set).sortedBy { it.name } }
        _status.update { it - r.id }
        writeMapFile()
    }

    @Volatile
    private var lastError: String? = null

    /** Ein Teil (oder das ganze Land). Ergebnis: geladene Bytes, oder -1 bei Fehler. */
    private fun fetchPart(r: RegionDef, tile: DoubleArray?, onBytes: (Long) -> Unit, onPlace: (String, Place) -> Unit): Long {
        val body = "data=" + URLEncoder.encode(PlaceParser.query(r, tile), "UTF-8")
        for (server in SERVERS) {
            var attempt = 0
            while (attempt < 2) {
                attempt++
                try {
                    val c = URL(server).openConnection() as HttpURLConnection
                    c.requestMethod = "POST"
                    c.doOutput = true
                    c.connectTimeout = 20_000
                    c.readTimeout = 330_000
                    c.setRequestProperty("User-Agent", "Rucksack-Android (offline emergency app)")
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    c.outputStream.use { it.write(body.toByteArray()) }
                    val code = c.responseCode
                    if (code == 429 || code == 504) {
                        // Server ausgelastet: kurz warten, dann nochmals bzw. nächster Server
                        lastError = "HTTP $code"
                        c.disconnect()
                        Thread.sleep(15_000)
                        continue
                    }
                    if (code != 200) {
                        lastError = "HTTP $code"
                        c.disconnect()
                        break
                    }
                    val counting = CountingStream(c.inputStream, onBytes)
                    val got = HashMap<String, Place>()
                    counting.use { PlaceParser.parseOverpass(it) { key, p -> got[key] = p } }
                    c.disconnect()
                    got.forEach(onPlace)
                    return counting.count
                } catch (e: Exception) {
                    Log.w(TAG, "Orte $server", e)
                    lastError = e.message ?: e.javaClass.simpleName
                    break
                }
            }
        }
        return -1
    }

    /** GeoJSON-Datei für die Karte neu schreiben */
    private fun writeMapFile() {
        try {
            val tmp = File(dir, "all.tmp")
            tmp.bufferedWriter().use { PlaceParser.writeGeoJson(_sets.value, it) }
            tmp.renameTo(geoJsonFile)
        } catch (e: Exception) {
            Log.w(TAG, "Kartendatei", e)
        }
        _version.value++
    }

    fun delete(id: String) {
        fileFor(id).delete()
        _sets.update { l -> l.filter { it.id != id } }
        _status.update { it - id }
        scope.launch(Dispatchers.IO) { writeMapFile() }
    }

    fun clearError(id: String) {
        _status.update { if (it[id] is Status.Failed) it - id else it }
    }

    private class CountingStream(private val inner: InputStream, private val onCount: (Long) -> Unit) : InputStream() {
        var count = 0L
            private set
        private var last = 0L
        private fun add(k: Int) {
            if (k > 0) count += k
            if (count - last > 200_000) {
                last = count
                onCount(count)
            }
        }
        override fun read(): Int = inner.read().also { if (it >= 0) add(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len).also { add(it) }
        override fun close() = inner.close()
    }

    companion object {
        private const val TAG = "Places"
        // Öffentliche Overpass-Server; bei Überlastung der nächste
        private val SERVERS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
            "https://overpass.private.coffee/api/interpreter",
        )
    }
}
