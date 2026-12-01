@file:OptIn(ExperimentalLayoutApi::class)

package app.rucksack.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.rucksack.RucksackApp
import app.rucksack.core.tr

enum class Tab(private val de: String, private val en: String, val icon: ImageVector) {
    HOME("Start", "Home", Icons.Filled.Home),
    WIKI("Wissen", "Library", Icons.Filled.Search),
    MAP("Karte", "Map", Icons.Filled.Place),
    NATURE("Natur", "Nature", LeafIcon),
    AI("KI", "AI", Icons.Filled.Face),
    ;

    val label: String get() = tr(de, en)
}

/** Ob der Tab, in dem eine Ansicht liegt, gerade sichtbar ist (z.B. für die Zurück-Taste). */
val LocalTabActive = compositionLocalOf { true }

@Composable
fun RucksackRoot() {
    val app = RucksackApp.instance
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var consented by remember { androidx.compose.runtime.mutableStateOf(Consent.accepted(ctx)) }
    if (!consented) {
        // Beim ersten Start: Hinweis lesen und zustimmen
        ConsentScreen {
            Consent.accept(ctx)
            consented = true
        }
        return
    }
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tab = Tab.entries[tabIndex]
    val pendingArticle by app.pendingArticle.collectAsState()
    val openTab by app.openTab.collectAsState()

    // Besuchte Tabs bleiben erhalten, damit Karte und Wikipedia nicht jedes Mal neu laden
    val visited = remember { mutableStateListOf(tab) }
    if (tab !in visited) visited += tab

    // Ein Klick auf eine Quelle im KI-Chat öffnet den Artikel im Tab "Wissen"
    LaunchedEffect(pendingArticle) {
        if (pendingArticle != null) tabIndex = Tab.WIKI.ordinal
    }
    LaunchedEffect(openTab) {
        openTab?.let { name ->
            Tab.entries.firstOrNull { it.name == name }?.let { tabIndex = it.ordinal }
            app.openTab.value = null
        }
    }

    // Bei offener Tastatur die Leiste unten ausblenden, damit mehr Platz bleibt
    val keyboard = WindowInsets.isImeVisible

    Scaffold(
        bottomBar = {
            if (!keyboard) {
                NavigationBar {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = t == tab,
                            onClick = { tabIndex = t.ordinal },
                            icon = { Icon(t.icon, contentDescription = null) },
                            label = { Text(t.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        // consumeWindowInsets: der untere Rand ist schon berücksichtigt, die Tastatur
        // schiebt den Inhalt deshalb nur um den Rest nach oben (kein doppelter Abstand)
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            for (t in Tab.entries) {
                if (t !in visited) continue
                val active = t == tab
                Box(if (active) Modifier.fillMaxSize() else Modifier.size(0.dp).alpha(0f)) {
                    CompositionLocalProvider(LocalTabActive provides active) {
                        when (t) {
                            Tab.HOME -> HomeScreen(onOpen = { tabIndex = it.ordinal })
                            Tab.WIKI -> WikiScreen()
                            Tab.MAP -> MapScreen()
                            Tab.NATURE -> NatureScreen()
                            Tab.AI -> AiScreen()
                        }
                    }
                }
            }
        }
    }
}
