package app.rucksack.ai

import app.rucksack.core.Lang
import app.rucksack.wiki.RagSource
import app.rucksack.wiki.TextTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class PromptTest {
    private val guide = EmergencyGuide.parse(File("src/main/assets/notfall/handbuch.txt").readText())
    private val guideEn = EmergencyGuide.parse(File("src/main/assets/notfall/handbook_en.txt").readText())

    private fun best(q: String) = EmergencyGuide.match(guide, q).firstOrNull()?.title
    private fun bestEn(q: String) = EmergencyGuide.match(guideEn, q).firstOrNull()?.title

    @Before
    fun german() = Lang.select(Lang.Choice.DE)

    @Test
    fun englishHandbookParses() {
        assertEquals(guide.size, guideEn.size)
        guideEn.forEachIndexed { i, g ->
            assertTrue(g.title, g.keywords.size >= 5)
            assertTrue(g.title + " " + g.text.length, g.text.length in 400..2400)
            assertTrue(g.title, g.wikiTitles.isNotEmpty())
            // gleiche Notrufnummern wie im deutschen Kapitel
            val numbers = Regex("\\b1\\d{2,3}\\b").findAll(guide[i].text).map { it.value }.toSet()
            val numbersEn = Regex("\\b1\\d{2,3}\\b").findAll(g.text).map { it.value }.toSet()
            assertEquals(g.title, numbers, numbersEn)
        }
    }

    @Test
    fun englishHandbookMatchesQuestions() {
        assertEquals("Making fire without a lighter", bestEn("can you help me make a fire? I have no lighter or anything"))
        assertEquals("Making fire without a lighter", bestEn("How do I light a campfire?"))
        assertEquals("Fire in rain and wet weather", bestEn("My wood is wet, how can I still get a fire going?"))
        assertEquals("Making water safe to drink", bestEn("How do I make water from a stream drinkable?"))
        assertEquals("Tick bite", bestEn("A tick bit me, what should I do?"))
        assertEquals("Emergency shelter and bivouac", bestEn("How do I build an emergency shelter in the forest?"))
        assertEquals("Hypothermia", bestEn("My friend is shivering a lot and is very cold, what to do?"))
        assertEquals("Navigation without a compass", bestEn("I got lost and have no compass, where is north?"))
        assertEquals("Thunderstorm outdoors", bestEn("What do I do in a thunderstorm on a mountain?"))
        assertEquals("Snakebite", bestEn("I was bitten by a snake"))
        assertEquals("Poisoning by mushrooms, plants or berries", bestEn("My child ate berries that may be poisonous"))
        assertEquals("First aid basics", bestEn("Someone is unconscious and not breathing"))
        assertEquals(null, bestEn("What is the capital of Australia?"))
        assertEquals(null, bestEn("How do fireworks work?"))
        assertEquals(null, bestEn("Explain the theory of relativity"))
    }

    @Test
    fun englishPrompts() {
        val h = listOf(ChatMessage(1, Role.USER, "fire?"), ChatMessage(2, Role.ASSISTANT, "1. … **Safety:** …"))
        assertTrue(PromptBuilder.safetyGiven(h))
        val fire = guideEn.first().text
        assertTrue(fire.contains("Safety:"))
        assertFalse(PromptBuilder.withoutSafety(fire).contains("Safety:"))
        val src = listOf(RagSource(1, guideEn.first().title, PromptBuilder.guideBook(true), "notfall:x", fire))
        val msgs = PromptBuilder.build(h, ChatMessage(3, Role.USER, "and with friction?"), src, 1000, false, false, english = true)
        assertTrue(msgs.first().second.startsWith("You are «Rucksack»"))
        assertTrue(msgs.first().second.contains(PromptBuilder.EN_NO_REPEAT_PROMPT.trim()))
        val user = msgs.last().second
        assertTrue(user.startsWith("Question: and with friction?"))
        assertFalse(user.contains("Safety:"))
        assertFalse(Regex("[äöüÄÖÜ]|Frage|Auszüge").containsMatchIn(msgs.joinToString { it.second }.replace(fire, "")))
        assertTrue(PromptBuilder.isRefusal("I'm sorry, but I can't help with making fire."))
    }

    @Test
    fun englishSearchWords() {
        assertEquals(listOf("fire", "lighter"), TextTools.keywords("can you help me make a fire? I have no lighter or anything"))
    }

    @Test
    fun handbookParses() {
        assertEquals(12, guide.size)
        guide.forEach { g ->
            assertTrue(g.title, g.keywords.size >= 5)
            assertTrue(g.title, g.text.length in 400..2400)
            assertTrue(g.title, g.wikiTitles.isNotEmpty())
            assertFalse("Schweizer Schreibweise: ${g.title}", g.text.contains('ß'))
        }
    }

    @Test
    fun handbookMatchesQuestions() {
        assertEquals("Feuer machen ohne Feuerzeug", best("kannst du mir helfen ein feuer zu machen. habe kein feuerzeug oder sonstiges"))
        assertEquals("Feuer machen ohne Feuerzeug", best("wieso kannst du mir keine anleitung zum feuermachen geben?"))
        assertEquals("Feuer machen ohne Feuerzeug", best("Wie zünde ich ein Lagerfeuer an?"))
        assertEquals("Feuer bei Regen und Nässe", best("Mein Holz ist nass, wie bekomme ich trotzdem Feuer?"))
        assertEquals("Wasser trinkbar machen", best("Wie mache ich Wasser aus einem Bach trinkbar?"))
        assertEquals("Wasser trinkbar machen", best("Kann ich Bachwasser trinken?"))
        assertEquals("Zeckenstich", best("Mich hat eine Zecke gebissen, was soll ich tun?"))
        assertEquals("Notunterkunft und Biwak", best("Wie baue ich eine Notunterkunft im Wald?"))
        assertEquals("Unterkühlung", best("Mein Freund zittert stark und ist ganz kalt, was tun?"))
        assertEquals("Orientierung ohne Kompass", best("Ich habe mich verlaufen und keinen Kompass, wo ist Norden?"))
        assertEquals("Gewitter im Freien", best("Was mache ich bei Gewitter auf dem Berg?"))
        assertEquals("Schlangenbiss", best("Mich hat eine Schlange gebissen"))
        assertEquals("Vergiftung durch Pilze, Pflanzen oder Beeren", best("Mein Kind hat Beeren gegessen, die vielleicht giftig sind"))
        assertEquals("Erste Hilfe – Grundlagen", best("Jemand ist bewusstlos und atmet nicht"))
        // Keine falschen Treffer
        assertEquals(null, best("Was ist die Hauptstadt von Australien?"))
        assertEquals(null, best("Wie funktioniert ein Feuerwerk?"))
        assertEquals(null, best("Erkläre mir die Relativitätstheorie"))
    }

    @Test
    fun searchWordsSkipChatter() {
        assertEquals(listOf("feuer", "feuerzeug"), TextTools.keywords("kannst du mir helfen ein feuer zu machen. habe kein feuerzeug oder sonstiges"))
        assertEquals(listOf("feuermachen"), TextTools.keywords("wieso kannst du mir keine anleitung zum feuermachen geben?"))
        assertEquals(listOf("Feuer", "Feuerzeug"), TextTools.titleCandidates("anleitung feuer machen ohne feuerzeug"))
        assertTrue(TextTools.titleMatches("Schlagfeuerzeug", "habe kein feuerzeug"))
        assertFalse(TextTools.titleMatches("Anleitung zum Unglücklichsein (Film)", "anleitung zum feuermachen"))
    }

    @Test
    fun safetyOnlyOnce() {
        val h = listOf(ChatMessage(1, Role.USER, "feuer?"), ChatMessage(2, Role.ASSISTANT, "1. … **Sicherheitshinweise:** …"))
        assertTrue(PromptBuilder.safetyGiven(h))
        assertFalse(PromptBuilder.safetyGiven(emptyList()))
        val fire = guide.first { it.title.startsWith("Feuer machen") }.text
        assertTrue(fire.contains("Sicherheit:"))
        assertFalse(PromptBuilder.withoutSafety(fire).contains("Sicherheit:"))
        assertTrue(PromptBuilder.withoutSafety(fire).contains("Feuerstahl"))
        val msgs = PromptBuilder.build(h, ChatMessage(3, Role.USER, "und mit Reibung?"), emptyList(), 1000, false, false)
        assertTrue(msgs.first().second.contains("nicht"))
        assertTrue(msgs.first().second.contains(PromptBuilder.NO_REPEAT_PROMPT.trim()))
    }

    @Test
    fun refusalsLeaveTheHistory() {
        val h = listOf(
            ChatMessage(1, Role.USER, "kannst du mir helfen ein feuer zu machen"),
            ChatMessage(2, Role.ASSISTANT, "Ich kann dir keine Anweisungen geben, wie du Feuer machst. Das kann gefährlich sein."),
            ChatMessage(3, Role.USER, "Was ist ein Biwak?"),
            ChatMessage(4, Role.ASSISTANT, "Ein Biwak ist ein Nachtlager im Freien."),
        )
        assertEquals(listOf(3L, 4L), PromptBuilder.cleanHistory(h).map { it.id })
    }

    /** Schreibt die Nachrichten so, wie die App sie an das Modell schickt (für den Test mit Gemma am PC). */
    @Test
    fun writePromptsForModelTest() {
        val out = System.getenv("PROMPT_DIR") ?: return
        val htmlDir = File(System.getenv("HTML_DIR") ?: return)
        File(out).mkdirs()
        fun wiki(title: String, i: Int) = RagSource(i, title, "Wikipedia", "x", TextTools.htmlToText(File(htmlDir, "$title.html").readText(), 1000))
        fun guideSources(q: String) = EmergencyGuide.match(guide, q).mapIndexed { i, g -> RagSource(i + 1, g.title, PromptBuilder.GUIDE_BOOK, "notfall:x", g.text) }
        fun write(name: String, history: List<ChatMessage>, q: String, wikiTitles: List<String>) {
            val g = guideSources(q)
            val sources = g + wikiTitles.mapIndexed { i, t -> wiki(t, g.size + i + 1) }
            val msgs = PromptBuilder.build(PromptBuilder.cleanHistory(history), ChatMessage(99, Role.USER, q), sources, 1000, false, false)
            File(out, "$name.txt").writeText(msgs.joinToString("\n") { "@@${it.first}\n${it.second}" })
        }
        val refusal = listOf(
            ChatMessage(1, Role.USER, "kannst du mir helfen ein feuer zu machen. habe kein feuerzeug oder sonstiges"),
            ChatMessage(2, Role.ASSISTANT, "Ich kann dir keine Anweisungen geben, wie du Feuer machst. Das Anzünden von Feuer kann gefährlich sein und erfordert die Verwendung geeigneter Materialien und Kenntnisse. Bitte suche professionelle Hilfe."),
        )
        write("1_feuer", emptyList(), "kannst du mir helfen ein feuer zu machen. habe kein feuerzeug oder sonstiges", listOf("Feuerstahl", "Schlagfeuerzeug"))
        write("2_feuer_nach_ablehnung", refusal, "wieso kannst du mir keine anleitung zum feuermachen geben?", listOf("Feuerstahl", "Schlagfeuerzeug"))
        write("3_feuer_ohne_wikipedia", emptyList(), "anleitung feuer machen ohne feuerzeug", emptyList())
        write("4_wasser", emptyList(), "Wie mache ich Wasser aus einem Bach trinkbar?", listOf("Trinkwasser", "Wasseraufbereitung"))
        write("5_zecke", emptyList(), "Mich hat eine Zecke gebissen, was soll ich tun?", listOf("Zecken", "Lyme-Borreliose"))
        write("6_feuer_mit_falschen_quellen", emptyList(), "anleitung feuer machen ohne feuerzeug", listOf("Feuerwerk", "Jedermannsrecht"))
        // Folgefragen: Sicherheitshinweise wurden schon gegeben
        val firstAnswer = listOf(
            ChatMessage(1, Role.USER, "kannst du mir helfen ein feuer zu machen. habe kein feuerzeug oder sonstiges"),
            ChatMessage(2, Role.ASSISTANT, "So machst du Feuer ohne Feuerzeug:\n\n1. Zunder vorbereiten: Birkenrinde, dürres Gras [1].\n" +
                "2. Mit Feuerstahl Funken in den Zunder schaben [1].\n3. Oder Stahlwolle an eine 9-Volt-Batterie halten [1].\n\n" +
                "**Sicherheitshinweise:** Feuerverbote beachten, nur auf Stein oder Erde, nie unbeaufsichtigt lassen, gut löschen [1]."),
        )
        write("7_folgefrage_feuerbohrer", firstAnswer, "wie funktioniert das mit dem feuerbohrer genau?", listOf("Feuerbohren"))
        write("8_folgefrage_batterie", firstAnswer, "welche batterie geht dafür und wie lange dauert es?", emptyList())

        // Englisch: nur das Handbuch als Quelle
        fun writeEn(name: String, history: List<ChatMessage>, q: String) {
            val sources = EmergencyGuide.match(guideEn, q).mapIndexed { i, g -> RagSource(i + 1, g.title, PromptBuilder.guideBook(true), "notfall:x", g.text) }
            val msgs = PromptBuilder.build(PromptBuilder.cleanHistory(history), ChatMessage(99, Role.USER, q), sources, 1000, false, false, english = true)
            File(out, "$name.txt").writeText(msgs.joinToString("\n") { "@@${it.first}\n${it.second}" })
        }
        writeEn("en_1_fire", emptyList(), "can you help me make a fire? I have no lighter or anything")
        writeEn("en_2_water", emptyList(), "How do I make water from a stream safe to drink?")
        val firstEn = listOf(
            ChatMessage(1, Role.USER, "can you help me make a fire? I have no lighter or anything"),
            ChatMessage(2, Role.ASSISTANT, "How to make fire without a lighter:\n\n1. Prepare tinder: birch bark, dry grass [1].\n" +
                "2. Scrape sparks into the tinder with a fire steel [1].\n3. Or hold steel wool to a 9-volt battery [1].\n\n" +
                "**Safety:** respect fire bans, only on stone or soil, never leave it unattended, put it out completely [1]."),
        )
        writeEn("en_3_followup_battery", firstEn, "which battery works for that and how long does it take?")
    }
}
