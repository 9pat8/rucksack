package app.rucksack.search

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import app.rucksack.maps.MapFile
import app.rucksack.maps.pm.PmtilesFile
import app.rucksack.places.PlaceKind
import app.rucksack.places.PlaceSet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.Normalizer
import kotlin.math.cos
import kotlin.math.sqrt

/** Ein Treffer der Suche */
data class SearchHit(
    val type: SearchIndex.Type,
    val name: String,
    val context: String,
    val lat: Double,
    val lon: Double,
    /** bei Notfall-Orten die Art (für das Symbol) */
    val placeKind: PlaceKind? = null,
    val kind: String = "",
) {
    /** Passende Zoomstufe zum Hinfliegen */
    val zoom: Double
        get() = when (type) {
            SearchIndex.Type.PLACE -> when (kind) {
                "country" -> 5.0; "region" -> 7.0; "city" -> 11.5; "town" -> 13.0; else -> 14.0
            }
            SearchIndex.Type.STREET -> 15.5
            else -> 17.0
        }
}

/**
 * Offline-Suche nach Orten, Strassen, Adressen und Geschäften/Einrichtungen. Der Index wird aus den
 * heruntergeladenen Kartendateien gebaut (Vektorkacheln der höchsten Zoomstufe) und in SQLite (FTS4)
 * gespeichert. Hausnummern stehen in den Karten ohne Strassennamen; sie werden der nächsten Strasse
 * in derselben Kachel zugeordnet. Notfall-Orte werden direkt aus den geladenen Ländern durchsucht.
 */
class SearchIndex(ctx: Context, dbFile: File = File(ctx.filesDir, "search.db")) {
    enum class Type { PLACE, STREET, ADDRESS, POI, EMERGENCY }

    sealed class State {
        object Idle : State()
        data class Building(val name: String, val progress: Float) : State()
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state = _state.asStateFlow()

    private val helper = object : SQLiteOpenHelper(ctx, dbFile.path, null, 2) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE meta(region TEXT PRIMARY KEY, sig TEXT NOT NULL)")
            db.execSQL("CREATE TABLE entry(id INTEGER PRIMARY KEY, region TEXT, type INTEGER, name TEXT, context TEXT, kind TEXT, lat REAL, lon REAL)")
            db.execSQL("CREATE INDEX entry_region ON entry(region)")
            db.execSQL("CREATE INDEX entry_name ON entry(type, name)")
            db.execSQL("CREATE VIRTUAL TABLE entry_fts USING fts4(text)")
            db.execSQL("CREATE TABLE addr(road INTEGER, number TEXT, lat REAL, lon REAL)")
            db.execSQL("CREATE INDEX addr_road ON addr(road, number)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // Index wird ohnehin aus den Karten neu gebaut
            for (t in listOf("meta", "entry", "entry_fts", "addr")) db.execSQL("DROP TABLE IF EXISTS $t")
            onCreate(db)
        }
    }.apply { setWriteAheadLoggingEnabled(true) }

    private val db: SQLiteDatabase get() = helper.writableDatabase

    @Volatile
    private var cancelled = false

    /** Index an die vorhandenen Karten anpassen: Neue bauen, gelöschte entfernen. Läuft lange, im Hintergrund aufrufen. */
    @Synchronized
    fun update(maps: List<MapFile>, focus: () -> Pair<Double, Double>? = { null }) {
        cancelled = false
        val wanted = maps.associateBy { it.id }
        val have = HashMap<String, String>()
        db.rawQuery("SELECT region, sig FROM meta", null).use { c -> while (c.moveToNext()) have[c.getString(0)] = c.getString(1) }
        for ((id, sig) in have) if (wanted[id]?.let { signature(it) } != sig) remove(id)
        // Ausdehnung jeder Karte (aus dem Dateikopf), damit die Karte rund um die Kartenmitte zuerst drankommt
        val bounds = maps.associate { m ->
            m.id to try {
                m.files.map { f -> PmtilesFile(f).use { doubleArrayOf(it.west, it.south, it.east, it.north) } }
            } catch (e: Exception) {
                emptyList()
            }
        }
        fun distance(m: MapFile): Double {
            val c = focus() ?: return 0.0
            val b = bounds[m.id].orEmpty()
            if (b.isEmpty()) return Double.MAX_VALUE
            // grosse Übersichtskarten (Welt) zuletzt
            if (b.any { it[2] - it[0] > 90 }) return 1e6
            return b.minOf { r ->
                val dx = maxOf(r[0] - c.second, 0.0, c.second - r[2])
                val dy = maxOf(r[1] - c.first, 0.0, c.first - r[3])
                dx * dx + dy * dy
            }
        }
        val todo = maps.filter { have[it.id] != signature(it) }.toMutableList()
        while (todo.isNotEmpty() && !cancelled) {
            val m = todo.minByOrNull { distance(it) }!!
            todo.remove(m)
            try {
                build(m)
            } catch (e: Exception) {
                Log.w(TAG, "Suchindex ${m.id}", e)
                remove(m.id)
            }
        }
        _state.value = State.Idle
    }

    /** Wie viele Karten fertig im Index sind */
    fun indexedCount(): Int = db.rawQuery("SELECT COUNT(*) FROM meta", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun cancel() {
        cancelled = true
    }

    private fun signature(m: MapFile) = m.files.joinToString("|") { "${it.name}:${it.length()}:${it.lastModified()}" }

    private fun remove(region: String) {
        val d = db
        d.beginTransaction()
        try {
            d.execSQL("DELETE FROM addr WHERE road IN (SELECT id FROM entry WHERE region=?)", arrayOf(region))
            d.execSQL("DELETE FROM entry_fts WHERE docid IN (SELECT id FROM entry WHERE region=?)", arrayOf(region))
            d.execSQL("DELETE FROM entry WHERE region=?", arrayOf(region))
            d.execSQL("DELETE FROM meta WHERE region=?", arrayOf(region))
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    // ---------------------------------------------------------------- Aufbau

    private class Locality(val name: String, val lat: Double, val lon: Double, val rank: Int)

    private fun build(m: MapFile) {
        _state.value = State.Building(m.name, 0f)
        val files = m.files.mapNotNull { f -> try { PmtilesFile(f) } catch (e: Exception) { null } }
        try {
            remove(m.id)
            val d = db
            // Schritt 1: Ortschaften (für «Strasse, Ort») aus einer mittleren Zoomstufe
            val localities = HashMap<Long, MutableList<Locality>>()
            val placeSeen = HashSet<String>()
            val placeRows = ArrayList<ContentValues>()
            for (pf in files) {
                val z = minOf(pf.header.maxZoom, 13)
                pf.forEachTile(z) { x, y, data ->
                    if (cancelled) return@forEachTile
                    val layers = Mvt.decode(data, setOf("places"))
                    val layer = layers["places"] ?: return@forEachTile
                    for (f in layer.features) {
                        val p = f.props(layer)
                        val name = localName(p) ?: continue
                        val pt = f.paths().firstOrNull() ?: continue
                        if (!inside(pt, layer.extent)) continue
                        val lat = Mvt.lat(z, y, pt[1], layer.extent)
                        val lon = Mvt.lon(z, x, pt[0], layer.extent)
                        val kind = (p["kind_detail"] as? String)?.takeIf { it.isNotEmpty() } ?: (p["kind"] as? String ?: "")
                        if (!placeSeen.add(norm(name) + "|" + (lat * 100).toInt() + "|" + (lon * 100).toInt())) continue
                        if (p["kind"] == "locality") {
                            val rank = when (kind) { "city" -> 0; "town" -> 1; "village" -> 2; else -> 3 }
                            localities.getOrPut(cell(lat, lon)) { mutableListOf() } += Locality(name, lat, lon, rank)
                        }
                        placeRows += row(m.id, Type.PLACE, name, "", kind, lat, lon)
                    }
                }
            }
            // Ort für «Strasse, Ort»: nächste Stadt bzw. nächstes Dorf, Weiler und Flurnamen nur wenn nichts anderes da ist
            fun nearest(lat: Double, lon: Double): String {
                var best: Locality? = null
                var bestD = Double.MAX_VALUE
                var small: Locality? = null
                var smallD = Double.MAX_VALUE
                val c = cell(lat, lon)
                for (dy in -1..1) for (dx in -1..1) {
                    for (l in localities[c + dy * CELL_ROW + dx] ?: continue) {
                        val dist = meters(lat, lon, l.lat, l.lon) * (if (l.rank == 0) 0.6 else if (l.rank == 1) 0.8 else 1.0)
                        if (l.rank <= 2) {
                            if (dist < bestD) { bestD = dist; best = l }
                        } else if (dist < smallD) { smallD = dist; small = l }
                    }
                }
                return when {
                    best != null && bestD < 12_000 -> best.name
                    small != null && smallD < 5_000 -> small.name
                    else -> ""
                }
            }

            d.beginTransaction()
            try {
                placeRows.forEach { insert(d, it) }
                d.setTransactionSuccessful()
            } finally {
                d.endTransaction()
            }

            // Schritt 2: Strassen, Hausnummern, Geschäfte und Einrichtungen aus der höchsten Zoomstufe
            val roads = HashMap<String, Long>()
            val poiSeen = HashSet<String>()
            val total = files.sumOf { it.tileCount(minOf(it.header.maxZoom, 15)) }.coerceAtLeast(1)
            var done = 0
            val addrStmt = d.compileStatement("INSERT INTO addr(road, number, lat, lon) VALUES (?,?,?,?)")
            for (pf in files) {
                val z = minOf(pf.header.maxZoom, 15)
                var tiles = 0
                d.beginTransaction()
                try {
                    pf.forEachTile(z) { x, y, data ->
                        if (cancelled) return@forEachTile
                        done++
                        if (++tiles % 200 == 0) {
                            _state.value = State.Building(m.name, (done.toFloat() / total).coerceIn(0f, 0.99f))
                            d.setTransactionSuccessful(); d.endTransaction(); d.beginTransaction()
                        }
                        try {
                            indexTile(d, m.id, z, x, y, data, roads, poiSeen, addrStmt, ::nearest)
                        } catch (e: Exception) {
                            Log.w(TAG, "Kachel $z/$x/$y", e)
                        }
                    }
                    d.setTransactionSuccessful()
                } finally {
                    d.endTransaction()
                }
            }
            if (!cancelled) {
                d.insertWithOnConflict("meta", null, ContentValues().apply {
                    put("region", m.id); put("sig", signature(m))
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
        } finally {
            files.forEach { it.close() }
        }
    }

    private fun indexTile(
        d: SQLiteDatabase, region: String, z: Int, x: Long, y: Long, data: ByteArray,
        roads: HashMap<String, Long>, poiSeen: HashSet<String>,
        addrStmt: android.database.sqlite.SQLiteStatement, nearest: (Double, Double) -> String,
    ) {
        val layers = Mvt.decode(data, setOf("roads", "pois", "buildings"))
        // Strassen mit Namen; pro Strasse und Ortschaft ein Eintrag
        class Road(val id: Long, val path: IntArray)
        val tileRoads = ArrayList<Road>()
        layers["roads"]?.let { layer ->
            for (f in layer.features) {
                if (f.type != MvtFeature.LINE) continue
                val name = (f.prop(layer, "name") as? String)?.takeIf { it.isNotBlank() } ?: continue
                val paths = f.paths()
                val longest = paths.maxByOrNull { it.size } ?: continue
                val mid = (longest.size / 4) * 2
                val lat = Mvt.lat(z, y, longest[mid + 1], layer.extent)
                val lon = Mvt.lon(z, x, longest[mid], layer.extent)
                val ctx = nearest(lat, lon)
                val key = norm(name) + "|" + ctx
                val id = roads.getOrPut(key) {
                    insert(d, row(region, Type.STREET, name, ctx, f.prop(layer, "kind") as? String ?: "", lat, lon))
                }
                paths.forEach { tileRoads += Road(id, it) }
            }
            // Hausnummern der nächsten Strasse zuordnen
            layers["buildings"]?.let { b ->
                for (f in b.features) {
                    if (f.type != MvtFeature.POINT) continue
                    val num = f.prop(b, "addr_housenumber") as? String ?: continue
                    val pt = f.paths().firstOrNull() ?: continue
                    if (!inside(pt, b.extent)) continue
                    // Abstand in Kachelkoordinaten; 4096 Einheiten ≈ Kachelbreite (z15 ≈ 1 km)
                    val maxDist = b.extent * 0.12
                    var best: Road? = null
                    var bestD = maxDist * maxDist
                    for (r in tileRoads) {
                        val dd = segDist2(pt[0].toDouble(), pt[1].toDouble(), r.path)
                        if (dd < bestD) { bestD = dd; best = r }
                    }
                    val road = best ?: continue
                    addrStmt.clearBindings()
                    addrStmt.bindLong(1, road.id)
                    addrStmt.bindString(2, num.lowercase())
                    addrStmt.bindDouble(3, Mvt.lat(z, y, pt[1], b.extent))
                    addrStmt.bindDouble(4, Mvt.lon(z, x, pt[0], b.extent))
                    addrStmt.executeInsert()
                }
            }
        }
        // Geschäfte, Bahnhöfe, Gipfel, Einrichtungen …
        layers["pois"]?.let { layer ->
            for (f in layer.features) {
                if (f.type != MvtFeature.POINT) continue
                val p = f.props(layer)
                val name = localName(p) ?: continue
                val pt = f.paths().firstOrNull() ?: continue
                if (!inside(pt, layer.extent)) continue
                val lat = Mvt.lat(z, y, pt[1], layer.extent)
                val lon = Mvt.lon(z, x, pt[0], layer.extent)
                if (!poiSeen.add(norm(name) + "|" + (lat * 2000).toInt() + "|" + (lon * 2000).toInt())) continue
                insert(d, row(region, Type.POI, name, nearest(lat, lon), p["kind"] as? String ?: "", lat, lon))
            }
        }
    }

    private fun row(region: String, type: Type, name: String, context: String, kind: String, lat: Double, lon: Double) =
        ContentValues().apply {
            put("region", region); put("type", type.ordinal); put("name", name); put("context", context)
            put("kind", kind); put("lat", lat); put("lon", lon)
        }

    private fun insert(d: SQLiteDatabase, v: ContentValues): Long {
        val id = d.insert("entry", null, v)
        val text = norm(v.getAsString("name") + " " + v.getAsString("context") + " " + kindWords(v.getAsString("kind")))
        d.insert("entry_fts", null, ContentValues().apply { put("docid", id); put("text", text) })
        return id
    }

    // ---------------------------------------------------------------- Suche

    fun search(query: String, lat: Double, lon: Double, emergency: List<PlaceSet> = emptyList(), limit: Int = 40): List<SearchHit> {
        val toks = norm(query).split(' ').filter { it.isNotEmpty() }
        if (toks.isEmpty()) return emptyList()
        // Hausnummer = erste Zahl direkt nach einem Wort («Hauptstrasse 5, 4242 Laufen» → 5); weitere Zahlen
        // (Postleitzahlen) werden ignoriert, weil die Karten keine enthalten
        fun numeric(t: String) = t[0].isDigit() && DIGITS.matches(t)
        var number: String? = null
        for (i in 1 until toks.size) if (numeric(toks[i]) && toks[i].length <= 5 && !numeric(toks[i - 1])) { number = toks[i]; break }
        if (number == null && toks.size > 1) number = toks.firstOrNull { numeric(it) && it.length <= 4 }
        val words = toks.filter { !numeric(it) }
        if (words.isEmpty()) return emptyList()
        val hits = ArrayList<Pair<SearchHit, Int>>()
        val match = words.joinToString(" ") { "$it*" }
        val streets = LinkedHashSet<String>()
        try {
            db.rawQuery(
                "SELECT e.id, e.type, e.name, e.context, e.kind, e.lat, e.lon FROM entry_fts f JOIN entry e ON e.id = f.docid " +
                    "WHERE f.text MATCH ? LIMIT 400",
                arrayOf(match),
            ).use { c ->
                while (c.moveToNext()) {
                    val type = Type.entries[c.getInt(1)]
                    val name = c.getString(2)
                    val context = c.getString(3) ?: ""
                    if (type == Type.STREET) streets += name
                    hits += SearchHit(type, name, context, c.getDouble(5), c.getDouble(6), kind = c.getString(4) ?: "") to quality(name, words)
                }
            }
            // Hausnummer bei allen gleichnamigen Strassen suchen (eine Strasse kann durch mehrere Orte führen)
            if (number != null) {
                for (name in streets.take(12)) {
                    db.rawQuery(
                        "SELECT a.lat, a.lon, a.number, e.context FROM entry e JOIN addr a ON a.road = e.id " +
                            "WHERE e.type = ? AND e.name = ? AND a.number = ? LIMIT 30",
                        arrayOf(Type.STREET.ordinal.toString(), name, number),
                    ).use { a ->
                        while (a.moveToNext()) {
                            val context = a.getString(3) ?: ""
                            val ctxWords = norm(context).split(' ')
                            val inPlace = words.any { w -> ctxWords.any { it.startsWith(w) } }
                            hits += SearchHit(Type.ADDRESS, "$name ${a.getString(2)}", context, a.getDouble(0), a.getDouble(1)) to
                                quality(name, words) + 3 + (if (inPlace) 1 else 0)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Suche", e)
        }
        // Notfall-Orte aus den geladenen Ländern
        var found = 0
        for (s in emergency) {
            val texts = emergencyTexts(s)
            for ((i, p) in s.places.withIndex()) {
                val text = texts[i]
                if (words.all { w -> text.any { it.startsWith(w) } }) {
                    val label = p.kind.label
                    hits += SearchHit(Type.EMERGENCY, p.name.ifEmpty { label }, label, p.lat, p.lon, p.kind) to quality(p.name, words)
                    if (++found > 2000) break
                }
            }
        }
        val cosLat = cos(Math.toRadians(lat))
        fun dist(h: SearchHit): Double {
            val dx = (h.lon - lon) * cosLat
            val dy = h.lat - lat
            return sqrt(dx * dx + dy * dy)
        }
        return hits.sortedWith(
            compareByDescending<Pair<SearchHit, Int>> { it.second }
                .thenBy { typeRank(it.first) }
                .thenBy { dist(it.first) },
        ).map { it.first }
            .distinctBy { it.type.toString() + norm(it.name) + "|" + norm(it.context) }
            .take(limit)
    }

    // Suchwörter der Notfall-Orte, einmal pro geladenem Land und Sprache berechnet
    // (Schlüssel aus Land, Stand und Sprache; der Inhalt eines Landes ändert sich nur mit dem Stand)
    private val emergencyCache = HashMap<String, Array<Array<String>>>()

    private fun emergencyTexts(s: PlaceSet): Array<Array<String>> = synchronized(emergencyCache) {
        val key = "${s.id}|${s.date}|${s.places.size}|${app.rucksack.core.Lang.code}"
        emergencyCache[key] ?: run {
            emergencyCache.keys.removeAll { it.startsWith(s.id + "|") }
            val labels = PlaceKind.entries.associateWith { k -> norm(k.label + " " + k.name.lowercase()) }
            val arr = Array(s.places.size) { i ->
                val p = s.places[i]
                (norm(p.name) + " " + labels[p.kind]).split(' ').filter { it.isNotEmpty() }.toTypedArray()
            }
            emergencyCache[key] = arr
            arr
        }
    }

    private fun typeRank(h: SearchHit) = when (h.type) {
        Type.ADDRESS -> 0
        Type.PLACE -> if (h.kind in setOf("city", "town", "country", "region")) 0 else 1
        Type.STREET -> 2
        Type.EMERGENCY -> 2
        Type.POI -> 3
    }

    /** 3 = Name stimmt genau, 2 = beginnt mit der Suche, 1 = sonst */
    private fun quality(name: String, words: List<String>): Int {
        val n = norm(name)
        val q = words.joinToString(" ")
        return when {
            n == q -> 3
            n.startsWith(words.first()) -> 2
            else -> 1
        }
    }

    companion object {
        private const val TAG = "SearchIndex"
        private val DIGITS = Regex("^\\d+[a-z]?$")
        private const val CELL_ROW = 10_000L
        private val MARKS = Regex("\\p{M}+")
        private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

        /** Kleinbuchstaben, ohne Akzente, ß → ss, nur Buchstaben/Ziffern */
        fun norm(s: String): String {
            val lower = s.lowercase().replace("ß", "ss")
            val plain = MARKS.replace(Normalizer.normalize(lower, Normalizer.Form.NFD), "")
            return NON_WORD.replace(plain, " ").trim()
        }

        private fun localName(p: Map<String, Any?>): String? {
            val lang = app.rucksack.core.Lang.code
            return ((p["name:$lang"] ?: p["name"]) as? String)?.takeIf { it.isNotBlank() }
        }

        private fun inside(pt: IntArray, extent: Int) = pt[0] in 0 until extent && pt[1] in 0 until extent

        private fun cell(lat: Double, lon: Double): Long = ((lat + 90) * 10).toLong() * CELL_ROW + ((lon + 180) * 10).toLong()

        fun meters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dx = (lon2 - lon1) * cos(Math.toRadians((lat1 + lat2) / 2)) * 111_320
            val dy = (lat2 - lat1) * 110_540
            return sqrt(dx * dx + dy * dy)
        }

        /** Quadrat des kürzesten Abstands eines Punkts zu einem Linienzug */
        private fun segDist2(px: Double, py: Double, path: IntArray): Double {
            var best = Double.MAX_VALUE
            if (path.size == 2) {
                val dx = px - path[0]; val dy = py - path[1]
                return dx * dx + dy * dy
            }
            var i = 0
            while (i + 3 < path.size) {
                val ax = path[i].toDouble(); val ay = path[i + 1].toDouble()
                val bx = path[i + 2].toDouble(); val by = path[i + 3].toDouble()
                val vx = bx - ax; val vy = by - ay
                val len = vx * vx + vy * vy
                val t = if (len == 0.0) 0.0 else (((px - ax) * vx + (py - ay) * vy) / len).coerceIn(0.0, 1.0)
                val dx = px - (ax + t * vx); val dy = py - (ay + t * vy)
                val d = dx * dx + dy * dy
                if (d < best) best = d
                i += 2
            }
            return best
        }

        /** Suchbegriffe zur Art (englisch aus den Karten, dazu deutsch), damit «Apotheke» auch Geschäfte findet */
        private fun kindWords(kind: String?): String = when (kind) {
            null, "" -> ""
            "pharmacy" -> "pharmacy apotheke"
            "hospital" -> "hospital spital krankenhaus"
            "supermarket" -> "supermarket supermarkt"
            "station", "train_station" -> "station bahnhof"
            "bus_stop" -> "bus haltestelle"
            "post_office" -> "post"
            "police" -> "police polizei"
            "fire_station" -> "feuerwehr"
            "restaurant" -> "restaurant"
            "fuel" -> "tankstelle fuel"
            "peak" -> "gipfel berg peak"
            "townhall" -> "gemeindehaus rathaus"
            else -> kind.replace('_', ' ')
        }
    }
}
