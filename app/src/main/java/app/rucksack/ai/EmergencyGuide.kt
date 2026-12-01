package app.rucksack.ai

/** Ein Kapitel des eingebauten Notfall-Handbuchs. */
data class GuideEntry(
    val title: String,
    val keywords: List<String>,
    val text: String,
    /** Passende Wikipedia-Artikel als Ergänzung */
    val wikiTitles: List<String> = emptyList(),
)

/**
 * Eingebautes Notfall-Handbuch (assets/notfall/handbuch.txt): kurze, geprüfte Texte zu Feuer, Wasser,
 * Notruf, Erster Hilfe usw. Die KI bekommt das passende Kapitel als Quelle, damit sie bei diesen Themen
 * nicht raten muss – auch ohne Wikipedia. Reines Kotlin.
 */
object EmergencyGuide {
    fun parse(src: String): List<GuideEntry> {
        val out = mutableListOf<GuideEntry>()
        var title: String? = null
        var keywords = emptyList<String>()
        var wiki = emptyList<String>()
        val body = StringBuilder()
        fun flush() {
            title?.let { out += GuideEntry(it, keywords, body.toString().trim(), wiki) }
            body.setLength(0)
            keywords = emptyList()
            wiki = emptyList()
        }
        for (line in src.lines()) {
            when {
                line.startsWith("# ") -> {
                    flush()
                    title = line.removePrefix("# ").trim()
                }
                line.startsWith("Stichwörter:") || line.startsWith("Keywords:") ->
                    keywords = line.substringAfter(':').split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                line.startsWith("Wikipedia:") ->
                    wiki = line.removePrefix("Wikipedia:").split(',').map { it.trim() }.filter { it.isNotEmpty() }
                else -> body.append(line).append('\n')
            }
        }
        flush()
        return out
    }

    private fun words(text: String): List<String> =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    /** Punkte, wie gut ein Kapitel zur Frage passt (0 = gar nicht). */
    fun score(entry: GuideEntry, question: String): Int {
        val ws = words(question)
        val q = question.lowercase()
        var score = 0
        for (k in entry.keywords) {
            score += when {
                k.contains(' ') -> if (q.contains(k)) 3 else 0
                ws.any { it == k } -> 3
                // zusammengesetzte Wörter: «Feuermachen», «Bachwasser»
                k.length >= 4 && ws.any { it.length > k.length && (it.startsWith(k) || it.endsWith(k)) } -> 2
                else -> 0
            }
        }
        return score
    }

    /** Die passendsten Kapitel, bestes zuerst. */
    fun match(entries: List<GuideEntry>, question: String, max: Int = 2): List<GuideEntry> {
        val scored = entries.map { it to score(it, question) }.filter { it.second >= 3 }.sortedByDescending { it.second }
        if (scored.isEmpty()) return emptyList()
        val best = scored.first().second
        return scored.filter { it.second * 4 >= best * 3 }.take(max).map { it.first }
    }
}
