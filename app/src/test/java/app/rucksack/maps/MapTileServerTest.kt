package app.rucksack.maps

import app.rucksack.maps.pm.Area
import app.rucksack.maps.pm.Extractor
import app.rucksack.maps.pm.HttpRangeSource
import app.rucksack.maps.pm.PmtilesFile
import app.rucksack.maps.pm.TileCover
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MapTileServerTest {

    private fun get(url: String): Pair<Int, ByteArray> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 5000
        val code = c.responseCode
        val body = if (code == 200) c.inputStream.readBytes() else ByteArray(0)
        c.disconnect()
        return code to body
    }

    @Test
    fun servesTilesByPriority() {
        assumeTrue(System.getenv("LIVE_TESTS") == "1")
        val basel = File("/tmp/basel.pmtiles")
        assumeTrue(basel.exists())
        val url = System.getenv("PM_URL") ?: "https://build.protomaps.com/20261130.pmtiles"
        val world = File("/tmp/world3.pmtiles")
        if (!world.exists()) {
            val src = HttpRangeSource(url)
            val plan = Extractor.plan(src, Area.WORLD, 0, 3)
            val part = File("/tmp/world3.pmtiles.part")
            Extractor.download(src, plan, plan.signature(url), part, File("/tmp/world3.progress"))
            part.renameTo(world)
        }

        val assets = File("src/main/assets")
        val server = MapTileServer { name -> File(assets, name).takeIf { it.exists() }?.readBytes() }
        server.start()
        server.setFiles(listOf(PmtilesFile(world), PmtilesFile(basel)))
        val base = server.baseUrl

        // Stil: zwei Quellen (Zoom 3 und 15), Ebenen verdoppelt
        val (sc, styleBytes) = get("$base/style-light.json")
        assertEquals(200, sc)
        val style = JSONObject(String(styleBytes))
        val sources = style.getJSONObject("sources")
        assertTrue(sources.has("pm3") && sources.has("pm15"))
        File("/tmp/style-test.json").writeBytes(styleBytes)

        // Basel bei Zoom 14: kommt aus der detaillierten Quelle
        val x = TileCover.lonToX(7.5925, 14).toLong()
        val y = TileCover.latToY(47.5565, 14).toLong()
        val (c1, t1) = get("$base/tiles/15/14/$x/$y.mvt")
        assertEquals(200, c1)
        assertTrue("Kachel sollte entpackt sein", t1.size > 1000 && t1[0] != 0x1f.toByte())
        assertEquals(204, get("$base/tiles/3/14/$x/$y.mvt").first)

        // Zoom 2 über Basel: haben beide Dateien -> nur die detailliertere liefert
        val x2 = TileCover.lonToX(7.59, 2).toLong()
        val y2 = TileCover.latToY(47.55, 2).toLong()
        assertEquals(200, get("$base/tiles/15/2/$x2/$y2.mvt").first)
        assertEquals(204, get("$base/tiles/3/2/$x2/$y2.mvt").first)

        // Zoom 3 über Australien: nur die Weltkarte
        val xa = TileCover.lonToX(134.0, 3).toLong()
        val ya = TileCover.latToY(-25.0, 3).toLong()
        assertEquals(200, get("$base/tiles/3/3/$xa/$ya.mvt").first)
        assertEquals(204, get("$base/tiles/15/3/$xa/$ya.mvt").first)

        // Schriften und Symbole
        assertEquals(200, get("$base/fonts/Noto%20Sans%20Regular/0-255.pbf").first)
        val (cf, missing) = get("$base/fonts/Noto%20Sans%20Regular/19968-20223.pbf")
        assertEquals(200, cf)
        assertEquals(0, missing.size)
        assertEquals(200, get("$base/sprites/light@2x.png").first)
        assertEquals(200, get("$base/sprites/light.json").first)
        println("Stil-Ebenen: ${style.getJSONArray("layers").length()}, Quellen: ${sources.keys().asSequence().toList()}")

        // Mit MapLibre Native zeichnen (falls installiert)
        val script = File("/home/claude/stylegen/render.js")
        if (script.exists()) {
            val p = ProcessBuilder("xvfb-run", "-a", "/opt/node22/bin/node", script.path, base, "/tmp/render")
                .directory(script.parentFile)
                .redirectErrorStream(true)
                .start()
            val output = p.inputStream.bufferedReader().readText()
            p.waitFor()
            println("Render:\n$output")
            assertTrue(output, output.contains("basel-z15 ok"))
        }
    }
}
