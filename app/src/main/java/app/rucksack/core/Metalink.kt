package app.rucksack.core

import java.net.HttpURLConnection
import java.net.URL

/**
 * Metalink-Datei (.meta4) von Kiwix: Grösse, Prüfsummen für jedes 4-MB-Stück und eine Liste von Spiegelservern.
 * Damit lässt sich eine Datei gleichzeitig von mehreren Servern laden und jedes Stück einzeln prüfen.
 */
class Metalink(
    val size: Long,
    val sha256: String?,
    val pieceLength: Int,
    val pieceSha1: List<ByteArray>,
    val mirrors: List<String>,
) {
    companion object {
        private val SIZE = Regex("<size>(\\d+)</size>")
        private val SHA256 = Regex("<hash type=\"sha-256\">([0-9a-fA-F]{64})</hash>")
        private val PIECES = Regex("<pieces length=\"(\\d+)\" type=\"sha-1\">(.*?)</pieces>", RegexOption.DOT_MATCHES_ALL)
        private val HASH = Regex("<hash>([0-9a-fA-F]{40})</hash>")
        // Nur Spiegel (mit location/priority), nicht die Adresse des Herausgebers
        private val URL_TAG = Regex("<url\\s[^>]*>(https?://[^<]+)</url>")

        fun parse(xml: String): Metalink? {
            val size = SIZE.find(xml)?.groupValues?.get(1)?.toLongOrNull() ?: return null
            val p = PIECES.find(xml)
            var pieceLength = 0
            var pieces = emptyList<ByteArray>()
            if (p != null) {
                pieceLength = p.groupValues[1].toInt()
                pieces = HASH.findAll(p.groupValues[2]).map { hex(it.groupValues[1]) }.toList()
                val expected = ((size + pieceLength - 1) / pieceLength).toInt()
                if (pieces.size != expected) {
                    pieceLength = 0
                    pieces = emptyList()
                }
            }
            val mirrors = URL_TAG.findAll(xml).map { it.groupValues[1].trim().replace("&amp;", "&") }
                .filter { it.startsWith("https://") }.distinct().toList()
            return Metalink(size, SHA256.find(xml)?.groupValues?.get(1)?.lowercase(), pieceLength, pieces, mirrors)
        }

        fun fetch(url: String, userAgent: String = SegmentedDownload.USER_AGENT): Metalink? = try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", userAgent)
            try {
                if (c.responseCode != 200) null else parse(c.inputStream.bufferedReader().readText())
            } finally {
                c.disconnect()
            }
        } catch (e: Exception) {
            null
        }

        private fun hex(s: String): ByteArray = ByteArray(s.length / 2) { i -> s.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
    }
}
