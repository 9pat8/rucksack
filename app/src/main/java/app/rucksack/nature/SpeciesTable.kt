package app.rucksack.nature

import app.rucksack.core.tr

import java.io.BufferedReader
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.sqrt

data class Species(
    val scientific: String,
    val german: String,
    val english: String,
    val group: String,      // Pflanze, Pilz, Vogel, Insekt …
    val inatId: Long,
    val danger: String,     // kurzer Warnhinweis, leer wenn keiner bekannt
    val dangerEn: String = "",
    /** Position in der Artenliste (für die Verbreitung) */
    val index: Int = -1,
    /** Teile davon werden gegessen (Wikidata, geprüft gegen die Warnhinweise) – nicht: ungefährlich zu essen */
    val edible: Boolean = false,
    /** Essbare Produkte je Sprache, z.B. «de=Himbeere|en=raspberry» */
    val foods: String = "",
) {
    /** Name in der gewählten Sprache, sonst der wissenschaftliche */
    val displayName: String
        get() = if (app.rucksack.core.Lang.english) english.ifBlank { scientific }.replaceFirstChar { it.uppercase() }
        else german.ifBlank { scientific }

    val hasCommonName: Boolean get() = (if (app.rucksack.core.Lang.english) english else german).isNotBlank()

    val groupLabel: String get() = tr(group, GROUP_EN[group] ?: group)

    val dangerText: String get() = tr(danger, dangerEn.ifBlank { danger })

    val edibleRisk: Boolean get() = group == "Pflanze" || group == "Pilz"

    /** Tier (alles ausser Pflanzen und Pilzen) */
    val isAnimal: Boolean get() = !edibleRisk

    /** Was gegessen wird, in der gewählten Sprache (sonst englisch); leer wenn unbekannt */
    val foodName: String
        get() {
            if (foods.isEmpty()) return ""
            val map = foods.split('|').associate { it.substringBefore('=') to it.substringAfter('=') }
            val name = map[app.rucksack.core.Lang.code] ?: map["en"] ?: ""
            return if (name.equals(displayName, ignoreCase = true)) "" else name
        }

    companion object {
        private val GROUP_EN = mapOf(
            "Pflanze" to "Plant", "Pilz" to "Fungus", "Vogel" to "Bird", "Säugetier" to "Mammal", "Reptil" to "Reptile",
            "Amphibie" to "Amphibian", "Insekt" to "Insect", "Spinnentier" to "Arachnid", "Weichtier" to "Mollusc", "Fisch" to "Fish",
            "Meerestier" to "Marine animal",
        )
    }
}

data class SpeciesHit(val species: Species, val probability: Float, val similarity: Float)

data class Ranking(
    val hits: List<SpeciesHit>,
    val bestSimilarity: Float,
    /** Land, dessen Arten bevorzugt wurden (Anzeige) */
    val region: String? = null,
) {
    val top: SpeciesHit? get() = hits.firstOrNull()

    /** Kein eindeutiges Ergebnis: unscharf, kein Lebewesen oder eine Art, die das Modell nicht kennt. */
    val unclear: Boolean get() = (top?.probability ?: 0f) < UNCLEAR_BELOW

    val verdict: String
        get() {
            val p = top?.probability ?: 0f
            return when {
                p >= 0.85f -> tr("Ziemlich sicher", "Quite sure")
                p >= 0.5f -> tr("Wahrscheinlich", "Likely")
                p >= UNCLEAR_BELOW -> tr("Unsicher – vergleiche die Vorschläge", "Unsure – compare the suggestions")
                else -> tr("Kein eindeutiges Ergebnis", "No clear result")
            }
        }

    companion object {
        const val UNCLEAR_BELOW = 0.25f
    }
}

/**
 * Die Artenliste mit den vorberechneten Text-Embeddings von BioCLIP 2 (rund 90 000 Arten weltweit,
 * aus iNaturalist). Ein Foto wird mit allen Arten verglichen; häufig beobachtete
 * Arten bekommen dabei einen kleinen Vorsprung, weil man ihnen schlicht öfter begegnet.
 */
class SpeciesTable private constructor(
    val size: Int,
    val dim: Int,
    private val scale: FloatArray,
    private val prior: FloatArray,
    /** int8-Vektoren, eine Zeile pro Art. Auf dem Handy direkt aus der App-Datei eingeblendet (kein Speicher im Java-Heap). */
    private val data: java.nio.ByteBuffer,
    val species: List<Species>,
) {
    /**
     * [bonus]: Zuschlag je Art, z.B. für Arten, die im Land des Fotos vorkommen (siehe [Atlas.locationBonus]).
     */
    fun rank(embedding: FloatArray, topK: Int = 5, priorWeight: Float = PRIOR_WEIGHT, bonus: FloatArray? = null): Ranking {
        require(embedding.size == dim)
        var norm = 0f
        for (v in embedding) norm += v * v
        norm = sqrt(norm).coerceAtLeast(1e-6f)
        val e = FloatArray(dim) { embedding[it] / norm }

        val logits = FloatArray(size)
        val sims = FloatArray(size)
        var best = Float.NEGATIVE_INFINITY
        var bestSim = -1f
        val row = ByteArray(dim)
        val buf = data.duplicate()
        buf.position(0)
        for (i in 0 until size) {
            buf.get(row)
            var acc = 0f
            for (k in 0 until dim) acc += row[k] * e[k]
            val sim = acc * scale[i]
            sims[i] = sim
            val l = LOGIT_SCALE * sim + priorWeight * prior[i] + (bonus?.get(i) ?: 0f)
            logits[i] = l
            if (l > best) best = l
            if (sim > bestSim) bestSim = sim
        }
        var sum = 0.0
        for (i in 0 until size) sum += exp((logits[i] - best).toDouble())

        // die besten topK heraussuchen
        val idx = IntArray(topK) { -1 }
        for (i in 0 until size) {
            val l = logits[i]
            var pos = topK
            while (pos > 0 && (idx[pos - 1] < 0 || logits[idx[pos - 1]] < l)) pos--
            if (pos < topK) {
                for (k in topK - 1 downTo pos + 1) idx[k] = idx[k - 1]
                idx[pos] = i
            }
        }
        val hits = idx.filter { it >= 0 }.map { i ->
            SpeciesHit(species[i], (exp((logits[i] - best).toDouble()) / sum).toFloat(), sims[i])
        }
        return Ranking(hits, bestSim)
    }

    fun byName(scientific: String): Species? = species.firstOrNull { it.scientific == scientific }

    companion object {
        const val LOGIT_SCALE = 100f
        const val PRIOR_WEIGHT = 0.5f

        fun read(emb: InputStream, tsv: BufferedReader): SpeciesTable =
            read(ByteBuffer.wrap(emb.readBytes()), tsv)

        /** Aus einem Puffer, z.B. der eingeblendeten Datei (FileChannel.map) – die Vektoren werden nicht kopiert. */
        fun read(emb: ByteBuffer, tsv: BufferedReader): SpeciesTable {
            val hb = emb.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            val head = ByteArray(4)
            hb.get(head)
            require(String(head, Charsets.US_ASCII) == "RKEM") { "Ungültige Artenliste" }
            val version = hb.int
            val n = hb.int
            val d = hb.int
            require(version == 1 && n > 0 && d > 0)
            val scale = FloatArray(n)
            val prior = FloatArray(n)
            hb.asFloatBuffer().get(scale)
            hb.position(hb.position() + 4 * n)
            hb.asFloatBuffer().get(prior)
            hb.position(hb.position() + 4 * n)
            val data = hb.slice()
            require(data.remaining() >= n * d) { "Artenliste ist unvollständig" }

            val list = readList(tsv)
            require(list.size == n) { "Artenliste passt nicht zusammen (${list.size} statt $n)" }
            return SpeciesTable(n, d, scale, prior, data, list)
        }

        /** Nur die Namensliste (ohne die grossen Bildvektoren), z.B. für die Artenliste eines Landes. */
        fun readList(tsv: BufferedReader): List<Species> {
            val list = ArrayList<Species>(43_000)
            tsv.forEachLine { line ->
                if (line.isBlank()) return@forEachLine
                val c = line.split('\t')
                list += Species(
                    scientific = c[0],
                    german = c.getOrElse(1) { "" },
                    english = c.getOrElse(2) { "" },
                    group = c.getOrElse(3) { "" },
                    inatId = c.getOrElse(4) { "0" }.toLongOrNull() ?: 0,
                    danger = c.getOrElse(5) { "" },
                    dangerEn = c.getOrElse(6) { "" },
                    index = list.size,
                    edible = c.getOrElse(7) { "" } == "e",
                    foods = c.getOrElse(8) { "" },
                )
            }
            return list
        }
    }
}

/** Namen, unter denen ein Wikipedia-Artikel zur Art stehen kann – zuerst der wissenschaftliche. */
fun speciesNames(s: Species, english: Boolean): List<String> =
    if (english) listOf(s.scientific, s.english.replaceFirstChar { it.uppercase() }) else listOf(s.scientific, s.german)
