package app.rucksack.ui

import android.location.Location
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rucksack.RucksackApp
import app.rucksack.core.formatBytes
import app.rucksack.core.tr
import app.rucksack.maps.RegionDef
import app.rucksack.maps.continentLabel
import app.rucksack.places.Place
import app.rucksack.places.PlaceKind
import app.rucksack.places.PlaceParser
import app.rucksack.places.PlacesLibrary
import java.text.DateFormat
import java.util.Date

@Composable
fun PlaceIcon(kind: PlaceKind, size: Int = 22) {
    val bmp = remember(kind) { MapLayers.icon(kind, 72).asImageBitmap() }
    Image(bmp, contentDescription = null, modifier = Modifier.size(size.dp))
}

/** Knopf «Orte» auf der Karte: welche Notfall-Orte angezeigt werden */
@Composable
fun PlacesMenu(expanded: Boolean, onDismiss: () -> Unit, onManage: () -> Unit) {
    val app = RucksackApp.instance
    val places = app.places
    val sets by places.sets.collectAsState()
    val visible by places.visible.collectAsState()
    val status by places.status.collectAsState()
    val files by app.mapLibrary.files.collectAsState()
    val counts = remember(sets) { sets.flatMap { it.places }.groupingBy { it.kind }.eachCount() }
    // Länder mit Karte, aber noch ohne Notfall-Orte
    val missing = remember(files, sets, status) {
        files.mapNotNull { f -> app.mapLibrary.regions.firstOrNull { it.id == f.id } }
            .filter { r -> sets.none { it.id == r.id } && status[r.id] == null }
    }
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        // laufender Download
        status.entries.firstOrNull { it.value is PlacesLibrary.Status.Running }?.let { (id, st) ->
            st as PlacesLibrary.Status.Running
            val name = app.mapLibrary.regions.firstOrNull { it.id == id }?.displayName ?: id
            val waiting = status.count { it.value is PlacesLibrary.Status.Waiting }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).width(260.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    tr("$name wird geladen", "Loading $name") +
                        (if (st.parts > 1) tr(" (Teil ${st.part}/${st.parts})", " (part ${st.part}/${st.parts})") else "") +
                        (if (waiting > 0) " · " + tr("$waiting Länder warten", "$waiting countries waiting") else ""),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (missing.isNotEmpty()) {
            DropdownMenuItem(
                text = { Text(tr("Für meine Karten laden (${missing.size})", "Load for my maps (${missing.size})"), fontWeight = FontWeight.SemiBold) },
                onClick = { places.downloadAll(missing) },
            )
        }
        if (sets.isEmpty() && status.isEmpty()) {
            Text(
                tr(
                    "Noch keine Notfall-Orte geladen. Lade sie für die Länder, die du brauchst – danach funktionieren sie offline.",
                    "No emergency places loaded yet. Load them for the countries you need – after that they work offline.",
                ),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).width(260.dp),
            )
        }
        for (k in PlaceKind.entries) {
            DropdownMenuItem(
                leadingIcon = { PlaceIcon(k) },
                text = { Text(k.label + (counts[k]?.let { " ($it)" } ?: "")) },
                trailingIcon = { Checkbox(checked = k in visible, onCheckedChange = { places.setVisible(k, it) }) },
                onClick = { places.setVisible(k, k !in visible) },
            )
        }
        HorizontalDivider()
        DropdownMenuItem(text = { Text(tr("Notfall-Orte laden …", "Load emergency places …")) }, onClick = {
            onDismiss()
            onManage()
        })
    }
}

/** Angaben zu einem angetippten Ort. Telefonnummern nur als Text – die App ruft nie an. */
@Composable
fun PlaceCard(place: Place, myLocation: Location?, onClose: () -> Unit, modifier: Modifier = Modifier) {
    InfoCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PlaceIcon(place.kind, 28)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(place.name.ifBlank { place.kind.label }, fontWeight = FontWeight.SemiBold, maxLines = 2)
                val dist = myLocation?.let {
                    val r = FloatArray(1)
                    Location.distanceBetween(it.latitude, it.longitude, place.lat, place.lon, r)
                    r[0]
                }
                Text(
                    place.kind.label + (dist?.let { " · " + formatDistance(it) } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = tr("Schliessen", "Close")) }
        }
        place.details.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text(
            "%.5f, %.5f".format(java.util.Locale.ROOT, place.lat, place.lon) + " · " + tr("Daten: OpenStreetMap", "Data: OpenStreetMap"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
        )
    }
}

fun formatDistance(m: Float): String = when {
    m < 1000 -> "${(m / 10).toInt() * 10} m"
    m < 10_000 -> "%.1f km".format(m / 1000)
    else -> "${(m / 1000).toInt()} km"
}

/** Abschnitt in «Karten verwalten»: Notfall-Orte pro Land laden und löschen */
@Composable
fun PlacesSection(mapRegions: List<RegionDef>) {
    val app = RucksackApp.instance
    val places = app.places
    val sets by places.sets.collectAsState()
    val status by places.status.collectAsState()
    var picker by remember { mutableStateOf(false) }
    var continentPicker by remember { mutableStateOf(false) }
    val regions = app.mapLibrary.regions
    val missing = mapRegions.filter { r -> sets.none { it.id == r.id } && status[r.id] !is PlacesLibrary.Status.Running }

    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Notfall-Orte", "Emergency places"), fontWeight = FontWeight.SemiBold)
                Text(
                    tr(
                        "Spitäler, Arztpraxen, Apotheken, Drogerien, Defibrillatoren, Rettung, Feuerwehr, Polizei, Schutzräume, Bunker und Notfalltreffpunkte aus OpenStreetMap. Pro Land wenige MB.",
                        "Hospitals, doctors, pharmacies, drugstores, defibrillators, ambulance, fire and police stations, shelters, bunkers and emergency meeting points from OpenStreetMap. A few MB per country.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            PlaceKind.entries.forEach { PlaceIcon(it, 18) }
        }
        sets.forEach { s ->
            val name = regions.firstOrNull { it.id == s.id }?.displayName ?: s.name
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(name, fontWeight = FontWeight.Medium)
                    Text(
                        tr("${s.places.size} Orte · Stand ", "${s.places.size} places · as of ") + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(s.date)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (s.partial) {
                        Text(
                            tr(
                                "Nur teilweise geladen – die Server waren überlastet. Später nochmals «Aktualisieren».",
                                "Only partly loaded – the servers were overloaded. Tap “Update” again later.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else if (s.format < PlaceParser.FORMAT) {
                        Text(
                            tr(
                                "Aktualisieren, um auch Arztpraxen, Defibrillatoren sowie Rettung, Feuerwehr und Polizei zu sehen.",
                                "Update to also see doctors, defibrillators and ambulance, fire and police stations.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                TextButton(onClick = { regions.firstOrNull { it.id == s.id }?.let { places.download(it) } }) { Text(tr("Aktualisieren", "Update")) }
                TextButton(onClick = { places.delete(s.id) }) { Text(tr("Löschen", "Delete")) }
            }
        }
        val waiting = status.count { it.value is PlacesLibrary.Status.Waiting }
        if (waiting > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("$waiting Länder warten", "$waiting countries waiting"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { places.cancelWaiting() }) { Text(tr("Abbrechen", "Cancel")) }
            }
        }
        status.forEach { (id, st) ->
            val name = regions.firstOrNull { it.id == id }?.displayName ?: id
            when (st) {
                is PlacesLibrary.Status.Waiting -> {}
                is PlacesLibrary.Status.Running -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        tr("$name wird geladen", "Loading $name") +
                            (if (st.parts > 1) tr(" (Teil ${st.part}/${st.parts})", " (part ${st.part}/${st.parts})") else "") + " … " +
                            if (st.bytes > 0) formatBytes(st.bytes) else tr("(Server sucht, kann 1–3 Minuten dauern)", "(server is searching, may take 1–3 minutes)"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                is PlacesLibrary.Status.Failed -> Column {
                    Text("$name: ${st.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Row {
                        TextButton(onClick = { regions.firstOrNull { it.id == id }?.let { places.download(it) } }) { Text(tr("Nochmals versuchen", "Try again")) }
                        TextButton(onClick = { places.clearError(id) }) { Text("OK") }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (missing.isNotEmpty()) {
                FilledTonalButton(onClick = { places.downloadAll(missing) }) {
                    Text(tr("Für meine Karten laden (${missing.size})", "Load for my maps (${missing.size})"))
                }
            }
            OutlinedButton(onClick = { picker = true }) { Text(tr("Land", "Country")) }
            OutlinedButton(onClick = { continentPicker = true }) { Text(tr("Kontinent", "Continent")) }
        }
        if (places.totalPlaces > 600_000) {
            Text(
                tr("Sehr viele Orte geladen (${places.totalPlaces}). Die Karte kann dadurch langsamer werden.", "Very many places loaded (${places.totalPlaces}). The map may become slower."),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Text(
            tr(
                "Hinweis: Private Schutzräume sind nicht öffentlich verzeichnet. Welcher Schutzraum für dich vorgesehen ist, weiss deine Gemeinde.",
                "Note: private shelters are not publicly listed. Your municipality knows which shelter is assigned to you.",
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
        )
    }

    if (continentPicker) {
        val continents = regions.groupBy { it.continent }.filterKeys { it != "Antarktis" }
        AlertDialog(
            onDismissRequest = { continentPicker = false },
            title = { Text(tr("Ganzen Kontinent laden", "Load a whole continent")) },
            text = {
                Column {
                    Text(
                        tr(
                            "Lädt alle Länder nacheinander. Das dauert je nach Kontinent eine halbe bis mehrere Stunden und braucht WLAN. Ganze Kontinente ergeben sehr viele Orte, die Karte kann dadurch langsamer werden.",
                            "Loads all countries one after another. Depending on the continent this takes half an hour to several hours and needs Wi-Fi. Whole continents add up to very many places, which can make the map slower.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    continents.toList().sortedBy { continentLabel(it.first) }.forEach { (c, list) ->
                        Text(
                            continentLabel(c) + tr(" (${list.size} Länder)", " (${list.size} countries)"),
                            modifier = Modifier.fillMaxWidth().clickable {
                                continentPicker = false
                                places.downloadAll(list.filter { r -> sets.none { it.id == r.id } }.sortedByDescending { it.population })
                            }.padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { continentPicker = false }) { Text(tr("Abbrechen", "Cancel")) } },
        )
    }

    if (picker) {
        CountryPicker(
            title = tr("Notfall-Orte laden", "Load emergency places"),
            onPick = { r ->
                picker = false
                places.download(r)
            },
            onDismiss = { picker = false },
        )
    }
}

/** Land aus der Liste wählen (mit Suche) */
@Composable
fun CountryPicker(title: String, onPick: (RegionDef) -> Unit, onDismiss: () -> Unit) {
    val regions = RucksackApp.instance.mapLibrary.regions
    var q by remember { mutableStateOf("") }
    val langCode = app.rucksack.core.Lang.code
    val collator = remember(langCode) { java.text.Collator.getInstance(java.util.Locale(langCode)) }
    val sorted = remember(langCode) { regions.sortedWith { a, b -> collator.compare(a.displayName, b.displayName) } }
    val shown = sorted.filter { q.isBlank() || it.displayName.contains(q.trim(), ignoreCase = true) || it.name.contains(q.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = q,
                    onValueChange = { q = it },
                    singleLine = true,
                    placeholder = { Text(tr("Land suchen", "Search country")) },
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(shown, key = { it.id }) { r ->
                        Text(
                            r.displayName,
                            modifier = Modifier.fillMaxWidth().clickable { onPick(r) }.padding(vertical = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Abbrechen", "Cancel")) } },
    )
}
