package app.rucksack.nature

import android.content.Context
import app.rucksack.core.tr
import app.rucksack.maps.RegionDef
import app.rucksack.maps.continentLabel
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Wo welche Arten vorkommen: pro Land die Arten mit Beobachtungen seit 2000 (Daten: GBIF.org),
 * häufigste zuerst. Liegt als kleine Datei in der App, funktioniert also offline.
 */
class SpeciesRange private constructor(
    val regionIds: List<String>,
    private val perRegion: List<IntArray>,
    private val bits: LongArray,
    private val words: Int,
) {
    private val regionIndex = regionIds.withIndex().associate { it.value to it.index }

    /** Region-IDs (z.B. «CHE»), in denen die Art nachgewiesen ist */
    fun regionsOf(speciesIndex: Int): List<String> {
        if (speciesIndex < 0 || (speciesIndex + 1) * words > bits.size) return emptyList()
        val out = ArrayList<String>()
        for (w in 0 until words) {
            var v = bits[speciesIndex * words + w]
            while (v != 0L) {
                val b = java.lang.Long.numberOfTrailingZeros(v)
                out += regionIds[w * 64 + b]
                v = v and (v - 1)
            }
        }
        return out
    }

    /** Artindizes in einer Region, häufigste zuerst */
    fun speciesIn(regionId: String): IntArray = regionIndex[regionId]?.let { perRegion[it] } ?: IntArray(0)

    /** Zuschlag je Art für ein Land (siehe [Atlas.locationBonus]) */
    fun bonus(region: RegionDef, all: List<RegionDef>, n: Int): FloatArray {
        val b = FloatArray(n)
        for (r in all) {
            if (r.continent != region.continent || r.id == region.id) continue
            for (i in speciesIn(r.id)) if (i < n) b[i] = Atlas.CONTINENT_BONUS
        }
        for (i in speciesIn(region.id)) if (i < n) b[i] = Atlas.COUNTRY_BONUS
        return b
    }

    fun occursIn(speciesIndex: Int, regionId: String): Boolean {
        val r = regionIndex[regionId] ?: return false
        if (speciesIndex < 0) return false
        return bits[speciesIndex * words + r / 64] and (1L shl (r % 64)) != 0L
    }

    companion object {
        fun read(data: ByteArray, speciesCount: Int): SpeciesRange {
            val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            val magic = String(data, 0, 4, Charsets.US_ASCII)
            require(magic == "RKRG") { "Ungültige Verbreitungsdaten" }
            b.position(4)
            // Version 1: Artindex mit 2 Bytes, Version 2: mit 3 Bytes (mehr als 65 000 Arten)
            val version = b.short.toInt()
            require(version == 1 || version == 2)
            val n = b.short.toInt() and 0xFFFF
            val ids = ArrayList<String>(n)
            val lists = ArrayList<IntArray>(n)
            repeat(n) {
                val len = b.get().toInt() and 0xFF
                val id = ByteArray(len)
                b.get(id)
                ids += String(id, Charsets.US_ASCII)
                val count = b.int
                val arr = IntArray(count)
                if (version == 1) {
                    for (k in 0 until count) arr[k] = b.short.toInt() and 0xFFFF
                } else {
                    for (k in 0 until count) {
                        val lo = b.short.toInt() and 0xFFFF
                        val hi = b.get().toInt() and 0xFF
                        arr[k] = lo or (hi shl 16)
                    }
                }
                lists += arr
            }
            val words = (n + 63) / 64
            val bits = LongArray(speciesCount * words)
            lists.forEachIndexed { r, arr ->
                for (sp in arr) {
                    if (sp < speciesCount) bits[sp * words + r / 64] = bits[sp * words + r / 64] or (1L shl (r % 64))
                }
            }
            return SpeciesRange(ids, lists, bits, words)
        }
    }
}

/** Artenliste und Verbreitung, bei Bedarf geladen (ohne die grossen Bilddaten der Arterkennung). */
class Atlas(private val ctx: Context, private val regions: () -> List<RegionDef>) {
    @Volatile
    private var loaded: Pair<List<Species>, SpeciesRange>? = null

    /** Lädt beim ersten Aufruf (ca. eine halbe Sekunde) – nicht im UI-Thread aufrufen. */
    @Synchronized
    fun data(): Pair<List<Species>, SpeciesRange> = loaded ?: run {
        val list = ctx.assets.open("nature/species.tsv").bufferedReader().use { SpeciesTable.readList(it) }
        val range = SpeciesRange.read(ctx.assets.open("nature/range.bin").use { it.readBytes() }, list.size)
        (list to range).also { loaded = it }
    }

    val species: List<Species> get() = data().first
    val range: SpeciesRange get() = data().second

    fun byScientific(name: String): Species? = species.firstOrNull { it.scientific.equals(name, ignoreCase = true) }

    fun regionById(id: String): RegionDef? = regions().firstOrNull { it.id == id }

    /** Land an einer Stelle (für «Was lebt hier?») */
    fun regionAt(lon: Double, lat: Double): RegionDef? = regions().firstOrNull { it.area.contains(lon, lat) }

    fun regionsOf(s: Species): List<RegionDef> {
        val ids = range.regionsOf(s.index).toSet()
        return regions().filter { it.id in ids }
    }

    /** Arten in einem Land, häufigste zuerst; optional nur eine Gruppe oder nur gefährliche */
    fun speciesIn(regionId: String, filter: (Species) -> Boolean = { true }): List<Species> {
        val all = species
        return range.speciesIn(regionId).asSequence().map { all[it] }.filter(filter).toList()
    }

    private var bonusCache: Pair<String, FloatArray>? = null

    /**
     * Zuschlag für die Arterkennung: Arten, die im Land des Fotos nachgewiesen sind, werden bevorzugt,
     * Arten des gleichen Kontinents etwas weniger. So verwechselt die App eine Schweizer Pflanze nicht mit
     * einer ähnlichen aus Australien, erkennt aber auf Reisen trotzdem fremde Arten.
     */
    @Synchronized
    fun locationBonus(region: RegionDef): FloatArray {
        bonusCache?.let { if (it.first == region.id) return it.second }
        val b = range.bonus(region, regions(), species.size)
        bonusCache = region.id to b
        return b
    }

    /** Kurztext zur Verbreitung, z.B. für die KI: «Nachgewiesen in 34 Ländern – Europa: Schweiz, …» */
    fun summary(s: Species, maxPerContinent: Int = 8): String {
        val rs = regionsOf(s)
        if (rs.isEmpty()) return tr("Keine Nachweise in den Verbreitungsdaten.", "No records in the distribution data.")
        val byContinent = rs.groupBy { it.continent }.toList().sortedByDescending { it.second.size }
        val parts = byContinent.joinToString("; ") { (c, list) ->
            val names = list.map { it.displayName }.sorted()
            continentLabel(c) + ": " + names.take(maxPerContinent).joinToString(", ") +
                if (names.size > maxPerContinent) tr(" und ${names.size - maxPerContinent} weitere", " and ${names.size - maxPerContinent} more") else ""
        }
        return tr("Nachgewiesen in ${rs.size} Ländern – ", "Recorded in ${rs.size} countries – ") + parts
    }

    companion object {
        const val COUNTRY_BONUS = 3.0f
        const val CONTINENT_BONUS = 1.5f
    }
}
