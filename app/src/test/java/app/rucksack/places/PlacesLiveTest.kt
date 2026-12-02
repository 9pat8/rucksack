package app.rucksack.places

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.rucksack.maps.RegionDef
import app.rucksack.maps.pm.Area
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Echter Download über die Overpass-Server (nur mit LIVE=1) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PlacesLiveTest {
    @Test
    fun liechtenstein() {
        assumeTrue(System.getenv("LIVE") == "1")
        org.robolectric.shadows.ShadowLog.stream = System.out
        val lib = PlacesLibrary(ApplicationProvider.getApplicationContext(), CoroutineScope(SupervisorJob() + Dispatchers.IO))
        val li = RegionDef("LIE", "LI", "Liechtenstein", "Europa", 0, Area.bbox(9.47, 47.05, 9.64, 47.27))
        val t0 = System.currentTimeMillis()
        lib.download(li)
        while (System.currentTimeMillis() - t0 < 140_000) {
            Thread.sleep(1000)
            val st = lib.status.value["LIE"]
            if (st == null || st is PlacesLibrary.Status.Failed) {
                println("Status: $st nach ${(System.currentTimeMillis() - t0) / 1000} s")
                break
            }
        }
        val set = lib.sets.value.firstOrNull { it.id == "LIE" }
        println("Orte: ${set?.places?.size} ${set?.places?.groupingBy { it.kind }?.eachCount()} partial=${set?.partial}")
    }
}
