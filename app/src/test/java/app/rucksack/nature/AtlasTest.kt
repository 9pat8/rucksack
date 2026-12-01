package app.rucksack.nature

import app.rucksack.maps.Regions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AtlasTest {
    private val species = File("src/main/assets/nature/species.tsv").bufferedReader().use { SpeciesTable.readList(it) }
    private val range = SpeciesRange.read(File("src/main/assets/nature/range.bin").readBytes(), species.size)
    private val regions = Regions.parse(File("src/main/assets/maps/regions.json").readText())

    private fun sp(name: String) = species.first { it.scientific == name }

    @Test
    fun distributionData() {
        assertTrue(range.regionIds.size > 200)
        val ch = range.speciesIn("CHE")
        assertTrue("Schweiz: ${ch.size}", ch.size > 3000)
        // Häufige, bekannte Arten
        assertTrue(range.occursIn(sp("Allium ursinum").index, "CHE"))
        assertTrue(range.occursIn(sp("Vipera berus").index, "DEU"))
        assertTrue(range.regionsOf(sp("Amanita phalloides").index).size > 10)
        // Kreuzotter gibt es nicht in Australien
        assertTrue(!range.occursIn(sp("Vipera berus").index, "AUS"))
    }

    @Test
    fun questionsAboutCountries() {
        val names = regions.map { it.id to listOf(it.name) }
        val m = AtlasQuestion.match("Welche giftigen Pflanzen gibt es in der Schweiz?", names)
        assertNotNull(m)
        assertEquals("CHE", m!!.regionId)
        assertEquals(setOf(AtlasQuestion.Topic.DANGER, AtlasQuestion.Topic.PLANTS), m.topics)
        assertEquals("ITA", AtlasQuestion.match("Gibt es Schlangen in Italien?", names)?.regionId)
        assertNull(AtlasQuestion.match("Wie mache ich Feuer in der Schweiz?", names))
        assertNull(AtlasQuestion.match("Welche Pilze sind giftig?", names))
        // Ergebnis: nur giftige Pflanzen
        val list = range.speciesIn("CHE").map { species[it] }.filter { AtlasQuestion.fits(it, m.topics) }
        assertTrue(list.isNotEmpty() && list.all { it.group == "Pflanze" && it.danger.isNotBlank() })
    }
}
