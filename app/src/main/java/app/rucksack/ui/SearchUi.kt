package app.rucksack.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.rucksack.RucksackApp
import app.rucksack.core.tr
import app.rucksack.search.SearchHit
import app.rucksack.search.SearchIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Suchfeld mit Trefferliste über der Karte */
@Composable
fun MapSearchPanel(
    center: () -> Pair<Double, Double>,
    hasMaps: Boolean,
    onPick: (SearchHit) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val app = RucksackApp.instance
    val state by app.search.state.collectAsState()
    val sets by app.places.sets.collectAsState()
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<SearchHit>?>(null) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query, sets, state is SearchIndex.State.Idle) {
        val q = query.trim()
        if (q.length < 2) {
            hits = null
            return@LaunchedEffect
        }
        delay(250)
        val (lat, lon) = center()
        hits = withContext(Dispatchers.IO) { app.search.search(q, lat, lon, sets) }
    }

    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                singleLine = true,
                placeholder = { Text(tr("Ort, Strasse oder Adresse", "Place, street or address")) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    IconButton(onClick = { if (query.isEmpty()) onClose() else query = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = tr("Schliessen", "Close"))
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    keyboard?.hide()
                    hits?.firstOrNull()?.let(onPick)
                }),
            )
            (state as? SearchIndex.State.Building)?.let { b ->
                Text(
                    tr("Suchindex wird erstellt: ${b.name} (${(b.progress * 100).toInt()} %)", "Building search index: ${b.name} (${(b.progress * 100).toInt()} %)"),
                    style = MaterialTheme.typography.bodySmall,
                )
                LinearProgressIndicator(progress = { b.progress }, modifier = Modifier.fillMaxWidth())
            }
            when {
                !hasMaps -> Hint(tr("Für die Suche zuerst eine Karte herunterladen.", "Download a map first to search it."))
                hits == null -> Hint(tr("z.B. «Laufen», «Bahnhofstrasse 12» oder «Apotheke»", "e.g. “Laufen”, “Bahnhofstrasse 12” or “pharmacy”"))
                hits!!.isEmpty() -> {
                    Hint(tr("Keine Treffer", "No results"))
                    if (NUMBER.containsMatchIn(query)) Hint(tr(
                        "Hausnummer nicht gefunden. Hausnummern enthalten nur Karten mit der Detailstufe «Maximal».",
                        "House number not found. Only maps with the detail level “Maximum” contain house numbers.",
                    ))
                }
                else -> LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    // Hausnummer gesucht, aber keine gefunden: gibt es nur in Karten der Detailstufe «Maximal»
                    if (NUMBER.containsMatchIn(query) && hits!!.none { it.type == SearchIndex.Type.ADDRESS }) {
                        item {
                            Hint(tr(
                                "Hausnummer nicht gefunden. Hausnummern enthalten nur Karten mit der Detailstufe «Maximal».",
                                "House number not found. Only maps with the detail level “Maximum” contain house numbers.",
                            ))
                        }
                    }
                    items(hits!!) { h ->
                        HitRow(h) {
                            keyboard?.hide()
                            onPick(h)
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

private val NUMBER = Regex("(^|\\s)\\d{1,4}[a-zA-Z]?(\\s|$)")

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun HitRow(h: SearchHit, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        val kind = h.placeKind
        if (kind != null) {
            PlaceIcon(kind, 22)
        } else {
            Icon(
                when (h.type) {
                    SearchIndex.Type.ADDRESS -> Icons.Filled.Home
                    SearchIndex.Type.PLACE -> Icons.Filled.LocationOn
                    else -> Icons.Filled.Place
                },
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(h.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val type = when (h.type) {
                SearchIndex.Type.PLACE -> tr("Ortschaft", "Place")
                SearchIndex.Type.STREET -> tr("Strasse", "Street")
                SearchIndex.Type.ADDRESS -> tr("Adresse", "Address")
                SearchIndex.Type.POI, SearchIndex.Type.EMERGENCY -> ""
            }
            val sub = listOf(type, h.context).filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}
