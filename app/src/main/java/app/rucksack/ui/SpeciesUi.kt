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

/** Gruppen für die Artenliste eines Landes */
enum class SpeciesFilter(private val de: String, private val en: String, val test: (Species) -> Boolean) {
    ALL("Alle", "All", { true }),
    PLANTS("Pflanzen", "Plants", { it.group == "Pflanze" }),
    FUNGI("Pilze", "Fungi", { it.group == "Pilz" }),
    ANIMALS("Tiere", "Animals", { it.isAnimal }),
    BIRDS("Vögel", "Birds", { it.group == "Vogel" }),
    MAMMALS("Säugetiere", "Mammals", { it.group == "Säugetier" }),
    REPTILES("Reptilien & Amphibien", "Reptiles & amphibians", { it.group == "Reptil" || it.group == "Amphibie" }),
    INSECTS("Insekten", "Insects", { it.group == "Insekt" }),
    SPIDERS("Spinnentiere", "Arachnids", { it.group == "Spinnentier" }),
    OTHER("Weitere", "Other", { it.group == "Weichtier" || it.group == "Fisch" || it.group == "Meerestier" });

    val label: String get() = tr(de, en)

    /** Gruppe mit Pflanzen bzw. Pilzen (Kurzfilter giftig/essbar) oder mit Tieren (gefährlich/ungefährlich) */
    val hasPlants: Boolean get() = this == ALL || this == PLANTS || this == FUNGI
    val hasAnimals: Boolean get() = this != PLANTS && this != FUNGI
}

/** Kurzfilter: bei Pflanzen und Pilzen giftig/essbar, bei Tieren gefährlich/ungefährlich */
enum class SpeciesQuick(private val de: String, private val en: String, val forPlants: Boolean, val test: (Species) -> Boolean) {
    POISONOUS("Giftig", "Poisonous", true, { !it.isAnimal && it.danger.isNotBlank() }),
    EDIBLE("Essbar", "Edible", true, { !it.isAnimal && it.edible }),
    DANGEROUS("Gefährlich", "Dangerous", false, { it.isAnimal && it.danger.isNotBlank() }),
    HARMLESS("Ungefährlich", "Harmless", false, { it.isAnimal && it.danger.isBlank() });

    val label: String get() = tr(de, en)

    fun availableFor(g: SpeciesFilter) = if (forPlants) g.hasPlants else g.hasAnimals

    /** Hinweis über der Liste: was der Filter bedeutet und was nicht */
    val note: String
        get() = when (this) {
            POISONOUS, DANGEROUS -> tr(
                "Nur Arten mit bekanntem Warnhinweis. Fehlt eine Art hier, kann sie trotzdem giftig oder gefährlich sein.",
                "Only species with a known warning. A species missing here can still be poisonous or dangerous.",
            )
            EDIBLE -> tr(
                "Essbar heisst: Teile der Art werden gegessen – oft nur bestimmte Teile, reif oder gekocht. Viele essbare Arten haben giftige Doppelgänger. Nie etwas allein aufgrund der App essen, Pilze immer von einer Fachperson kontrollieren lassen.",
                "Edible means: parts of the species are eaten – often only certain parts, ripe or cooked. Many edible species have poisonous look-alikes. Never eat anything based on the app alone, and always have mushrooms checked by an expert.",
            )
            HARMLESS -> tr(
                "Kein Warnhinweis bekannt. Wildtiere trotzdem nicht anfassen oder füttern – auch kleine Tiere können beissen oder Krankheiten übertragen.",
                "No known warning. Still do not touch or feed wild animals – even small animals can bite or transmit diseases.",
            )
        }
}

/** «Was lebt hier?»: Arten eines Landes, häufigste zuerst */
@Composable
fun SpeciesListDialog(start: RegionDef, onClose: () -> Unit) {
    val app = RucksackApp.instance
    var region by remember { mutableStateOf(start) }
    var filter by remember { mutableStateOf(SpeciesFilter.ALL) }
    var quick by remember { mutableStateOf<SpeciesQuick?>(null) }
    var query by remember { mutableStateOf("") }
    var all by remember { mutableStateOf<List<Species>?>(null) }
    var open by remember { mutableStateOf<Species?>(null) }
    var picker by remember { mutableStateOf(false) }

    LaunchedEffect(region) {
        all = null
        all = withContext(Dispatchers.Default) { app.atlas.speciesIn(region.id) }
    }
    val shown = remember(all, filter, quick, query) {
        val q = query.trim()
        all.orEmpty().filter { filter.test(it) && (quick?.test?.invoke(it) ?: true) }.filter {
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
                            FilterChip(selected = filter == f, onClick = {
                                filter = f
                                if (quick?.availableFor(f) == false) quick = null
                            }, label = { Text(f.label) })
                        }
                    }
                    // Kurzfilter passend zur Gruppe
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(SpeciesQuick.entries.filter { it.availableFor(filter) }) { k ->
                            FilterChip(
                                selected = quick == k,
                                onClick = { quick = if (quick == k) null else k },
                                label = { Text(k.label) },
                                leadingIcon = when (k) {
                                    SpeciesQuick.POISONOUS, SpeciesQuick.DANGEROUS -> ({ Text("⚠") })
                                    SpeciesQuick.EDIBLE -> ({ Text("🍴") })
                                    SpeciesQuick.HARMLESS -> null
                                },
                            )
                        }
                    }
                    quick?.let { k ->
                        Text(
                            k.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (k == SpeciesQuick.EDIBLE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (k == SpeciesQuick.EDIBLE) FontWeight.Medium else null,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                        )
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
        if (s.edible) {
            Text(edibleLine(s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
        }
    }
}

/** «Essbar» bzw. «Essbar: Himbeere» (eigener Text, weil «Essbar» als Filter in manchen Sprachen Mehrzahl ist) */
fun edibleLine(s: Species): String {
    val food = s.foodName
    val label = tr("Essbar: ", "Edible: ")
    return if (food.isEmpty()) label.trimEnd().trimEnd(':', '：').trimEnd() else label + food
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
                if (s.edible) {
                    Text(edibleLine(s), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    Text(SpeciesQuick.EDIBLE.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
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
