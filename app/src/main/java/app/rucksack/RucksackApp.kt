package app.rucksack

import android.app.Application
import app.rucksack.ai.AiEngine
import app.rucksack.core.DownloadKind
import app.rucksack.core.Downloads
import app.rucksack.maps.MapLibrary
import app.rucksack.nature.NatureEngine
import app.rucksack.wiki.WikiLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import org.maplibre.android.MapLibre

class RucksackApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var downloads: Downloads
        private set
    lateinit var wiki: WikiLibrary
        private set
    lateinit var ai: AiEngine
        private set
    lateinit var mapLibrary: MapLibrary
        private set

    lateinit var places: app.rucksack.places.PlacesLibrary
        private set
    lateinit var nature: NatureEngine
        private set

    /** Offline-Suche nach Orten, Strassen, Adressen */
    lateinit var search: app.rucksack.search.SearchIndex
        private set

    /** Artenliste und Verbreitung (bei Bedarf geladen) */
    val atlas by lazy { app.rucksack.nature.Atlas(this) { mapLibrary.regions } }

    /** Mitte der Karte bzw. Standort (Breite, Länge): Reihenfolge beim Laden von Notfall-Orten und Suchindex */
    @Volatile
    var viewCenter: Pair<Double, Double>? = null

    /** Auf der Karte hervorheben, z.B. die Verbreitung einer Art */
    val mapFocus = kotlinx.coroutines.flow.MutableStateFlow<MapFocus?>(null)

    /** Wechsel zu einem Tab anfordern (z.B. "WIKI"). */
    val openTab = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Wird gesetzt, wenn ein Artikel aus dem KI-Chat geöffnet werden soll. */
    val pendingArticle = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    override fun onCreate() {
        super.onCreate()
        instance = this
        app.rucksack.core.Lang.init(this)
        app.rucksack.core.AppSettings.init(this)

        MapLibre.getInstance(this)
        // Die Karte kommt vom lokalen Server: MapLibre soll auch ohne Internet Anfragen stellen
        MapLibre.setConnected(true)
        downloads = Downloads(this, scope)
        wiki = WikiLibrary(this, scope)
        nature = NatureEngine(this, scope, downloads, wiki)
        ai = AiEngine(this, scope, wiki, nature)
        mapLibrary = MapLibrary(this)
        places = app.rucksack.places.PlacesLibrary(this, scope)
        places.init()
        mapLibrary.server.placesFile = places.geoJsonFile
        search = app.rucksack.search.SearchIndex(this)

        // Schweres im Hintergrund, damit die App sofort startet
        wiki.reload() // lädt zuerst die Kiwix-Bibliotheken (~50 MB) im eigenen Thread
        mapLibrary.server.start()
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { mapLibrary.init() }
        // Suchindex nachführen, wenn Karten dazukommen oder wegfallen (eigener Hintergrund-Thread)
        scope.launch(searchDispatcher) {
            mapLibrary.files.collectLatest { files ->
                kotlinx.coroutines.delay(3000)
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
                job?.invokeOnCompletion { search.cancel() }
                search.update(files) { viewCenter }
            }
        }
        downloads.ensurePolling()

        scope.launch {
            downloads.finished.collect { info ->
                if (info.kind == DownloadKind.MODEL && info.fileName.startsWith("mmproj")) {
                    ai.enableVision()
                }
                if (info.kind == DownloadKind.MODEL && info.fileName == NatureEngine.MODEL_FILE) {
                    nature.onDownloaded()
                }
                if (info.kind == DownloadKind.ZIM) {
                    // ältere Ausgabe desselben Werks ersetzen
                    val base = app.rucksack.wiki.Recommendations.baseOf(info.fileName)
                    app.rucksack.core.Storage.zimDir(this@RucksackApp).listFiles { f ->
                        f.name.endsWith(".zim") && f.name != info.fileName &&
                            app.rucksack.wiki.Recommendations.baseOf(f.name) == base
                    }?.forEach { it.delete() }
                    wiki.reload()
                }
            }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val searchDispatcher = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1)

    companion object {
        lateinit var instance: RucksackApp
            private set

        /** null in Tests ohne App */
        val instanceOrNull: RucksackApp? get() = if (::instance.isInitialized) instance else null
    }
}

/** Länder, die auf der Karte eingefärbt werden (Verbreitung einer Art) */
data class MapFocus(val title: String, val subtitle: String, val regionIds: List<String>)
