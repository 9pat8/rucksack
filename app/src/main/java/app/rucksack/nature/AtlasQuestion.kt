package app.rucksack.nature

/**
 * Erkennt Fragen wie «Welche giftigen Pflanzen gibt es in der Schweiz?» oder «Which snakes live in Italy?».
 * Dann bekommt die KI die passende Artenliste des Landes als Quelle.
 */
object AtlasQuestion {
    enum class Topic { DANGER, PLANTS, FUNGI, SNAKES, SPIDERS, BIRDS, INSECTS, MAMMALS, SEA, ANIMALS, ANY }

    data class Match(val regionId: String, val regionName: String, val topics: Set<Topic>)

    private val words: List<Pair<Regex, Topic>> = listOf(
        "giftig\\w*|gift|gefährlich\\w*|poison\\w*|venom\\w*|toxic|dangerous|deadly|tödlich\\w*" to Topic.DANGER,
        "pflanze\\w*|kräuter\\w*|kraut|beere\\w*|blume\\w*|bäume|baum|plants?|berr(y|ies)|herbs?|flowers?|trees?" to Topic.PLANTS,
        "pilz\\w*|schwamm\\w*|mushrooms?|fung(i|us)|toadstools?" to Topic.FUNGI,
        "schlange\\w*|viper\\w*|otter\\w*|reptil\\w*|snakes?|vipers?|adders?|reptiles?" to Topic.SNAKES,
        "spinne\\w*|zecke\\w*|skorpion\\w*|spiders?|ticks?|scorpions?" to Topic.SPIDERS,
        "vogel|vögel\\w*|birds?" to Topic.BIRDS,
        "insekt\\w*|käfer\\w*|wespe\\w*|biene\\w*|insects?|beetles?|wasps?|bees?" to Topic.INSECTS,
        "säugetier\\w*|mammals?" to Topic.MAMMALS,
        "qualle\\w*|haie?|meer\\w*|fische?|jellyfish|sharks?|fish|sea|marine" to Topic.SEA,
        "tier\\w*|animals?|wildlife" to Topic.ANIMALS,
        "arten|art|species|lebt|leben|vorkommen|kommt|vor|occur\\w*|live|lives|native" to Topic.ANY,
    ).map { (p, t) -> Regex("\\b($p)\\b", RegexOption.IGNORE_CASE) to t }

    /**
     * [regions]: Region-ID mit allen Namen (deutsch, englisch). Gibt null zurück, wenn kein Land
     * oder kein Natur-Thema in der Frage steht.
     */
    fun match(question: String, regions: List<Pair<String, List<String>>>): Match? {
        val topics = words.filter { it.first.containsMatchIn(question) }.map { it.second }.toSet()
        if (topics.isEmpty() || topics == setOf(Topic.ANY)) return null
        val q = question.lowercase()
        var best: Pair<String, String>? = null
        for ((id, names) in regions) {
            for (n in names) {
                if (n.length < 4) continue
                val ln = n.lowercase()
                val i = q.indexOf(ln)
                if (i < 0) continue
                val before = if (i == 0) ' ' else q[i - 1]
                val after = q.getOrElse(i + ln.length) { ' ' }
                // ganzes Wort (auch «Schweizer», «Italiens» zulassen)
                if (before.isLetter()) continue
                if (after.isLetter() && !(q.substring(i + ln.length).startsWith("s") || q.substring(i + ln.length).startsWith("er") || q.substring(i + ln.length).startsWith("n"))) continue
                if (best == null || n.length > best.second.length) best = id to n
            }
        }
        val b = best ?: return null
        return Match(b.first, b.second, topics - Topic.ANY)
    }

    /** Passt eine Art zu den Themen der Frage? */
    fun fits(s: Species, topics: Set<Topic>): Boolean {
        val groups = topics - Topic.DANGER
        val groupOk = groups.isEmpty() || groups.any { t ->
            when (t) {
                Topic.PLANTS -> s.group == "Pflanze"
                Topic.FUNGI -> s.group == "Pilz"
                Topic.SNAKES -> s.group == "Reptil"
                Topic.SPIDERS -> s.group == "Spinnentier"
                Topic.BIRDS -> s.group == "Vogel"
                Topic.INSECTS -> s.group == "Insekt"
                Topic.MAMMALS -> s.group == "Säugetier"
                Topic.SEA -> s.group == "Meerestier" || s.group == "Fisch"
                Topic.ANIMALS -> s.group != "Pflanze" && s.group != "Pilz"
                else -> true
            }
        }
        return groupOk && (Topic.DANGER !in topics || s.danger.isNotBlank())
    }
}
