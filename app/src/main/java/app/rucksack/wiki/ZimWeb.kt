package app.rucksack.wiki

import app.rucksack.core.tr
import java.io.ByteArrayOutputStream
import java.net.URLEncoder

/**
 * Adressen, unter denen die WebView Artikel direkt aus den ZIM-Dateien bekommt.
 *
 * Früher lief das Lesen über den eingebauten Kiwix-Server. Auf manchen Handys fand dieser Server die Bücher
 * nicht («Page not found»), obwohl die Datei in Ordnung war. Jetzt fängt die App die Anfragen der WebView ab
 * und liest die Einträge selbst aus der Datei – ohne Netzwerk, ohne Ports. Der Server läuft nur noch, wenn
 * man die Bibliothek im WLAN freigibt.
 */
object ZimUrls {
    /** Gibt es nicht im Internet; die App beantwortet alle Anfragen an diese Adresse selbst. */
    const val ORIGIN = "https://rucksack.zim"

    sealed class Route {
        data class Content(val book: String, val path: String) : Route()
        data class Main(val book: String) : Route()
        data class Random(val book: String) : Route()
        data class Search(val book: String, val query: String, val start: Int) : Route()
    }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun encPath(p: String) = p.split('/').joinToString("/") { enc(it) }

    fun article(book: String, path: String) = "$ORIGIN/content/${enc(book)}/${encPath(path)}"
    fun main(book: String) = "$ORIGIN/main/${enc(book)}"
    fun random(book: String) = "$ORIGIN/random/${enc(book)}"
    fun search(book: String, query: String, start: Int = 0) =
        "$ORIGIN/search/${enc(book)}?q=${enc(query)}" + (if (start > 0) "&start=$start" else "")

    fun isOurs(url: String?): Boolean = url != null && (url == ORIGIN || url.startsWith("$ORIGIN/"))

    /**
     * Ältere Adressen des Kiwix-Servers (z.B. in gespeicherten KI-Antworten) in die neuen umschreiben.
     * http://127.0.0.1:8090/content/<buch>/<pfad> → https://rucksack.zim/content/<buch>/<pfad>
     */
    fun normalize(url: String): String {
        val m = Regex("^https?://[^/]+(/(content|viewer)[/#].*)$").find(url) ?: return url
        if (isOurs(url)) return url
        val rest = m.groupValues[1]
        if (rest.startsWith("/viewer#")) {
            val hash = rest.removePrefix("/viewer#")
            return if (hash.startsWith("search?")) url else "$ORIGIN/content/$hash"
        }
        return ORIGIN + rest
    }

    /** Prozent-Kodierung auflösen. Anders als URLDecoder bleibt «+» ein Plus (Artikel «C++»). */
    fun pctDecode(s: String): String {
        if ('%' !in s) return s
        val out = ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (v != null) {
                    out.write(v)
                    i += 3
                    continue
                }
            }
            out.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return out.toString("UTF-8")
    }

    private fun query(url: String): Map<String, String> {
        val q = url.substringAfter('?', "").substringBefore('#')
        if (q.isEmpty()) return emptyMap()
        return q.split('&').mapNotNull { kv ->
            val k = kv.substringBefore('=')
            if (k.isEmpty()) null else k to pctDecode(kv.substringAfter('=', "").replace('+', ' '))
        }.toMap()
    }

    fun parse(url: String): Route? {
        if (!isOurs(url)) return null
        val rawPath = url.removePrefix(ORIGIN).substringBefore('?').substringBefore('#')
        val parts = rawPath.trimStart('/').split('/')
        if (parts.size < 2 || parts[1].isEmpty()) return null
        val book = pctDecode(parts[1])
        return when (parts[0]) {
            "content" -> {
                val path = parts.drop(2).joinToString("/") { pctDecode(it) }
                if (path.isEmpty()) Route.Main(book) else Route.Content(book, path)
            }
            "main" -> Route.Main(book)
            "random" -> Route.Random(book)
            "search" -> {
                val q = query(url)
                Route.Search(book, q["q"].orEmpty(), q["start"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0)
            }
            else -> null
        }
    }

    /** Buch, zu dem eine Adresse gehört. */
    fun bookOf(url: String?): String? = when (val r = url?.let { parse(it) }) {
        is Route.Content -> r.book
        is Route.Main -> r.book
        is Route.Random -> r.book
        is Route.Search -> r.book
        null -> null
    }
}

/** Antwort an die WebView */
class ZimResponse(val status: Int, val mime: String, val charset: String?, val data: ByteArray)

/** Eigene kleine Seiten: Weiterleitung, Suchergebnisse, «nicht gefunden». */
object ZimPages {
    data class Hit(val title: String, val url: String, val snippet: String)

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun jsString(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("<", "\\u003c") + "\""

    /** WebResourceResponse kann keine HTTP-Weiterleitung; deshalb eine Seite, die sich sofort ersetzt. */
    fun redirect(url: String) =
        "<!doctype html><html><head><meta charset=\"utf-8\"><meta http-equiv=\"refresh\" content=\"0;url=${esc(url)}\">" +
            "<script>location.replace(${jsString(url)})</script></head><body></body></html>"

    private fun page(title: String, dark: Boolean, body: String): String {
        // Farben wie in der App (Theme.kt)
        val bg = if (dark) "#151513" else "#f6f3ec"
        val fg = if (dark) "#e6e2d9" else "#1c1b18"
        val muted = if (dark) "#b0ab9f" else "#4a473f"
        val link = if (dark) "#9bcfbe" else "#2f5d50"
        val card = if (dark) "#22221f" else "#efeadf"
        return """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${esc(title)}</title>
<style>
body{margin:0;padding:16px;background:$bg;color:$fg;font-family:sans-serif;font-size:16px;line-height:1.45}
h1{font-size:1.3em;margin:4px 0 4px}
.muted{color:$muted;font-size:.9em}
a{color:$link;text-decoration:none}
.hit{background:$card;border-radius:12px;padding:12px 14px;margin:10px 0}
.hit a{font-weight:600;font-size:1.05em}
.hit p{margin:6px 0 0;color:$muted;font-size:.92em}
.btn{display:inline-block;background:$card;border-radius:20px;padding:10px 16px;margin:6px 8px 0 0;font-weight:600}
</style></head><body>$body</body></html>"""
    }

    fun searchResults(
        bookTitle: String,
        query: String,
        hits: List<Hit>,
        total: Long,
        start: Int,
        nextUrl: String?,
        dark: Boolean,
    ): String {
        val sb = StringBuilder()
        sb.append("<h1>").append(esc(tr("Suche: «$query»", "Search: “$query”"))).append("</h1>")
        sb.append("<div class=\"muted\">").append(esc(bookTitle)).append(" · ")
        sb.append(
            esc(
                when {
                    hits.isEmpty() && start == 0 -> tr("Keine Treffer", "No results")
                    total > 0 -> tr("etwa $total Treffer", "about $total results")
                    else -> tr("Treffer", "Results")
                },
            ),
        ).append("</div>")
        for (h in hits) {
            sb.append("<div class=\"hit\"><a href=\"").append(esc(h.url)).append("\">").append(esc(h.title)).append("</a>")
            if (h.snippet.isNotBlank()) sb.append("<p>").append(snippetHtml(h.snippet)).append("</p>")
            sb.append("</div>")
        }
        if (hits.isEmpty() && start == 0) {
            sb.append("<p>").append(esc(tr(
                "Versuche ein anderes oder kürzeres Wort.",
                "Try a different or shorter word.",
            ))).append("</p>")
        }
        if (nextUrl != null) sb.append("<a class=\"btn\" href=\"").append(esc(nextUrl)).append("\">").append(esc(tr("Weitere Treffer", "More results"))).append("</a>")
        return page(tr("Suche", "Search"), dark, sb.toString())
    }

    /** Ausschnitte der Volltextsuche enthalten <b>…</b> um die Suchwörter: nur das erlauben. */
    fun snippetHtml(s: String): String =
        esc(s.replace(Regex("<(?!/?b>)[^>]*>"), "")).replace("&lt;b&gt;", "<b>").replace("&lt;/b&gt;", "</b>")

    fun notFound(bookTitle: String?, mainUrl: String?, randomUrl: String?, dark: Boolean): String {
        val sb = StringBuilder()
        sb.append("<h1>").append(esc(tr("Seite nicht gefunden", "Page not found"))).append("</h1>")
        sb.append("<p>").append(esc(
            if (bookTitle != null) tr("Diese Seite gibt es in «$bookTitle» nicht.", "This page does not exist in “$bookTitle”.")
            else tr("Dieses Buch ist nicht (mehr) auf dem Handy.", "This book is not (or no longer) on the phone."),
        )).append("</p>")
        sb.append("<p class=\"muted\">").append(esc(tr(
            "Wenn das bei vielen Seiten passiert, ist die Datei vielleicht beschädigt. Unter «Bibliothek» kannst du sie prüfen.",
            "If this happens with many pages, the file may be damaged. You can check it under “Library”.",
        ))).append("</p>")
        if (mainUrl != null) sb.append("<a class=\"btn\" href=\"").append(esc(mainUrl)).append("\">").append(esc(tr("Startseite", "Main page"))).append("</a>")
        if (randomUrl != null) sb.append("<a class=\"btn\" href=\"").append(esc(randomUrl)).append("\">").append(esc(tr("Zufälliger Artikel", "Random article"))).append("</a>")
        return page(tr("Nicht gefunden", "Not found"), dark, sb.toString())
    }

    /**
     * Artikel im dunklen Design: Seite umkehren, Bilder zurückdrehen. Funktioniert mit jeder ZIM-Datei,
     * auch wenn sie selbst kein dunkles Design kennt.
     */
    const val DARK_CSS =
        "<style id=\"rucksack-dark\">html{filter:invert(1) hue-rotate(180deg)}html,body{background:#eaeaec!important}" +
            "img,video,picture,svg image,canvas,[style*=\"background-image\"]{filter:invert(1) hue-rotate(180deg)}</style>"

    fun injectDark(html: String): String {
        val i = html.indexOf("</head>", ignoreCase = true)
        return if (i >= 0) html.substring(0, i) + DARK_CSS + html.substring(i) else DARK_CSS + html
    }
}
