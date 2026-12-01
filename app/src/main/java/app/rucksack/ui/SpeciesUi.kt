package app.rucksack.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.rucksack.MapFocus
import app.rucksack.RucksackApp
import app.rucksack.core.tr
import app.rucksack.core.Lang
import app.rucksack.maps.RegionDef
import app.rucksack.nature.Species
import app.rucksack.nature.speciesNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Filter für die Artenliste eines Landes */
enum class SpeciesFilter(private val de: String, private val en: String, val test: (Species) -> Boolean) {
    DANGER("Gefährlich", "Dangerous", { it.danger.isNotBlank() }),
    ALL("Alle", "All", { true }),
    PLANTS("Pflanzen", "Plants", { it.group == "Pflanze" }),
    FUNGI("Pilze", "Fungi", { it.group == "Pilz" }),
    BIRDS("Vögel", "Birds", { it.group == "Vogel" }),
    MAMMALS("Säugetiere", "Mammals", { it.group == "Säugetier" }),
    REPTILES("Reptilien & Amphibien", "Reptiles & amphibians", { it.group == "Reptil" || it.group == "Amphibie" }),
    INSECTS("Insekten", "Insects", { it.group == "Insekt" }),
    SPIDERS("Spinnentiere", "Arachnids", { it.group == "Spinnentier" }),
    OTHER("Weitere", "Other", { it.group == "Weichtier" || it.group == "Fisch" || it.group == "Meerestier" });

    val label: String get() = tr(de, en)
}

/** «Was lebt hier?»: Arten eines Landes, häufigste zuerst */
@Composable
fun SpeciesListDialog(start: RegionDef, onClose: () -> Unit) {
    val app = RucksackApp.instance
    var region by remember { mutableStateOf(start) }
    var filter by remember { mutableStateOf(SpeciesFilter.DANGER) }
    var query by remember { mutableStateOf("") }
    var all by remember { mutableStateOf<List<Species>?>(null) }
    var open by remember { mutableStateOf<Species?>(null) }
    var picker by remember { mutableStateOf(false) }

    LaunchedEffect(region) {
        all = null
        all = withContext(Dispatchers.Default) { app.atlas.speciesIn(region.id) }
    }
    val shown = remember(all, filter, query) {
        val q = query.trim()
        all.orEmpty().filter { filter.test(it) }.filter {
            q.isEmpty() || it.displayName.contains(q, ignoreCase = true) || it.scientific.contains(q, ignoreCase = true)
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        AppDensity {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("Was lebt hier?", "What lives here?"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(region.displayName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = { picker = true }) { Text(tr("Land", "Country")) }
                        IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = tr("Schliessen", "Close")) }
                    }
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(SpeciesFilter.entries) { f ->
                            FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
                        }
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        placeholder = { Text(tr("Art suchen", "Search species")) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    if (all == null) {
                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    } else {
                        Text(
                            tr("${shown.size} Arten · häufigste zuerst", "${shown.size} species · most common first"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                        )
                        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                            items(shown, key = { it.index }) { s ->
                                SpeciesRow(s) { open = s }
                                HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                            }
                            item {
                                Text(
                                    tr(
                                        "Arten mit Beobachtungen seit 2000 (Daten: GBIF.org), nur Arten, die die Arterkennung kennt. Eine Art kann auch vorkommen, wenn sie hier fehlt.",
                                        "Species with observations since 2000 (data: GBIF.org), only species known to the recognition. A species may occur even if it is missing here.",
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                    modifier = Modifier.padding(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    open?.let { s -> SpeciesDetailDialog(s, onClose = { open = null }, onLeave = onClose) }
    if (picker) CountryPicker(tr("Land wählen", "Choose country"), onPick = { region = it; picker = false }, onDismiss = { picker = false })
}

@Composable
private fun SpeciesRow(s: Species, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp)) {
        Text(s.displayName, fontWeight = FontWeight.SemiBold)
        Text(
            (if (s.hasCommonName) s.scientific + " · " else "") + s.groupLabel,
            style = MaterialTheme.typography.bodySmall,
            fontStyle = if (s.hasCommonName) FontStyle.Italic else FontStyle.Normal,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (s.danger.isNotBlank()) {
            Text("⚠ " + s.dangerText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
        }
    }
}

/**
 * Eine Art mit Verbindungen: Verbreitung auf der Karte, Artikel in der Bibliothek, Frage an die KI.
 * [onLeave]: wird aufgerufen, wenn man zu einem anderen Bereich wechselt (z.B. um die Liste zu schliessen).
 */
@Composable
fun SpeciesDetailDialog(s: Species, onClose: () -> Unit, onLeave: () -> Unit = {}) {
    val app = RucksackApp.instance
    val scope = rememberCoroutineScope()
    val books by app.wiki.books.collectAsState()
    val loaded by app.ai.loadedModel.collectAsState()
    var summary by remember(s) { mutableStateOf<String?>(null) }
    var regions by remember(s) { mutableStateOf<List<RegionDef>>(emptyList()) }
    var noArticle by remember(s) { mutableStateOf(false) }
    LaunchedEffect(s) {
        withContext(Dispatchers.Default) {
            regions = app.atlas.regionsOf(s)
            summary = app.atlas.summary(s)
        }
    }
    fun leave(tab: String) {
        onClose()
        onLeave()
        app.openTab.value = tab
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(s.displayName) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    (if (s.hasCommonName) s.scientific + " · " else "") + s.groupLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = if (s.hasCommonName) FontStyle.Italic else FontStyle.Normal,
                )
                if (s.danger.isNotBlank()) Text("⚠ " + s.dangerText, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                Text(tr("Verbreitung", "Distribution"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                Text(summary ?: "…", style = MaterialTheme.typography.bodySmall)
                if (noArticle) Text(tr("Kein Artikel in deiner Bibliothek gefunden.", "No article found in your library."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                HorizontalDivider()
                if (regions.isNotEmpty()) {
                    TextButton(onClick = {
                        app.mapFocus.value = MapFocus(s.displayName, tr("Nachgewiesen in ${regions.size} Ländern", "Recorded in ${regions.size} countries"), regions.map { it.id })
                        leave("MAP")
                    }) { Text(tr("Verbreitung auf der Karte", "Distribution on the map")) }
                }
                if (books.isNotEmpty()) {
                    TextButton(onClick = {
                        scope.launch {
                            val a = app.wiki.findArticle(speciesNames(s, Lang.english))
                            if (a != null) {
                                app.pendingArticle.value = a.url
                                onClose()
                                onLeave()
                            } else noArticle = true
                        }
                    }) { Text(tr("In der Bibliothek lesen", "Read in the library")) }
                }
                TextButton(onClick = {
                    if (loaded != null) {
                        val q = tr(
                            "Erzähl mir über ${s.displayName} (${s.scientific}): Woran erkenne ich die Art, wo kommt sie vor, und ist sie gefährlich oder giftig?",
                            "Tell me about ${s.displayName} (${s.scientific}): how do I recognise it, where does it occur, and is it dangerous or poisonous?",
                        )
                        app.ai.send(q, aboutSpecies = s)
                    }
                    leave("AI")
                }) { Text(if (loaded != null) tr("Die KI dazu fragen", "Ask the AI about it") else tr("KI-Assistent einrichten", "Set up AI assistant")) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("Schliessen", "Close")) } },
    )
}
