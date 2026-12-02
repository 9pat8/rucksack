@file:OptIn(ExperimentalMaterial3Api::class)

package app.rucksack.ui

import androidx.compose.foundation.layout.Box

import androidx.compose.foundation.combinedClickable

import app.rucksack.core.tr
import app.rucksack.maps.continentLabel

import android.Manifest
import android.net.ConnectivityManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rucksack.RucksackApp
import app.rucksack.core.Storage
import app.rucksack.core.formatBytes
import app.rucksack.maps.Detail
import app.rucksack.maps.JobState
import app.rucksack.maps.MapFile
import app.rucksack.maps.MapJob
import app.rucksack.maps.RegionDef
import app.rucksack.maps.pm.Area
import app.rucksack.maps.pm.TileCover
import java.text.Collator
import java.util.Locale

private const val WORLD_ZOOM = 7
private val continents = listOf("Europa", "Asien", "Afrika", "Nordamerika", "Südamerika", "Ozeanien", "Inseln im Ozean", "Antarktis")

private fun mb(v: Long) = formatBytes(v * 1_000_000L)

@Composable
fun MapManager(currentView: ViewBounds?, onClose: () -> Unit) {
    val lib = RucksackApp.instance.mapLibrary
    val ctx = LocalContext.current
    val files by lib.files.collectAsState()
    val jobs by lib.jobs.collectAsState()

    var detail by rememberSaveable { mutableStateOf(Detail.DETAILED) }
    var continent by rememberSaveable { mutableStateOf("Europa") }
    var query by rememberSaveable { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>() }
    var confirm by remember { mutableStateOf<String?>(null) }
    var toDelete by remember { mutableStateOf<MapFile?>(null) }
    // Mehrfachauswahl zum Löschen
    var selecting by remember { mutableStateOf(false) }
    val marked = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    var deleteMarked by remember { mutableStateOf(false) }

    val langCode = app.rucksack.core.Lang.code
    val collator = remember(langCode) { Collator.getInstance(Locale(langCode)) }
    val regions = remember(langCode) { lib.regions.sortedWith { a, b -> collator.compare(a.displayName, b.displayName) } }
    val shown = remember(continent, query, langCode) {
        val q = query.trim().lowercase()
        if (q.isNotEmpty()) regions.filter { it.name.lowercase().contains(q) || it.displayName.lowercase().contains(q) }
        else regions.filter { it.continent == continent }
    }
    fun estimate(r: RegionDef, d: Detail = detail): Int = lib.sizes.megabytes(r.id, d) ?: 0
    val selectedRegions = regions.filter { it.id in selected }
    val totalMb = selectedRegions.sumOf { estimate(it).toLong() }
    val worldMb = lib.sizes.worldOverview[WORLD_ZOOM] ?: 0

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun startSelected() {
        if (needsNotificationPermission(ctx)) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        for (r in selectedRegions) {
            lib.enqueue(r.displayName, r.id, r.area, detail, estimate(r))
            // Notfall-Orte gleich mitladen (klein)
            if (!RucksackApp.instance.places.has(r)) RucksackApp.instance.places.download(r)
        }
        selected.clear()
    }

    fun requestStart(totalMbRequested: Long, action: () -> Unit, pendingKey: String) {
        val free = Storage.freeBytes(ctx)
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val needed = totalMbRequested * 1_000_000L
        when {
            free in 0 until needed + 300_000_000L ->
                confirm = "space:$pendingKey"
            cm.isActiveNetworkMetered && needed > 200_000_000L ->
                confirm = "metered:$pendingKey"
            else -> action()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Offline-Karten", "Offline maps"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose) { Text(tr("Zur Karte", "To map")) }
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (jobs.isNotEmpty()) {
                item { SectionTitle("Downloads") }
                items(jobs, key = { "job-" + it.id }) { j -> JobRow(j) }
                item {
                    Row {
                        if (jobs.any { it.state == JobState.PAUSED || it.state == JobState.FAILED }) {
                            FilledTonalButton(onClick = { lib.resumeAll() }) { Text(tr("Fortsetzen", "Resume")) }
                            Spacer(Modifier.width(8.dp))
                        }
                        if (jobs.any { it.state == JobState.DOWNLOADING || it.state == JobState.PLANNING || it.state == JobState.WAITING }) {
                            TextButton(onClick = { lib.pauseAll() }) { Text(tr("Pausieren", "Pause")) }
                        }
                    }
                }
            }

            if (files.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            SectionTitle(tr("Auf dem Handy (${formatBytes(files.sumOf { it.bytes })})", "On the phone (${formatBytes(files.sumOf { it.bytes })})"))
                        }
                        if (selecting) {
                            TextButton(onClick = {
                                if (marked.size == files.size) marked.clear() else { marked.clear(); marked.addAll(files.map { it.id }) }
                            }) { Text(tr("Alle", "All")) }
                            TextButton(onClick = { selecting = false; marked.clear() }) { Text(tr("Fertig", "Done")) }
                        } else {
                            TextButton(onClick = { selecting = true }) { Text(tr("Auswählen", "Select")) }
                        }
                    }
                }
                if (selecting && marked.isNotEmpty()) {
                    item {
                        val bytes = files.filter { it.id in marked }.sumOf { it.bytes }
                        Button(onClick = { deleteMarked = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(tr("${marked.size} Karten löschen (${formatBytes(bytes)})", "Delete ${marked.size} maps (${formatBytes(bytes)})"))
                        }
                    }
                }
                items(files, key = { "file-" + it.id }) { f ->
                    val toggle = { if (f.id in marked) marked.remove(f.id) else marked.add(f.id) }
                    Row(
                        Modifier.fillMaxWidth().combinedClickable(
                            onClick = { if (selecting) toggle() },
                            onLongClick = { selecting = true; if (f.id !in marked) marked.add(f.id) },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (selecting) Checkbox(checked = f.id in marked, onCheckedChange = { toggle() })
                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                            Text(f.name, fontWeight = FontWeight.Medium)
                            Text(
                                "${f.detail} · ${formatBytes(f.bytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!selecting) TextButton(onClick = { toDelete = f }) { Text(tr("Löschen", "Delete")) }
                    }
                }
            }

            item {
                val mapRegions = files.mapNotNull { f -> lib.regions.firstOrNull { it.id == f.id } }
                PlacesSection(mapRegions)
            }

            item { SectionTitle(tr("Karten hinzufügen", "Add maps")) }
            item {
                Text(tr("Detailstufe", "Detail level"), style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Detail.entries.forEachIndexed { i, d ->
                        SegmentedButton(
                            selected = detail == d,
                            onClick = { detail = d },
                            shape = SegmentedButtonDefaults.itemShape(i, Detail.entries.size),
                        ) { Text(d.label) }
                    }
                }
                Text(detail.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            item {
                InfoCard {
                    Text(tr("Weltkarte als Übersicht", "World overview map"), fontWeight = FontWeight.SemiBold)
                    Text(
                        tr("Alle Länder, grosse Städte und Hauptverbindungen. Gut als Grundlage, damit die Karte überall etwas zeigt.", "All countries, major cities and main roads. A good base so the map shows something everywhere."),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    val have = files.any { it.id == "WORLD-$WORLD_ZOOM" } || jobs.any { it.id == "WORLD-$WORLD_ZOOM" }
                    if (have) Text(tr("✓ Vorhanden", "✓ Installed"), color = MaterialTheme.colorScheme.primary)
                    else FilledTonalButton(onClick = {
                        requestStart(worldMb.toLong(), {
                            if (needsNotificationPermission(ctx)) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            lib.enqueueWorld(WORLD_ZOOM, worldMb)
                        }, "world")
                    }) { Text(if (worldMb > 0) tr("Herunterladen (ca. ${mb(worldMb.toLong())})", "Download (approx. ${mb(worldMb.toLong())})") else tr("Herunterladen", "Download")) }
                }
            }

            if (currentView != null) {
                item {
                    val v = currentView
                    val area = Area.bbox(v.west, v.south, v.east, v.north)
                    val tiles = TileCover.tileCount(TileCover.cover(area, 0, detail.maxZoom))
                    // grob: 15 KB pro Kachel bei vollem Detail
                    val estMb = (tiles * (if (detail == Detail.MAXIMUM) 25_000L else 14_000L) / 1_000_000L).coerceAtLeast(1)
                    InfoCard {
                        Text(tr("Aktueller Kartenausschnitt", "Current map view"), fontWeight = FontWeight.SemiBold)
                        Text(
                            tr("Genau den Bereich, der gerade auf der Karte zu sehen ist (grob ${mb(estMb)}).", "Exactly the area currently visible on the map (roughly ${mb(estMb)})."),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        FilledTonalButton(onClick = {
                            requestStart(estMb, {
                                if (needsNotificationPermission(ctx)) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                val id = "AREA" + (System.currentTimeMillis() / 1000)
                                lib.enqueue(tr("Eigener Ausschnitt", "Custom area"), id, area, detail, estMb.toInt())
                            }, "view")
                        }) { Text(tr("Ausschnitt herunterladen", "Download area")) }
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(tr("Land suchen", "Search country")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isBlank()) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(continents) { c ->
                            FilterChip(selected = continent == c, onClick = { continent = c }, label = { Text(continentLabel(c)) })
                        }
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val all = shown.all { it.id in selected }
                        TextButton(onClick = {
                            if (all) selected.removeAll(shown.map { it.id }.toSet())
                            else shown.forEach { if (it.id !in selected) selected += it.id }
                        }) { Text(if (all) tr("Keine auswählen", "Select none") else tr("Alle in $continent auswählen", "Select all in ${continentLabel(continent)}")) }
                        Spacer(Modifier.weight(1f))
                        Text(
                            tr("zusammen ca. ${mb(shown.sumOf { estimate(it).toLong() })}", "together approx. ${mb(shown.sumOf { estimate(it).toLong() })}"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            items(shown, key = { "r-" + it.id }) { r ->
                val existing = files.firstOrNull { it.id.startsWith(r.id + "-") }
                val queued = jobs.any { it.id.startsWith(r.id + "-") }
                val checked = r.id in selected
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !queued) {
                        if (checked) selected.remove(r.id) else selected += r.id
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = checked, enabled = !queued, onCheckedChange = { if (it) selected += r.id else selected.remove(r.id) })
                    Column(Modifier.weight(1f)) {
                        Text(r.displayName)
                        val extra = when {
                            queued -> tr("in der Warteschlange", "queued")
                            existing != null -> tr("vorhanden: ${existing.detail}", "installed: ${existing.detail}")
                            else -> null
                        }
                        if (extra != null) Text(extra, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    val e = estimate(r)
                    Text(if (e > 0) tr("ca. ${mb(e.toLong())}", "approx. ${mb(e.toLong())}") else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                Text(
                    tr(
                        "Kartendaten © OpenStreetMap-Mitwirkende, aufbereitet von Protomaps. Die Grössen sind Schätzungen; " +
                            "die genaue Grösse steht nach dem Start des Downloads fest. Ländergrenzen: Natural Earth.",
                        "Map data © OpenStreetMap contributors, prepared by Protomaps. Sizes are estimates; " +
                            "the exact size is known once the download has started. Borders: Natural Earth.",
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }

        if (selected.isNotEmpty()) {
            HorizontalDivider()
            Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("${selected.size} ausgewählt · ${detail.label}", "${selected.size} selected · ${detail.label}"), fontWeight = FontWeight.SemiBold)
                        Text(tr("ca. ${mb(totalMb)} · frei: ${formatBytes(Storage.freeBytes(ctx))}", "approx. ${mb(totalMb)} · free: ${formatBytes(Storage.freeBytes(ctx))}"), style = MaterialTheme.typography.bodySmall)
                    }
                    Button(onClick = { requestStart(totalMb, { startSelected() }, "selected") }) { Text(tr("Herunterladen", "Download")) }
                }
            }
        }
    }

    confirm?.let { c ->
        val (kind, key) = c.split(":", limit = 2).let { it[0] to it[1] }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(tr("Trotzdem herunterladen?", "Download anyway?")) },
            text = {
                Text(
                    if (kind == "space") tr("Auf dem Handy ist dafür wahrscheinlich nicht genug Speicher frei (${formatBytes(Storage.freeBytes(ctx))}).", "There is probably not enough free storage on the phone (${formatBytes(Storage.freeBytes(ctx))}).")
                    else tr("Du bist nicht im WLAN. Die Karten können dein Datenvolumen aufbrauchen.", "You are not on Wi-Fi. The maps may use up your mobile data.")
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    when (key) {
                        "selected" -> startSelected()
                        "world" -> lib.enqueueWorld(WORLD_ZOOM, worldMb)
                        "view" -> currentView?.let { v ->
                            lib.enqueue(tr("Eigener Ausschnitt", "Custom area"), "AREA" + (System.currentTimeMillis() / 1000), Area.bbox(v.west, v.south, v.east, v.north), detail, 0)
                        }
                    }
                }) { Text(tr("Ja", "Yes")) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(tr("Abbrechen", "Cancel")) } },
        )
    }

    if (deleteMarked) {
        val list = files.filter { it.id in marked }
        val bytes = list.sumOf { it.bytes }
        AlertDialog(
            onDismissRequest = { deleteMarked = false },
            title = { Text(tr("Karten löschen?", "Delete maps?")) },
            text = {
                Text(
                    tr("${list.size} Karten (${formatBytes(bytes)}) werden vom Handy gelöscht: ", "${list.size} maps (${formatBytes(bytes)}) will be deleted from the phone: ") +
                        list.joinToString(", ") { it.name },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    lib.deleteAll(list)
                    marked.clear()
                    selecting = false
                    deleteMarked = false
                }) { Text(tr("Löschen", "Delete")) }
            },
            dismissButton = { TextButton(onClick = { deleteMarked = false }) { Text(tr("Abbrechen", "Cancel")) } },
        )
    }

    toDelete?.let { f ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(tr("Karte löschen?", "Delete map?")) },
            text = { Text(tr("${f.name} (${formatBytes(f.bytes)}) wird vom Handy gelöscht.", "${f.name} (${formatBytes(f.bytes)}) will be deleted from the phone.")) },
            confirmButton = {
                TextButton(onClick = {
                    lib.delete(f)
                    toDelete = null
                }) { Text(tr("Löschen", "Delete")) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text(tr("Abbrechen", "Cancel")) } },
        )
    }
}

@Composable
private fun JobRow(j: MapJob) {
    val lib = RucksackApp.instance.mapLibrary
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${j.name} · ${j.detailLabel}" + if (j.parts > 1) tr(" · Teil ${j.part} von ${j.parts}", " · part ${j.part} of ${j.parts}") else "",
                    fontWeight = FontWeight.Medium,
                )
                val status = when (j.state) {
                    JobState.WAITING -> tr("Wartet", "Waiting") + if (j.estimateMb > 0) tr(" · ca. ${mb(j.estimateMb.toLong())}", " · approx. ${mb(j.estimateMb.toLong())}") else ""
                    JobState.PLANNING -> tr("Wird vorbereitet …", "Preparing …")
                    JobState.DOWNLOADING -> tr("${formatBytes(j.done)} von ${formatBytes(j.total)}", "${formatBytes(j.done)} of ${formatBytes(j.total)}")
                    JobState.PAUSED -> tr("Pausiert", "Paused") + if (j.total > 0) " bei ${(j.progress * 100).toInt()} %" else ""
                    JobState.FAILED -> tr("Fehler: ${j.error}", "Error: ${j.error}")
                }
                Text(
                    status,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (j.state == JobState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { lib.remove(j) }) { Text(tr("Entfernen", "Remove")) }
        }
        when (j.state) {
            JobState.DOWNLOADING -> ProgressBar({ j.progress }, Modifier.fillMaxWidth())
            JobState.PLANNING -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            else -> {}
        }
    }
}
