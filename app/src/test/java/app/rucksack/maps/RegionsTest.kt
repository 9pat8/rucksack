package app.rucksack.maps

import app.rucksack.maps.pm.Pmtiles
import app.rucksack.maps.pm.TileCover
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RegionsTest {
    private val regions = Regions.parse(File("src/main/assets/maps/regions.json").readText())

    private fun covered(ranges: List<LongArray>, lat: Double, lon: Double, z: Int = 14): Boolean {
        val id = Pmtiles.zxyToId(z, TileCover.lonToX(lon, z).toLong(), TileCover.latToY(lat, z).toLong())
        return ranges.any { id >= it[0] && id < it[1] }
    }

    @Test
    fun allRegionsParse() {
        assertTrue(regions.size > 200)
        assertEquals(regions.size, regions.map { it.id }.toSet().size)
        val ch = regions.first { it.id == "CHE" }
        assertEquals("Schweiz", ch.name)
        assertEquals("Europa", ch.continent)
    }

    @Test
    fun switzerlandCoversItsCitiesButNotFarNeighbours() {
        val ch = regions.first { it.id == "CHE" }
        val r = TileCover.cover(ch.area, 0, 14)
        // Städte in der Schweiz, auch direkt an der Grenze
        for ((name, lat, lon) in listOf(
            Triple("Bern", 46.948, 7.447), Triple("Zürich", 47.377, 8.540), Triple("Genf", 46.204, 6.143),
            Triple("Lugano", 46.004, 8.951), Triple("Basel", 47.559, 7.588), Triple("Chiasso", 45.832, 9.031),
            Triple("Kreuzlingen", 47.650, 9.175), Triple("Samnaun", 46.944, 10.360),
        )) assertTrue("$name fehlt", covered(r, lat, lon))
        // Weit entfernte Nachbarstädte nicht
        for ((name, lat, lon) in listOf(
            Triple("München", 48.137, 11.575), Triple("Mailand", 45.464, 9.190), Triple("Lyon", 45.764, 4.836),
            Triple("Stuttgart", 48.776, 9.183), Triple("Innsbruck", 47.269, 11.404),
        )) assertFalse("$name sollte nicht dabei sein", covered(r, lat, lon))
        println("Schweiz: ${TileCover.tileCount(r)} Kacheln, ${r.size} Bereiche")
    }

    @Test
    fun franceIncludesCorsicaAndOverseas() {
        val fr = regions.first { it.id == "FRA" }
        val r = TileCover.cover(fr.area, 0, 12)
        assertTrue(covered(r, 41.919, 8.738, 12)) // Ajaccio
        assertTrue(covered(r, 48.857, 2.352, 12)) // Paris
        assertFalse(covered(r, 51.507, -0.128, 12)) // London
    }

    @Test
    fun bigCountriesAreSplitWithoutGaps() {
        val ca = regions.first { it.id == "CAN" }
        val pieces = TileCover.chunks(ca.area, 15)
        assertTrue("Kanada sollte geteilt werden: ${pieces.size}", pieces.size > 1)
        val full = TileCover.cover(ca.area, 15, 15)
        val parts = pieces.flatMap { TileCover.coverCells(it, 12, 15, 15) }
        assertEquals(TileCover.tileCount(full), TileCover.tileCount(TileCover.merge(parts)))
        assertEquals(1, TileCover.chunks(regions.first { it.id == "CHE" }.area, 15).size)
        assertEquals(1, TileCover.chunks(regions.first { it.id == "DEU" }.area, 14).size)
        println("Kanada Maximal: ${pieces.size} Teile")
    }
}
