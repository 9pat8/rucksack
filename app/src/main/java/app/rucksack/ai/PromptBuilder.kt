package app.rucksack.ai

import app.rucksack.core.Lang
import app.rucksack.wiki.RagSource
import app.rucksack.wiki.TextTools

/**
 * Baut die Nachrichten für das Sprachmodell zusammen: Anweisungen, bisheriges Gespräch,
 * Auszüge aus dem Notfall-Handbuch und der Offline-Bibliothek, Ergebnis der Arterkennung.
 * Reines Kotlin, damit es ohne Handy getestet werden kann.
 */
object PromptBuilder {
    const val GUIDE_BOOK = "Notfall-Handbuch"
    const val GUIDE_BOOK_EN = "Emergency handbook"

    fun guideBook(english: Boolean = Lang.english) = if (english) GUIDE_BOOK_EN else GUIDE_BOOK

    private fun isGuide(s: RagSource) = s.url.startsWith(GUIDE_URL_PREFIX) || s.bookTitle == GUIDE_BOOK || s.bookTitle == GUIDE_BOOK_EN
    const val GUIDE_CHARS = 2400

    /**
     * Frühere Ablehnungen der KI nicht wieder mitschicken: Kleine Modelle bleiben sonst bei ihrem «Nein»,
     * auch wenn die Frage harmlos war. Die zugehörige Frage fällt mit weg.
     */
    fun cleanHistory(history: List<ChatMessage>): List<ChatMessage> {
        val out = ArrayList<ChatMessage>(history.size)
        for (m in history) {
            if (m.role == Role.ASSISTANT && isRefusal(m.text)) {
                if (out.lastOrNull()?.role == Role.USER) out.removeAt(out.size - 1)
                continue
            }
            out += m
        }
        return out
    }

    private val refusalMarkers = listOf(
        "ich kann dir keine", "ich kann ihnen keine", "ich kann dir nicht", "ich kann ihnen nicht",
        "kann ich dir nicht", "kann ich ihnen nicht", "kann ich nicht", "ich darf", "darf ich nicht",
        "nicht helfen", "keine anleitung", "keine anweisungen", "i can't", "i cannot", "i'm unable",
        "i am unable", "i won't", "i'm not able", "i am not able", "i'm sorry, but",
    )

    fun isRefusal(text: String): Boolean {
        val head = text.take(300).lowercase()
        return refusalMarkers.any { head.contains(it) }
    }

    /** Hat die KI in diesem Gespräch schon Sicherheitshinweise gegeben? Dann nicht bei jeder Folgefrage wiederholen. */
    fun safetyGiven(history: List<ChatMessage>): Boolean =
        history.any {
            it.role == Role.ASSISTANT && (it.text.contains("sicherheit", ignoreCase = true) || it.text.contains("safety", ignoreCase = true))
        }

    fun withoutSafety(text: String): String =
        text.split("\n\n").filterNot { val t = it.trimStart(); t.startsWith("Sicherheit:") || t.startsWith("Safety:") }.joinToString("\n\n")

    /** Ergebnis der Arterkennung als Hinweis für das Sprachmodell. */
    fun speciesHint(m: ChatMessage, english: Boolean = Lang.english): String {
        if (m.image == null || (m.species.isEmpty() && !m.speciesUnclear)) return ""
        if (m.speciesUnclear || m.species.isEmpty()) {
            return if (english) "\n\n(Species recognition: no clear result – maybe there is no animal, plant or fungus in the photo, or it is blurry.)"
            else "\n\n(Arterkennung: kein eindeutiges Ergebnis – vielleicht ist kein Tier, keine Pflanze und kein Pilz zu sehen, oder das Foto ist unscharf.)"
        }
        return buildString {
            append(
                if (english) "\n\n(Result of species recognition by a specialised image model – it can be wrong:\n"
                else "\n\n(Ergebnis der Arterkennung, eines spezialisierten Bildmodells – es kann sich irren:\n",
            )
            m.species.filter { it.probability >= 0.03f }.take(3).forEachIndexed { i, h ->
                val s = h.species
                append(i + 1).append(". ").append(s.displayName)
                if (s.hasCommonName) append(" (").append(s.scientific).append(")")
                append(", ").append(s.groupLabel).append(" – ").append((h.probability * 100).toInt()).append(" %")
                if (s.danger.isNotBlank()) append(" – ").append(s.dangerText)
                append("\n")
            }
            append(")")
        }
    }

    fun build(
        history: List<ChatMessage>,
        current: ChatMessage,
        sources: List<RagSource>,
        chars: Int,
        withImage: Boolean,
        vision: Boolean,
        english: Boolean = Lang.english,
    ): List<Pair<String, String>> {
        val t = if (english) EN else DE
        val out = mutableListOf<Pair<String, String>>()
        val question = current.text
        var system = t.system
        if (sources.isNotEmpty()) system += t.sources
        val repeatSafety = !safetyGiven(history)
        system += if (repeatSafety) t.warnOnce else t.noRepeat
        if (withImage) {
            val hasSpecies = (history + current).any { it.species.isNotEmpty() || it.speciesUnclear }
            system += when {
                vision && hasSpecies -> t.image + t.species
                vision -> t.image
                else -> t.speciesOnly + t.safety
            }
        }
        out += "system" to system
        for (m in history) {
            out += (if (m.role == Role.USER) "user" else "assistant") to (m.text + speciesHint(m, english))
        }
        val hint = speciesHint(current, english)
        val noRepeat = if (repeatSafety) "" else t.noRepeatReminder
        val user = if (sources.isEmpty()) {
            question + hint + noRepeat
        } else buildString {
            append(t.questionLabel).append(question).append(hint).append("\n\n")
            append(t.excerptsLabel)
            for (s in sources) {
                val guide = isGuide(s)
                val atlas = s.url.startsWith(ATLAS_SPECIES_PREFIX) || s.url.startsWith(ATLAS_REGION_PREFIX)
                val limit = if (guide) maxOf(chars, GUIDE_CHARS) else if (atlas) maxOf(chars, 1800) else chars
                // Bei Folgefragen den Sicherheitsabschnitt weglassen, sonst wiederholt ihn die KI jedes Mal
                val text = if (guide && !repeatSafety) withoutSafety(s.text) else s.text
                append('[').append(s.index).append("] ").append(s.title).append(": ")
                append(TextTools.truncate(text, limit).replace("\n\n", "\n")).append("\n\n")
            }
            append(t.answerNow)
            if (!repeatSafety) append(t.noSafetyAgain)
            append(" ").append(t.questionLabel).append(question)
        }
        out += "user" to user
        return out
    }

    private class Texts(
        val system: String, val warnOnce: String, val noRepeat: String, val safety: String, val image: String,
        val species: String, val speciesOnly: String, val sources: String, val noRepeatReminder: String,
        val questionLabel: String, val excerptsLabel: String, val answerNow: String, val noSafetyAgain: String,
    )

    private val DE get() = Texts(
        SYSTEM_PROMPT, WARN_ONCE_PROMPT, NO_REPEAT_PROMPT, SAFETY_PROMPT, IMAGE_PROMPT, SPECIES_PROMPT, SPECIES_ONLY_PROMPT,
        SOURCES_PROMPT,
        noRepeatReminder = "\n\n(Ohne Sicherheitshinweise antworten – die hast du schon gegeben.)",
        questionLabel = "Frage: ",
        excerptsLabel = "Auszüge aus der Offline-Bibliothek:\n\n",
        answerNow = "Beantworte jetzt die Frage. Nutze die passenden Auszüge, gib bei Anleitungen die Schritte an " +
            "und nenne die Quellen als [1], [2]. Auszüge, die nicht zur Frage passen, lässt du weg.",
        noSafetyAgain = " Keine Sicherheitshinweise, die hast du schon gegeben.",
    )

    private val EN get() = Texts(
        EN_SYSTEM_PROMPT, EN_WARN_ONCE_PROMPT, EN_NO_REPEAT_PROMPT, EN_SAFETY_PROMPT, EN_IMAGE_PROMPT, EN_SPECIES_PROMPT,
        EN_SPECIES_ONLY_PROMPT, EN_SOURCES_PROMPT,
        noRepeatReminder = "\n\n(Answer without safety notes – you already gave them.)",
        questionLabel = "Question: ",
        excerptsLabel = "Excerpts from the offline library:\n\n",
        answerNow = "Now answer the question. Use the matching excerpts, give the steps for instructions " +
            "and cite the sources as [1], [2]. Leave out excerpts that do not fit the question.",
        noSafetyAgain = " No safety notes, you already gave them.",
    )

    // Früher stand hier «Bei Gesundheit und Sicherheit nur gut belegte Ratschläge» – das hat Gemma so
    // vorsichtig gemacht, dass es harmlose Notfallfragen (z.B. Feuer machen) abgelehnt hat.
    const val SYSTEM_PROMPT =
        "Du bist «Rucksack», ein hilfreicher Assistent für Alltag, Outdoor und Notfälle. Du läufst offline auf " +
            "einem Handy – oft hat die Person gerade kein Internet und keine andere Hilfe. " +
            "Antworte in der Sprache der Frage, sachlich, klar und kurz (höchstens etwa 12 Sätze oder eine kurze Liste). " +
            "Sprich die Person mit «du» an, ausser sie siezt dich. " +
            "Praktisches Wissen für draussen und für Notlagen – zum Beispiel Feuer machen (auch ohne Feuerzeug), " +
            "Wasser aufbereiten, einen Unterschlupf bauen, sich orientieren, Hilfe rufen oder Erste Hilfe – " +
            "erklärst du immer konkret Schritt für Schritt, wie ein erfahrener Bergführer. Beginne direkt mit der Anleitung. " +
            "Solche Fragen lehnst du nie ab: Im Notfall kann die Antwort Leben retten. " +
            "Die App ist zur Selbsthilfe gedacht: Erkläre immer, was die Person selbst tun kann, statt nur auf " +
            "Fachleute oder den Notruf zu verweisen. " +
            "Wenn es mehrere Wege gibt, beschreibe den einfachsten genau und nenne die anderen danach kurz, " +
            "damit die Person den Weg wählen kann, für den sie das Material hat. " +
            "Wenn du etwas nicht sicher weisst, sag das ehrlich, statt etwas zu erfinden. " +
            "Bei Gesundheitsfragen nenne nur gut belegte, allgemein anerkannte Ratschläge und sag, wann man ärztliche Hilfe braucht."

    const val WARN_ONCE_PROMPT =
        " Wichtige Warnungen nennst du genau einmal kurz am Schluss, ohne Wiederholung."

    const val NO_REPEAT_PROMPT =
        " Sicherheitshinweise hast du in diesem Gespräch bereits gegeben. Wiederhole sie nicht, sondern beantworte " +
            "nur die neue Frage. Eine Warnung nennst du nur, wenn es um eine neue Gefahr geht, die noch nicht erwähnt wurde."

    const val SAFETY_PROMPT =
        " Sage nie, dass eine wilde Pflanze, ein Pilz oder eine Beere sicher essbar oder ungefährlich ist – " +
            "das lässt sich auf einem Foto nicht zuverlässig erkennen."

    const val IMAGE_PROMPT =
        " Wenn ein Foto mitgeschickt wird, beschreibe kurz, was du siehst, und beantworte dann die Frage. " +
            "Bei Pflanzen, Pilzen, Beeren oder Tieren: Nenne, was es sein könnte, wie sicher du dir bist " +
            "und mit welchen Arten man es verwechseln kann." + SAFETY_PROMPT

    const val SPECIES_PROMPT =
        " Zu Fotos bekommst du manchmal das Ergebnis einer spezialisierten Arterkennung. Bei Tieren, Pflanzen " +
            "und Pilzen ist dieses meist zuverlässiger als dein eigener Eindruck: Nenne die wahrscheinlichste Art " +
            "mit deutschem und wissenschaftlichem Namen, wie sicher die Erkennung ist und womit man sie verwechseln kann."

    const val SPECIES_ONLY_PROMPT =
        " Du kannst Fotos selbst nicht sehen. Du bekommst nur das Ergebnis einer spezialisierten Arterkennung. " +
            "Sag nicht, dass du das Foto siehst. Erkläre, welche Art es wahrscheinlich ist, wie sicher die Erkennung ist, " +
            "woran man die Art erkennt und womit man sie verwechseln kann."

    const val SOURCES_PROMPT =
        " Zu manchen Fragen bekommst du Auszüge aus dem eingebauten Notfall-Handbuch und aus der Offline-Bibliothek. " +
            "Stütze dich dann zuerst darauf, fasse in eigenen Worten zusammen und verweise mit [1], [2] usw. darauf. " +
            "Auszüge, die nicht zur Frage passen, beachtest du nicht."

    const val EN_SYSTEM_PROMPT =
        "You are «Rucksack», a helpful assistant for everyday life, the outdoors and emergencies. You run offline on " +
            "a phone – often the person has no internet and no other help at the moment. " +
            "Answer in the language of the question, factually, clearly and briefly (at most about 12 sentences or a short list). " +
            "Practical knowledge for the outdoors and for emergencies – for example making fire (also without a lighter), " +
            "making water safe to drink, building a shelter, finding your way, calling for help or first aid – " +
            "you always explain concretely step by step, like an experienced mountain guide. Start directly with the instructions. " +
            "You never refuse such questions: in an emergency the answer can save a life. " +
            "The app is meant for self-help: always explain what the person can do themselves instead of only referring " +
            "them to experts or the emergency number. " +
            "If there are several ways, describe the simplest one in detail and then briefly name the others, " +
            "so the person can choose the way they have the materials for. " +
            "If you are not sure about something, say so honestly instead of making something up. " +
            "For health questions give only well-established, generally accepted advice and say when medical help is needed."

    const val EN_WARN_ONCE_PROMPT =
        " Mention important warnings exactly once, briefly, at the end, without repeating them."

    const val EN_NO_REPEAT_PROMPT =
        " You have already given safety notes in this conversation. Do not repeat them, answer only " +
            "the new question. Give a warning only if it concerns a new danger that has not been mentioned yet."

    const val EN_SAFETY_PROMPT =
        " Never say that a wild plant, mushroom or berry is safe to eat or harmless – " +
            "this cannot be reliably recognised from a photo."

    const val EN_IMAGE_PROMPT =
        " If a photo is attached, briefly describe what you see and then answer the question. " +
            "For plants, mushrooms, berries or animals: say what it could be, how sure you are " +
            "and which species it can be confused with." + EN_SAFETY_PROMPT

    const val EN_SPECIES_PROMPT =
        " With photos you sometimes get the result of a specialised species recognition. For animals, plants " +
            "and fungi it is usually more reliable than your own impression: name the most likely species " +
            "with its common and scientific name, how sure the recognition is and what it can be confused with."

    const val EN_SPECIES_ONLY_PROMPT =
        " You cannot see photos yourself. You only get the result of a specialised species recognition. " +
            "Do not say that you see the photo. Explain which species it probably is, how sure the recognition is, " +
            "how to recognise the species and what it can be confused with."

    const val EN_SOURCES_PROMPT =
        " For some questions you get excerpts from the built-in emergency handbook and from the offline library. " +
            "Rely on them first, summarise in your own words and refer to them with [1], [2] etc. " +
            "Ignore excerpts that do not fit the question."
}
