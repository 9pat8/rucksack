package app.rucksack.maps

import app.rucksack.maps.pm.PmtilesFile
import app.rucksack.maps.pm.Pmtiles
import app.rucksack.maps.pm.TileCover
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * Kleiner Webserver nur für dieses Handy (127.0.0.1). Er liefert der Karte den Stil,
 * die Schriften, die Symbole und die Kacheln aus allen heruntergeladenen Kartendateien.
 *
 * Kartendateien mit unterschiedlicher Detailstufe kommen in getrennte Quellen. Jede Kachel wird
 * nur von der detailliertesten Quelle geliefert, die sie hat. So zeigt die Karte beim
 * Hineinzoomen auch dort etwas an, wo nur weniger detaillierte Daten vorhanden sind.
 */
class MapTileServer(private val loadAsset: (String) -> ByteArray?) {
    private val pool = Executors.newFixedThreadPool(6) { r -> Thread(r, "tiles").apply { isDaemon = true } }
    private var socket: ServerSocket? = null

    /** Dateien je Detailstufe (maximaler Zoom), detaillierteste zuerst. */
    @Volatile
    private var classes: List<Pair<Int, List<PmtilesFile>>> = emptyList()

    @Volatile
    var version = 0
        private set

    val port: Int get() = socket?.localPort ?: 0
    val baseUrl: String get() = "http://127.0.0.1:$port"

    @Synchronized
    fun start() {
        if (socket != null) return
        val s = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        socket = s
        Thread({
            while (!s.isClosed) {
                try {
                    val c = s.accept()
                    pool.execute { handle(c) }
                } catch (e: Exception) {
                    if (!s.isClosed) log("accept: ${e.message}")
                }
            }
        }, "tile-server").apply { isDaemon = true }.start()
    }

    /** Neue Liste von Kartendateien übernehmen (alte werden geschlossen). */
    @Synchronized
    fun setFiles(files: List<PmtilesFile>) {
        val old = classes
        classes = files.groupBy { it.header.maxZoom }
            .toSortedMap(compareByDescending { it })
            .map { (z, l) -> z to l.sortedBy { (it.east - it.west) * (it.north - it.south) } }
        version++
        old.flatMap { it.second }.filter { o -> files.none { it === o } }.forEach { it.close() }
    }

    fun hasMaps(): Boolean = classes.isNotEmpty()

    /** Kartenstil mit einer Quelle pro Detailstufe; Ortsnamen in der gewählten Sprache. */
    fun styleJson(dark: Boolean, lang: String = "de"): String {
        val raw = (asset("maps/style-${if (dark) "dark" else "light"}.json") ?: ByteArray(0)).toString(Charsets.UTF_8)
            .replace("{{BASE}}", baseUrl)
            // Der Stil ist mit lang "de" erzeugt; für andere Sprachen unterscheidet er sich nur in diesem Feld
            .let { if (lang != "de" && lang.matches(Regex("[a-z]{2}"))) it.replace("\"name:de\"", "\"name:$lang\"") else it }
        val style = JSONObject(raw)
        val template = style.getJSONObject("sources").getJSONObject("protomaps")
        val attribution = template.optString("attribution")
        val sources = JSONObject()
        val zooms = classes.map { it.first }.sorted()
        for (z in zooms) {
            sources.put(
                "pm$z",
                JSONObject()
                    .put("type", "vector")
                    .put("tiles", JSONArray().put("$baseUrl/tiles/$z/{z}/{x}/{y}.mvt?v=$version"))
                    .put("minzoom", 0)
                    .put("maxzoom", z)
                    .put("attribution", attribution)
            )
        }
        style.put("sources", sources)
        val layers = style.getJSONArray("layers")
        val out = JSONArray()
        for (i in 0 until layers.length()) {
            val l = layers.getJSONObject(i)
            if (l.optString("type") == "background" || !l.has("source")) {
                out.put(l)
                continue
            }
            for (z in zooms) {
                val copy = JSONObject(l.toString())
                copy.put("id", l.getString("id") + "-" + z)
                copy.put("source", "pm$z")
                out.put(copy)
            }
        }
        style.put("layers", out)
        return style.toString()
    }

    private fun handle(c: Socket) {
        c.use { sock ->
            try {
                sock.soTimeout = 10_000
                val input = BufferedInputStream(sock.getInputStream())
                val line = readLine(input) ?: return
                while (true) {
                    val h = readLine(input) ?: break
                    if (h.isEmpty()) break
                }
                val parts = line.split(' ')
                if (parts.size < 2 || parts[0] != "GET") return respond(sock.getOutputStream(), 405, "text/plain", ByteArray(0))
                val path = parts[1].substringBefore('?')
                route(path, sock.getOutputStream())
            } catch (e: Exception) {
                log("Anfrage fehlgeschlagen: ${e.message}")
            }
        }
    }

    private fun route(path: String, out: OutputStream) {
        when {
            path.startsWith("/tiles/") -> {
                val p = path.removePrefix("/tiles/").removeSuffix(".mvt").split('/')
                if (p.size != 4) return respond(out, 400, "text/plain", ByteArray(0))
                val cls = p[0].toInt(); val z = p[1].toInt(); val x = p[2].toLong(); val y = p[3].toLong()
                val data = tile(cls, z, x, y)
                if (data == null) respond(out, 204, "application/x-protobuf", ByteArray(0))
                else respond(out, 200, "application/x-protobuf", data)
            }
            path.startsWith("/fonts/") -> {
                val rest = URLDecoder.decode(path.removePrefix("/fonts/"), "UTF-8")
                val range = rest.substringAfterLast('/')
                val stacks = rest.substringBeforeLast('/').split(',').map { it.trim() }
                var body = ByteArray(0)
                for (s in stacks) {
                    val bytes = asset("maps/fonts/$s/$range")
                    if (bytes != null) { body = bytes; break }
                }
                // Fehlende Bereiche (z.B. chinesische Schrift) als leere Glyphenliste
                respond(out, 200, "application/x-protobuf", body)
            }
            path.startsWith("/sprites/") -> {
                val name = path.removePrefix("/sprites/")
                val bytes = asset("maps/sprites/$name")
                if (bytes == null) respond(out, 404, "text/plain", ByteArray(0))
                else respond(out, 200, if (name.endsWith(".png")) "image/png" else "application/json", bytes)
            }
            path == "/style-light.json" -> respond(out, 200, "application/json", styleJson(false).toByteArray())
            path == "/style-dark.json" -> respond(out, 200, "application/json", styleJson(true).toByteArray())
            STYLE_PATH.matches(path) -> {
                val m = STYLE_PATH.matchEntire(path)!!
                respond(out, 200, "application/json", styleJson(m.groupValues[2] == "dark", m.groupValues[1]).toByteArray())
            }
            path == "/places.geojson" -> {
                val f = placesFile
                if (f == null || !f.exists()) respond(out, 200, "application/json", EMPTY_GEOJSON.toByteArray())
                else respondFile(out, "application/json", f)
            }
            else -> respond(out, 404, "text/plain", ByteArray(0))
        }
    }

    private fun tileBoundsIntersect(f: PmtilesFile, z: Int, x: Long, y: Long): Boolean {
        val n = (1 shl z).toDouble()
        val w = x / n * 360.0 - 180.0
        val e = (x + 1) / n * 360.0 - 180.0
        val north = TileCover.yToLat(y.toDouble(), z)
        val south = TileCover.yToLat((y + 1).toDouble(), z)
        return e >= f.west && w <= f.east && north >= f.south && south <= f.north
    }

    private fun lookup(files: List<PmtilesFile>, z: Int, x: Long, y: Long): ByteArray? {
        for (f in files) {
            if (!tileBoundsIntersect(f, z, x, y)) continue
            val t = try {
                f.tile(z, x, y)
            } catch (e: Exception) {
                null
            }
            if (t != null) return t
        }
        return null
    }

    /** Kachel nur liefern, wenn keine detailliertere Quelle sie hat. */
    private fun tile(cls: Int, z: Int, x: Long, y: Long): ByteArray? {
        val all = classes
        for ((mz, files) in all) {
            if (z > mz) continue
            if (mz > cls) {
                if (lookup(files, z, x, y) != null) return null
            } else if (mz == cls) {
                val raw = lookup(files, z, x, y) ?: return null
                return try {
                    Pmtiles.decompress(raw, files.first().header.tileCompression)
                } catch (e: Exception) {
                    raw
                }
            }
        }
        return null
    }

    private val assetCache = HashMap<String, ByteArray?>()

    private fun asset(name: String): ByteArray? {
        synchronized(assetCache) { if (assetCache.containsKey(name)) return assetCache[name] }
        val b = try {
            loadAsset(name)
        } catch (e: Exception) {
            null
        }
        synchronized(assetCache) { assetCache[name] = b }
        return b
    }

    private fun readLine(input: BufferedInputStream): String? {
        val sb = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.size() == 0) null else sb.toString("ISO-8859-1")
            if (b == '\n'.code) return sb.toString("ISO-8859-1").trimEnd('\r')
            sb.write(b)
            if (sb.size() > 8192) return null
        }
    }

    /** Notfall-Orte als GeoJSON-Datei (von [app.rucksack.places.PlacesLibrary] geschrieben) */
    @Volatile
    var placesFile: java.io.File? = null

    private fun respondFile(out: OutputStream, type: String, f: java.io.File) {
        val head = "HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${f.length()}\r\n" +
            "Cache-Control: no-store\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        f.inputStream().use { it.copyTo(out, 64 * 1024) }
        out.flush()
    }

    private fun respond(out: OutputStream, code: Int, type: String, body: ByteArray) {
        val status = when (code) {
            200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 404 -> "Not Found"; else -> "Error"
        }
        val head = "HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        if (code != 204) out.write(body)
        out.flush()
    }

    private fun log(msg: String) {
        try {
            android.util.Log.d("MapTileServer", msg)
        } catch (_: Throwable) {
            // ausserhalb von Android (Tests)
        }
    }

    companion object {
        const val EMPTY_GEOJSON = "{\"type\":\"FeatureCollection\",\"features\":[]}"

        /** Kartenstil mit Ortsnamen in einer anderen Sprache, z.B. /fr/style-dark.json */
        private val STYLE_PATH = Regex("^/([a-z]{2})/style-(light|dark)\\.json$")
    }
}
