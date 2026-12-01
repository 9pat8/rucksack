package app.rucksack.nature

import app.rucksack.core.Lang
import app.rucksack.ui.SpeciesFilter
import app.rucksack.ui.SpeciesQuick
import app.rucksack.ui.edibleLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EdibleTest {
    private val all: List<Species> by lazy {
        File("src/main/assets/nature/species.tsv").bufferedReader().use { SpeciesTable.readList(it) }
    }
    private fun sp(name: String) = all.first { it.scientific == name }

    @Test
    fun edibleSpecies() {
        Lang.select(Lang.Choice.DE)
        assertTrue(sp("Rubus idaeus").edible)
        // Produkt heisst gleich wie die Art: nicht doppelt anzeigen
        assertEquals("", sp("Rubus idaeus").foodName)
        assertTrue(sp("Boletus edulis").edible)
        assertTrue(sp("Cantharellus cibarius").edible)
        assertTrue(sp("Urtica dioica").edible)
        assertEquals("Essbar: Haselnuss", edibleLine(sp("Corylus avellana")))
        // Morcheln: essbar, aber roh giftig
        assertTrue(sp("Morchella esculenta").edible && sp("Morchella esculenta").danger.isNotBlank())
        Lang.select(Lang.Choice.FR)
        assertEquals("noisette", sp("Corylus avellana").foodName)
        Lang.select(Lang.Choice.DE)
    }

    @Test
    fun neverEdible() {
        for (n in listOf("Amanita phalloides", "Amanita muscaria", "Amanita caesarea", "Gyromitra esculenta", "Pleurocybella porrigens",
            "Ricinus communis", "Cascabela thevetia", "Datura stramonium", "Aesculus glabra", "Pteridium aquilinum")) {
            assertFalse(n, sp(n).edible)
        }
        val severe = Regex("tödlich|stark giftig|sehr giftig|lebensgefährlich", RegexOption.IGNORE_CASE)
        val bad = all.filter { it.edible && severe.containsMatchIn(it.danger) }
        assertTrue(bad.joinToString { it.scientific }, bad.isEmpty())
        // nur Pflanzen und Pilze
        assertTrue(all.filter { it.edible }.all { !it.isAnimal })
        // Gattungen mit tödlichen Arten nie essbar
        val blocked = setOf("Amanita", "Cortinarius", "Entoloma", "Lepiota", "Galerina", "Inocybe")
        assertTrue(all.none { it.edible && it.scientific.substringBefore(' ') in blocked })
    }

    @Test
    fun quickFilters() {
        Lang.select(Lang.Choice.DE)
        assertTrue(SpeciesQuick.EDIBLE.test(sp("Rubus idaeus")))
        assertFalse(SpeciesQuick.EDIBLE.test(sp("Amanita phalloides")))
        assertTrue(SpeciesQuick.POISONOUS.test(sp("Amanita phalloides")))
        assertFalse(SpeciesQuick.POISONOUS.test(sp("Vipera berus")))   // Tier: gefährlich, nicht giftig im Filter
        assertTrue(SpeciesQuick.DANGEROUS.test(sp("Vipera berus")))
        assertTrue(SpeciesQuick.HARMLESS.test(sp("Erithacus rubecula")))
        assertFalse(SpeciesQuick.HARMLESS.test(sp("Rubus idaeus")))
        // passende Kurzfilter je Gruppe
        assertEquals(listOf(SpeciesQuick.POISONOUS, SpeciesQuick.EDIBLE), SpeciesQuick.entries.filter { it.availableFor(SpeciesFilter.FUNGI) })
        assertEquals(listOf(SpeciesQuick.DANGEROUS, SpeciesQuick.HARMLESS), SpeciesQuick.entries.filter { it.availableFor(SpeciesFilter.BIRDS) })
        assertEquals(4, SpeciesQuick.entries.count { it.availableFor(SpeciesFilter.ALL) })
        // Giftpilze aus Wikidata ergänzt
        assertTrue(all.count { it.group == "Pilz" && it.danger.isNotBlank() } > 100)
    }
}
