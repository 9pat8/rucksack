package app.rucksack.wiki

import app.rucksack.core.tr

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class CatalogEntry(
    val id: String,
    val title: String,
    val summary: String,
    val language: String,
    val name: String,
    val flavour: String,
    val category: String,
    val articleCount: Long,
    val sizeBytes: Long,
    val downloadUrl: String,
    val hasFulltextIndex: Boolean,
) {
    /** Dateiname, unter dem die ZIM-Datei gespeichert wird, z.B. wikipedia_de_all_mini_2026-10.zim */
    val fileName: String get() = downloadUrl.substringAfterLast('/')

    val flavourText: String
        get() = when (flavour) {
            "mini" -> tr("Kurzfassung (nur Einleitungen)", "Short version (introductions only)")
            "nopic" -> tr("Ohne Bilder", "Without images")
            "maxi" -> tr("Komplett mit Bildern", "Complete with images")
            "" -> ""
            else -> flavour
        }
}

data class CatalogPage(val entries: List<CatalogEntry>, val total: Int)

/** Liest den offiziellen Kiwix-Katalog (OPDS-Format). */
object KiwixCatalog {
    private const val BASE = "https://opds.library.kiwix.org/catalog/v2/entries"
    private const val BASE_OLD = "https://library.kiwix.org/catalog/v2/entries"

    fun buildUrl(query: String, lang: String?, category: String?, start: Int, count: Int, name: String? = null, base: String = BASE): String {
        val sb = StringBuilder(base).append("?count=").append(count).append("&start=").append(start)
        if (!name.isNullOrBlank()) sb.append("&name=").append(enc(name))
        if (!lang.isNullOrBlank()) sb.append("&lang=").append(enc(lang))
        if (!category.isNullOrBlank()) sb.append("&category=").append(enc(category))
        if (query.isNotBlank()) sb.append("&q=").append(enc(query.trim()))
        return sb.toString()
    }

    fun fetch(query: String, lang: String?, category: String? = null, start: Int = 0, count: Int = 40, name: String? = null): CatalogPage {
        return try {
            fetchUrl(buildUrl(query, lang, category, start, count, name))
        } catch (e: Exception) {
            // Falls die neue Adresse nicht geht, die alte versuchen
            fetchUrl(buildUrl(query, lang, category, start, count, name, BASE_OLD))
        }
    }

    /** Alle Varianten eines Werks (z.B. wikipedia_de_medicine: nopic, maxi). */
    fun fetchByName(name: String): List<CatalogEntry> = fetch("", null, null, 0, 20, name).entries

    private fun fetchUrl(url: String): CatalogPage {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.setRequestProperty("User-Agent", "Rucksack-Android/0.1")
        try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("Katalog antwortet mit ${conn.responseCode}")
            val xml = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            return parse(xml)
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private val entryRe = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private val acqRe = Regex(
        "<link[^>]*rel=\"http://opds-spec.org/acquisition/open-access\"[^>]*>",
        RegexOption.DOT_MATCHES_ALL
    )

    private fun tag(block: String, name: String): String {
        val m = Regex("<$name(?:\\s[^>]*)?>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).find(block) ?: return ""
        return unescape(m.groupValues[1].trim())
    }

    private fun attr(el: String, name: String): String {
        val m = Regex("\\s$name=\"([^\"]*)\"").find(el) ?: return ""
        return unescape(m.groupValues[1])
    }

    fun parse(xml: String): CatalogPage {
        val total = Regex("<totalResults>(\\d+)</totalResults>").find(xml)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val list = entryRe.findAll(xml).mapNotNull { m ->
            val b = m.groupValues[1]
            val acq = acqRe.find(b)?.value ?: return@mapNotNull null
            var href = attr(acq, "href")
            if (href.endsWith(".meta4")) href = href.removeSuffix(".meta4")
            if (href.isBlank()) return@mapNotNull null
            val tags = tag(b, "tags")
            CatalogEntry(
                id = tag(b, "id").removePrefix("urn:uuid:"),
                title = tag(b, "title"),
                summary = tag(b, "summary"),
                language = tag(b, "language"),
                name = tag(b, "name"),
                flavour = tag(b, "flavour"),
                category = tag(b, "category"),
                articleCount = tag(b, "articleCount").toLongOrNull() ?: 0,
                sizeBytes = attr(acq, "length").toLongOrNull() ?: 0,
                downloadUrl = href,
                hasFulltextIndex = tags.contains("_ftindex:yes"),
            )
        }.toList()
        return CatalogPage(list, total)
    }

    fun unescape(s: String): String {
        if (!s.contains('&')) return s
        return Regex("&(#x[0-9a-fA-F]+|#\\d+|[a-zA-Z]+);").replace(s) { m ->
            val e = m.groupValues[1]
            when {
                e.startsWith("#x") -> e.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
                e.startsWith("#") -> e.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
                e == "amp" -> "&"
                e == "lt" -> "<"
                e == "gt" -> ">"
                e == "quot" -> "\""
                e == "apos" -> "'"
                e == "nbsp" -> " "
                else -> m.value
            }
        }
    }
}
