package app.rucksack.wiki

import app.rucksack.core.tr

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import app.rucksack.core.Storage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.kiwix.libkiwix.Book
import org.kiwix.libkiwix.Library
import org.kiwix.libkiwix.Server
import org.kiwix.libzim.Archive
import org.kiwix.libzim.Query
import org.kiwix.libzim.Searcher
import org.kiwix.libzim.SuggestionSearcher
import java.io.File
import java.net.Inet4Address
import java.util.concurrent.Executors

data class LocalBook(
    val file: File,
    val name: String,          // für URLs, z.B. wikipedia_de_all_mini_2026-10
    val title: String,
    val description: String,
    val language: String,
    val articleCount: Long,
    val hasFulltext: Boolean,
    val sizeBytes: Long,
)

data class RagSource(
    val index: Int,
    val title: String,
    val bookTitle: String,
    val url: String,
    val text: String,
)

/**
 * Verwaltet die heruntergeladenen ZIM-Dateien. Die App liest Artikel direkt aus den Dateien ([serve]);
 * der eingebaute Kiwix-Server läuft nur, wenn man die Bibliothek im WLAN für andere Geräte freigibt
 * (wie bei Project NOMAD).
 */
class WikiLibrary(private val ctx: Context, private val scope: CoroutineScope) {
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "kiwix") }.asCoroutineDispatcher()

    private val _books = MutableStateFlow<List<LocalBook>>(emptyList())
    val books = _books.asStateFlow()

    /** Adresse des Kiwix-Servers (nur während der WLAN-Freigabe), z.B. http://192.168.1.20:8090 */
    private val _serverUrl = MutableStateFlow<String?>(null)
    val serverUrl = _serverUrl.asStateFlow()

    private val _sharing = MutableStateFlow(false)
    val sharing = _sharing.asStateFlow()

    /** Adressen für andere Geräte im WLAN */
    private val _shareUrls = MutableStateFlow<List<String>>(emptyList())
    val shareUrls = _shareUrls.asStateFlow()

    private val _loading = MutableStateFlow(true)
    val loading = _loading.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    private var library: Library? = null
    private var server: Server? = null
    // Die WebView liest aus mehreren Threads gleichzeitig
    private val archives = java.util.concurrent.ConcurrentHashMap<String, Archive>()
    private val searchers = java.util.concurrent.ConcurrentHashMap<String, Searcher>()
    private val suggesters = java.util.concurrent.ConcurrentHashMap<String, SuggestionSearcher>()

    fun reload() {
        scope.launch(io) { doReload() }
    }

    fun setSharing(on: Boolean) {
        _sharing.value = on
        scope.launch(io) {
            stopServer()
            startServer()
        }
    }

    fun delete(book: LocalBook) {
        scope.launch(io) {
            stopServer()
            archives.remove(book.file.absolutePath)
            searchers.remove(book.file.absolutePath)
            suggesters.remove(book.file.absolutePath)
            book.file.delete()
            doReload()
        }
    }

    private var kiwixLoaded = false

    private fun doReload() {
        _loading.value = true
        if (!kiwixLoaded) {
            try {
                org.kiwix.libkiwix.JNIKiwix(ctx) // lädt die Kiwix-Bibliotheken
                kiwixLoaded = true
            } catch (e: Throwable) {
                Log.e(TAG, "Kiwix konnte nicht geladen werden", e)
                _message.value = tr("Die Wikipedia-Funktion konnte nicht gestartet werden.", "The Wikipedia feature could not be started.")
                _loading.value = false
                return
            }
        }
        stopServer()
        val files = Storage.zimDir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".zim") }
            ?.sortedBy { it.name } ?: emptyList()

        // nicht mehr vorhandene Dateien vergessen
        val paths = files.map { it.absolutePath }.toSet()
        archives.keys.retainAll(paths)
        searchers.keys.retainAll(paths)
        suggesters.keys.retainAll(paths)

        val lib = Library()
        val list = mutableListOf<LocalBook>()
        for (f in files) {
            try {
                val archive = archives.getOrPut(f.absolutePath) { Archive(f.absolutePath) }
                val book = Book()
                book.update(archive)
                lib.addBook(book)
                val name = book.humanReadableIdFromPath.ifBlank { f.name.removeSuffix(".zim") }
                list += LocalBook(
                    file = f,
                    name = name,
                    title = book.title.ifBlank { name },
                    description = book.description ?: "",
                    language = book.commaSeparatedLanguages ?: "",
                    articleCount = archive.articleCount.toLong(),
                    hasFulltext = archive.hasFulltextIndex(),
                    sizeBytes = f.length(),
                )
            } catch (e: Throwable) {
                Log.w(TAG, "ZIM-Datei kann nicht geöffnet werden: ${f.name}", e)
                _message.value = tr("Datei kann nicht geöffnet werden: ${f.name}", "File cannot be opened: ${f.name}")
            }
        }
        library = lib
        _books.value = list
        startServer()
        _loading.value = false
    }

    private fun stopServer() {
        try {
            server?.stop()
        } catch (e: Throwable) {
            Log.w(TAG, "stop", e)
        }
        server = null
        _shareUrls.value = emptyList()
    }

    private fun tryStart(lib: Library, address: String, port: Int): Server? {
        return try {
            val s = Server(lib)
            s.setAddress(address)
            s.setPort(port)
            s.setNbThreads(4)
            s.setTaskbar(true, true)
            s.setBlockExternalLinks(false)
            if (s.start()) s else null
        } catch (e: Throwable) {
            Log.w(TAG, "Server-Start fehlgeschlagen ($address:$port)", e)
            null
        }
    }

    private fun startServer() {
        val lib = library ?: return
        val share = _sharing.value
        // Für das Lesen in der App braucht es keinen Server mehr – nur für die Freigabe im WLAN
        if (_books.value.isEmpty() || !share) {
            _serverUrl.value = null
            return
        }
        for (port in PORTS) {
            if (share) {
                tryStart(lib, "0.0.0.0", port)?.let { s ->
                    server = s
                    _serverUrl.value = "http://127.0.0.1:$port"
                    _shareUrls.value = shareAddresses(s, port)
                    return
                }
                // Manche Versionen verlangen eine konkrete Adresse: dann die WLAN-Adresse nehmen
                val ip = wifiIp()
                if (ip != null) {
                    tryStart(lib, ip, port)?.let { s ->
                        server = s
                        _serverUrl.value = "http://$ip:$port"
                        _shareUrls.value = listOf("http://$ip:$port")
                        return
                    }
                }
            } else {
                tryStart(lib, "127.0.0.1", port)?.let { s ->
                    server = s
                    _serverUrl.value = "http://127.0.0.1:$port"
                    return
                }
            }
        }
        _serverUrl.value = null
        _message.value = tr("Der Wikipedia-Server konnte nicht starten.", "The Wikipedia server could not start.")
    }

    private fun shareAddresses(s: Server, port: Int): List<String> {
        val fromServer = try {
            s.serverAccessUrls?.toList().orEmpty()
        } catch (e: Throwable) {
            emptyList()
        }.filter { !it.contains("127.0.0.1") && !it.contains("0.0.0.0") && !it.contains("[") }
        if (fromServer.isNotEmpty()) return fromServer
        return listOfNotNull(wifiIp()?.let { "http://$it:$port" })
    }

    private fun wifiIp(): String? = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val lp = cm.getLinkProperties(cm.activeNetwork)
        lp?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
    } catch (e: Throwable) {
        null
    }

    /** Adresse eines Artikels im eingebauten Server */
    fun articleUrl(bookName: String, path: String): String = ZimUrls.article(bookName, path)

    /**
     * Sucht passende Artikel für eine Frage an die KI und liefert kurze Textauszüge.
     * 1. Artikel, deren Titel genau einem Suchwort entspricht (z.B. «Feuerzeug»), plus [extraTitles]
     *    (vom Notfall-Handbuch vorgeschlagen) – das trifft meist genau.
     * 2. Danach die Volltextsuche, aber nur Treffer, deren Titel ein Suchwort enthält.
     *    So landen keine Artikel wie «Anleitung zum Unglücklichsein» in den Quellen.
     * Begriffsklärungsseiten werden übersprungen.
     */
    suspend fun searchForRag(
        question: String,
        maxArticles: Int,
        maxChars: Int,
        extraTitles: List<String> = emptyList(),
    ): List<RagSource> = withContext(io) {
        if (maxArticles <= 0) return@withContext emptyList()
        val books = _books.value.sortedBy { b ->
            val german = b.language.contains("deu") || b.language.contains("ger")
            (if (german) 0 else 2) + (if (b.name.startsWith("wikipedia")) 0 else 1)
        }
        if (books.isEmpty()) return@withContext emptyList()

        val result = mutableListOf<RagSource>()
        val seen = HashSet<String>()

        fun add(book: LocalBook, entry: org.kiwix.libzim.Entry): Boolean {
            if (result.size >= maxArticles) return false
            try {
                val item = entry.getItem(true)
                if (!item.mimetype.startsWith("text/html")) return false
                if (!seen.add(book.name + "/" + item.path)) return false
                val html = String(item.data.data, Charsets.UTF_8)
                if (TextTools.isDisambiguation(html)) return false
                val text = TextTools.htmlToText(html, maxChars)
                if (text.length < 80) return false
                result += RagSource(result.size + 1, entry.title, book.title, articleUrl(book.name, item.path), text)
                return true
            } catch (e: Throwable) {
                Log.w(TAG, "Artikel kann nicht gelesen werden", e)
                return false
            }
        }

        // 1. Direkt über den Titel
        val titles = (extraTitles + TextTools.titleCandidates(question)).distinct()
        for (t in titles) {
            if (result.size >= maxArticles) break
            for (b in books) {
                val archive = archives[b.file.absolutePath] ?: continue
                val entry = try { findEntry(archive, t) } catch (e: Throwable) { null } ?: continue
                if (add(b, entry)) break
            }
        }

        // 2. Volltextsuche
        val fulltext = books.filter { it.hasFulltext }
        for (q in TextTools.queryVariants(question)) {
            if (result.size >= maxArticles) break
            for (b in fulltext) {
                val archive = archives[b.file.absolutePath] ?: continue
                try {
                    val searcher = searchers.getOrPut(b.file.absolutePath) { Searcher(archive) }
                    val it = searcher.search(Query(q)).getResults(0, maxArticles + 5)
                    var guard = 0
                    while (it.hasNext() && guard++ < maxArticles + 5 && result.size < maxArticles) {
                        val e = it.next() ?: continue
                        if (!TextTools.titleMatches(e.title, question)) continue
                        add(b, e)
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "Suche fehlgeschlagen in ${b.name}", e)
                }
            }
        }
        result
    }

    // ---------------------------------------------------------------------------------------------
    // Direktes Lesen für die WebView (ohne Server)

    private fun bookNamed(name: String) = _books.value.firstOrNull { it.name == name }

    private fun archiveOf(b: LocalBook) = archives[b.file.absolutePath]

    private fun html(status: Int, text: String) = ZimResponse(status, "text/html", "utf-8", text.toByteArray(Charsets.UTF_8))

    /**
     * Beantwortet eine Anfrage der WebView an [ZimUrls.ORIGIN]. Wird aus Threads der WebView aufgerufen.
     * [dark]: Artikel im dunklen Design zeigen.
     */
    fun serve(url: String, dark: Boolean): ZimResponse {
        val route = ZimUrls.parse(url) ?: return html(404, ZimPages.notFound(null, null, null, dark))
        val bookName = when (route) {
            is ZimUrls.Route.Content -> route.book
            is ZimUrls.Route.Main -> route.book
            is ZimUrls.Route.Random -> route.book
            is ZimUrls.Route.Search -> route.book
        }
        val book = bookNamed(bookName)
        val archive = book?.let { archiveOf(it) }
        if (book == null || archive == null) return html(404, ZimPages.notFound(null, null, null, dark))
        return try {
            when (route) {
                is ZimUrls.Route.Main -> html(200, ZimPages.redirect(mainUrl(book, archive)))
                is ZimUrls.Route.Random -> html(200, ZimPages.redirect(randomUrl(book, archive) ?: mainUrl(book, archive)))
                is ZimUrls.Route.Search -> html(200, searchPage(book, archive, route.query, route.start, dark))
                is ZimUrls.Route.Content -> content(book, archive, route.path, dark)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Fehler beim Lesen von $url", e)
            html(404, ZimPages.notFound(book.title, ZimUrls.main(book.name), ZimUrls.random(book.name), dark))
        }
    }

    private fun content(book: LocalBook, archive: Archive, path: String, dark: Boolean): ZimResponse {
        val entry = lookup(archive, path)
            ?: return html(404, ZimPages.notFound(book.title, ZimUrls.main(book.name), ZimUrls.random(book.name), dark))
        if (entry.isRedirect) {
            val target = entry.getItem(true).path
            return html(200, ZimPages.redirect(ZimUrls.article(book.name, target)))
        }
        val item = entry.getItem(false)
        val full = item.mimetype.ifBlank { "application/octet-stream" }
        val mime = full.substringBefore(';').trim()
        val charset = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(full)?.groupValues?.get(1)
            ?: if (mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json") || mime.contains("xml")) "utf-8" else null
        var bytes = item.data.data
        if (dark && mime == "text/html") bytes = ZimPages.injectDark(String(bytes, Charsets.UTF_8)).toByteArray(Charsets.UTF_8)
        return ZimResponse(200, mime, charset, bytes)
    }

    /** Eintrag über den Pfad. Für beschädigte Suchtabellen gibt es einen Notweg zur Startseite. */
    private fun lookup(archive: Archive, path: String): org.kiwix.libzim.Entry? {
        try {
            if (archive.hasEntryByPath(path)) return archive.getEntryByPath(path)
        } catch (e: Throwable) {
            Log.w(TAG, "Pfad $path", e)
        }
        return try {
            var e = archive.mainEntry
            var hops = 0
            while (e.isRedirect && hops++ < 5) e = e.redirectEntry
            if (e.path == path) e else null
        } catch (e: Throwable) {
            null
        }
    }

    private fun mainUrl(book: LocalBook, archive: Archive): String {
        try {
            if (archive.hasMainEntry()) return ZimUrls.article(book.name, archive.mainEntry.getItem(true).path)
        } catch (e: Throwable) {
            Log.w(TAG, "Keine Startseite in ${book.name}", e)
        }
        return randomUrl(book, archive) ?: ZimUrls.search(book.name, "")
    }

    private fun randomUrl(book: LocalBook, archive: Archive): String? {
        repeat(10) {
            try {
                val item = archive.randomEntry.getItem(true)
                if (item.mimetype.startsWith("text/html")) return ZimUrls.article(book.name, item.path)
            } catch (e: Throwable) {
                Log.w(TAG, "Zufallsartikel", e)
                return null
            }
        }
        return null
    }

    private fun searchPage(book: LocalBook, archive: Archive, query: String, start: Int, dark: Boolean): String {
        val q = query.trim()
        val hits = mutableListOf<ZimPages.Hit>()
        var total = 0L
        if (q.isNotEmpty()) {
            if (archive.hasFulltextIndex()) {
                val searcher = searchers.getOrPut(book.file.absolutePath) { Searcher(archive) }
                synchronized(searcher) {
                    val search = searcher.search(Query(q))
                    total = search.estimatedMatches
                    val it = search.getResults(start, PAGE)
                    while (it.hasNext()) {
                        // Die Angaben beziehen sich auf den Treffer, den next() als Nächstes liefert
                        val title = it.title
                        val path = it.path
                        val snippet = try { it.snippet } catch (e: Throwable) { "" }
                        it.next()
                        hits += ZimPages.Hit(title, ZimUrls.article(book.name, path), snippet.orEmpty())
                    }
                }
            } else {
                // Ohne Volltextindex: nur Titel
                suggest(book, archive, q, PAGE).forEach { hits += ZimPages.Hit(it.title, ZimUrls.article(book.name, it.path), "") }
            }
        }
        val next = if (hits.size == PAGE && start + PAGE < total) ZimUrls.search(book.name, q, start + PAGE) else null
        return ZimPages.searchResults(book.title, q, hits, total, start, next, dark)
    }

    data class TitleHit(val title: String, val path: String)

    private fun suggest(book: LocalBook, archive: Archive, q: String, max: Int): List<TitleHit> {
        val s = suggesters.getOrPut(book.file.absolutePath) { SuggestionSearcher(archive) }
        return synchronized(s) {
            val it = s.suggest(q).getResults(0, max)
            val out = mutableListOf<TitleHit>()
            while (it.hasNext()) {
                val item = it.next() ?: continue
                out += TitleHit(item.title, item.path)
            }
            out
        }
    }

    /** Titelvorschläge beim Tippen. */
    suspend fun suggestions(bookName: String, q: String, max: Int = 8): List<TitleHit> = withContext(Dispatchers.IO) {
        val book = bookNamed(bookName) ?: return@withContext emptyList()
        val archive = archiveOf(book) ?: return@withContext emptyList()
        try {
            suggest(book, archive, q, max)
        } catch (e: Throwable) {
            Log.w(TAG, "Vorschläge", e)
            emptyList()
        }
    }

    enum class CheckState { RUNNING, OK, DAMAGED }

    private val _checks = MutableStateFlow<Map<String, CheckState>>(emptyMap())
    /** Ergebnis der Dateiprüfung je Datei (Pfad) */
    val checks = _checks.asStateFlow()

    fun startCheck(book: LocalBook) {
        val key = book.file.absolutePath
        if (_checks.value[key] == CheckState.RUNNING) return
        _checks.value = _checks.value + (key to CheckState.RUNNING)
        scope.launch {
            val ok = check(book)
            _checks.value = _checks.value + (key to if (ok) CheckState.OK else CheckState.DAMAGED)
        }
    }

    /**
     * Prüft die ganze Datei (Prüfsumme und innere Struktur). Dauert bei grossen Dateien einige Minuten.
     * true = in Ordnung.
     */
    suspend fun check(book: LocalBook): Boolean = withContext(Dispatchers.IO) {
        try {
            val archive = Archive(book.file.absolutePath)
            try {
                archive.check()
            } finally {
                archive.dispose()
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Prüfung ${book.name}", e)
            false
        }
    }

    /**
     * Sucht einen Artikel direkt über seinen Namen, z.B. für eine Tier- oder Pflanzenart.
     * Wikipedia leitet wissenschaftliche Namen meist auf den deutschen Artikel weiter
     * («Allium ursinum» → «Bär-Lauch»). Deutsche Bibliotheken werden zuerst durchsucht.
     */
    suspend fun findArticle(names: List<String>, maxChars: Int = 0): RagSource? = withContext(io) {
        val wanted = names.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (wanted.isEmpty()) return@withContext null
        val ordered = _books.value.sortedBy { b ->
            val german = b.language.contains("deu") || b.language.contains("ger")
            val wikipedia = b.name.startsWith("wikipedia")
            (if (german) 0 else 2) + (if (wikipedia) 0 else 1)
        }
        for (book in ordered) {
            val archive = archives[book.file.absolutePath] ?: continue
            for (name in wanted) {
                try {
                    val entry = findEntry(archive, name) ?: continue
                    val item = entry.getItem(true)
                    if (!item.mimetype.startsWith("text/html")) continue
                    val text = if (maxChars > 0) TextTools.htmlToText(String(item.data.data, Charsets.UTF_8), maxChars) else ""
                    return@withContext RagSource(
                        index = 1,
                        title = entry.title,
                        bookTitle = book.title,
                        url = articleUrl(book.name, item.path),
                        text = text,
                    )
                } catch (e: Throwable) {
                    Log.w(TAG, "Artikel $name nicht lesbar in ${book.name}", e)
                }
            }
        }
        null
    }

    private fun findEntry(archive: Archive, name: String): org.kiwix.libzim.Entry? {
        val path = name.replace(' ', '_')
        var entry: org.kiwix.libzim.Entry? = null
        for (p in listOf(path, "A/$path")) {
            if (archive.hasEntryByPath(p)) {
                entry = archive.getEntryByPath(p)
                break
            }
        }
        if (entry == null && archive.hasEntryByTitle(name)) entry = archive.getEntryByTitle(name)
        var e = entry ?: return null
        var hops = 0
        while (e.isRedirect && hops++ < 5) e = e.redirectEntry
        return e
    }

    fun clearMessage() {
        _message.value = null
    }

    companion object {
        private const val TAG = "WikiLibrary"
        private val PORTS = 8090..8099
        private const val PAGE = 25
    }
}
