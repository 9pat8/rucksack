package app.rucksack.wiki

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class TextToolsTest {

    @Test
    fun keywordsDropStopwords() {
        assertEquals(listOf("reinige", "Wasser", "Trinken"), TextTools.keywords("Wie reinige ich Wasser zum Trinken?"))
        assertEquals(listOf("hilft", "Bienenstich"), TextTools.keywords("Was hilft bei einem Bienenstich?"))
        assertEquals(listOf("Hauptstadt", "Schweiz"), TextTools.keywords("Was ist die Hauptstadt der Schweiz?"))
    }

    @Test
    fun queryVariantsGoFromStrictToBroad() {
        val v = TextTools.queryVariants("Wie reinige ich Wasser zum Trinken?")
        assertEquals("reinige Wasser Trinken", v.first())
        assertTrue(v.contains("Trinken Wasser"))
        val b = TextTools.queryVariants("Was hilft bei einem Bienenstich?")
        assertTrue("Wildcard fehlt: $b", b.contains("Bienen*"))
    }

    @Test
    fun stripThinking() {
        assertEquals("Antwort", TextTools.stripThinking("<think>bla bla</think>\n\nAntwort"))
        assertEquals("", TextTools.stripThinking("<think>noch am Denken"))
        assertEquals("Hallo", TextTools.stripThinking("Hallo"))
    }

    @Test
    fun htmlToTextSimple() {
        val html = """
            <html><head><title>T</title><style>.x{}</style></head><body>
            <h1>Bern</h1><p>Bern ist die <b>Bundesstadt</b> der Schweiz.<sup>[1]</sup></p>
            <table><tr><td>Tabelle</td></tr></table>
            <p>Sie liegt an der Aare &amp; hat viele Brunnen.</p><script>var x=1;</script>
            </body></html>
        """.trimIndent()
        val t = TextTools.htmlToText(html, 500)
        assertTrue(t, t.contains("Bern ist die Bundesstadt der Schweiz."))
        assertTrue(t.contains("Aare & hat"))
        assertFalse(t.contains("Tabelle"))
        assertFalse(t.contains("var x"))
        assertFalse(t.contains("[1]"))
    }

    @Test
    fun truncateAtSentence() {
        val s = "Erster Satz ist hier. Zweiter Satz ist auch da. Dritter Satz kommt noch."
        assertEquals("Erster Satz ist hier. Zweiter Satz ist auch da.", TextTools.truncate(s, 55))
    }

    /** Mit echtem Artikel aus einer ZIM-Datei, falls lokal vorhanden. */
    @Test
    fun realArticle() {
        val f = File("/home/claude/testdata/html/trinkwasser_klexikon.html")
        assumeTrue(f.exists())
        val t = TextTools.htmlToText(f.readText(), 1000)
        println("---- Trinkwasser (${t.length} Zeichen) ----\n$t\n----")
        assertTrue(t.length > 300)
        assertFalse(t.contains("<"))
    }

    @Test
    fun catalogParse() {
        val f = File("/tmp/catalog_sample.xml")
        assumeTrue(f.exists())
        val page = KiwixCatalog.parse(f.readText())
        assertTrue(page.total > 0)
        assertEquals(3, page.entries.size)
        val e = page.entries.first()
        println(page.entries.joinToString("\n"))
        assertTrue(e.downloadUrl.endsWith(".zim"))
        assertTrue(e.sizeBytes > 1_000_000)
        assertEquals("deu", e.language)
        assertTrue(e.fileName.startsWith("wikipedia_de_all"))
    }

    @Test
    fun catalogUrl() {
        val u = KiwixCatalog.buildUrl("Medizin Hilfe", "deu", "wikipedia", 0, 40)
        assertEquals("https://opds.library.kiwix.org/catalog/v2/entries?count=40&start=0&lang=deu&category=wikipedia&q=Medizin+Hilfe", u)
        assertEquals("wikipedia_de_all_mini", Recommendations.baseOf("wikipedia_de_all_mini_2026-10.zim"))
        assertEquals("gutenberg_de_all", Recommendations.baseOf("gutenberg_de_all_2026-11e.zim"))
        assertEquals("zimgit-water_en", Recommendations.baseOf("zimgit-water_en_2024-08.zim"))
    }

    /** Alle empfohlenen Werke müssen im Katalog zu finden sein (nur mit LIVE_TESTS=1). */
    @Test
    fun recommendationsExistInCatalog() {
        assumeTrue(System.getenv("LIVE_TESTS") == "1")
        val missing = mutableListOf<String>()
        for (g in Recommendations.groups) for (r in g.items) {
            val entries = KiwixCatalog.fetchByName(r.name)
            val pick = r.flavours.firstNotNullOfOrNull { f -> entries.firstOrNull { it.flavour == f } }
            if (pick == null) missing += "${r.name} ${r.flavours} -> ${entries.map { it.flavour }}"
            else println("${g.title}: ${r.title} -> ${pick.fileName} (${pick.sizeBytes / 1_000_000} MB)")
        }
        assertTrue("Fehlt: $missing", missing.isEmpty())
    }
}
