package app.rucksack.places

import android.app.Application
import app.rucksack.core.Lang
import app.rucksack.maps.RegionDef
import app.rucksack.maps.pm.Area
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket

/** Fertige Länderdatei wird geladen; fehlt sie (404), bleibt es beim Overpass-Weg. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PreparedDownloadTest {
    @Test
    fun loadsPreparedFile() {
        Lang.select(Lang.Choice.DE)
        val gz = javaClass.getResourceAsStream("/places_LI.json.gz")!!.readBytes()
        val hits = mutableListOf<String>()
        // kleiner HTTP-Server nur für diesen Test
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        Thread {
            while (!server.isClosed) {
                val s = try { server.accept() } catch (e: Exception) { break }
                s.use {
                    val r = it.getInputStream().bufferedReader()
                    val path = r.readLine().split(" ")[1]
                    while (r.readLine()?.isNotEmpty() == true) Unit
                    hits += path
                    val out = it.getOutputStream()
                    if (path == "/places/LI.json.gz") {
                        out.write("HTTP/1.1 200 OK\r\nContent-Length: ${gz.size}\r\nConnection: close\r\n\r\n".toByteArray()); out.write(gz)
                    } else {
                        out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    }
                    out.flush()
                }
            }
        }.apply { isDaemon = true }.start()
        val old = PlacesLibrary.placesUrl
        try {
            PlacesLibrary.placesUrl = "http://127.0.0.1:${server.localPort}/places"
            val lib = PlacesLibrary(RuntimeEnvironment.getApplication(), CoroutineScope(SupervisorJob() + Dispatchers.IO))
            val li = RegionDef("LIE", "LI", "Liechtenstein", "Europa", 0, Area.bbox(9.47, 47.04, 9.64, 47.28))
            lib.download(li)
            val end = System.currentTimeMillis() + 20_000
            while (!lib.has(li) && System.currentTimeMillis() < end) Thread.sleep(100)
            assertTrue(lib.has(li))
            val set = lib.sets.value.first { it.id == "LIE" }
            assertTrue(set.places.size > 300)
            assertFalse(set.partial)
            assertEquals(listOf("/places/LI.json.gz"), hits)
            // die Kartendatei wird gleich danach geschrieben
            while (lib.geoJsonFile.length() < 1000 && System.currentTimeMillis() < end) Thread.sleep(50)
            assertTrue(lib.geoJsonFile.length() > 1000)
        } finally {
            PlacesLibrary.placesUrl = old
            server.close()
        }
    }
}
