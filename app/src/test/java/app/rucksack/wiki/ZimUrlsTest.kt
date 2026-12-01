package app.rucksack.wiki

import app.rucksack.core.Lang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZimUrlsTest {
    private val book = "wikipedia_de_all_nopic_2026-10"

    @Test
    fun articleAddressesRoundTrip() {
        for (path in listOf("Benutzer:The_other_Kiwix_guy/Landing", "Bär-Lauch", "C++", "AC/DC", "Was?_(Film)", "100_%", "-/mw/style.css")) {
            val url = ZimUrls.article(book, path)
            assertTrue(url, url.startsWith("https://rucksack.zim/content/$book/"))
            assertEquals(path, (ZimUrls.parse(url) as ZimUrls.Route.Content).path)
        }
        // Links in den Artikeln lassen «+» und «:» oft unkodiert
        assertEquals("C++", (ZimUrls.parse("https://rucksack.zim/content/$book/C++") as ZimUrls.Route.Content).path)
        assertEquals(book, ZimUrls.bookOf("https://rucksack.zim/content/$book/Feuer#Geschichte"))
    }

    @Test
    fun specialAddresses() {
        assertEquals(ZimUrls.Route.Main(book), ZimUrls.parse(ZimUrls.main(book)))
        assertEquals(ZimUrls.Route.Main(book), ZimUrls.parse("https://rucksack.zim/content/$book/"))
        assertEquals(ZimUrls.Route.Main(book), ZimUrls.parse("https://rucksack.zim/content/$book"))
        assertEquals(ZimUrls.Route.Random(book), ZimUrls.parse(ZimUrls.random(book)))
        assertEquals(ZimUrls.Route.Search(book, "feuer machen", 0), ZimUrls.parse(ZimUrls.search(book, "feuer machen")))
        assertEquals(ZimUrls.Route.Search(book, "a&b=c", 25), ZimUrls.parse(ZimUrls.search(book, "a&b=c", 25)))
        assertNull(ZimUrls.parse("https://de.wikipedia.org/wiki/Feuer"))
        assertNull(ZimUrls.parse("https://rucksack.zim/"))
        assertFalse(ZimUrls.isOurs("https://rucksack.zim.example.com/x"))
    }

    @Test
    fun oldServerAddressesAreRewritten() {
        assertEquals(
            "https://rucksack.zim/content/$book/Feuer",
            ZimUrls.normalize("http://127.0.0.1:8090/content/$book/Feuer"),
        )
        assertEquals(
            "https://rucksack.zim/content/$book/Feuer",
            ZimUrls.normalize("http://127.0.0.1:8091/viewer#$book/Feuer"),
        )
        assertEquals("https://de.wikipedia.org/wiki/Feuer", ZimUrls.normalize("https://de.wikipedia.org/wiki/Feuer"))
    }

    @Test
    fun pages() {
        Lang.select(Lang.Choice.DE)
        val r = ZimPages.redirect("https://rucksack.zim/content/b/Feuer\"<x>")
        assertTrue(r.contains("location.replace(\"https://rucksack.zim/content/b/Feuer\\\"\\u003cx>\")"))
        assertEquals("ein <b>Feuer</b> &amp; mehr", ZimPages.snippetHtml("ein <b>Feuer</b> & mehr<script></script>"))
        val html = ZimPages.searchResults("Wikipedia", "feuer", listOf(ZimPages.Hit("Feuer", "u", "<b>Feuer</b> ist")), 1, 0, null, false)
        assertTrue(html.contains("Suche: «feuer»"))
        assertTrue(ZimPages.injectDark("<html><head><title>x</title></head><body></body></html>").contains("rucksack-dark\">html{"))
        assertTrue(ZimPages.notFound("Wikipedia", "m", "r", true).contains("Seite nicht gefunden"))
    }
}
