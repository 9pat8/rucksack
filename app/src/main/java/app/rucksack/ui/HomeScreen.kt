package app.rucksack.ui

import app.rucksack.core.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.IconButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rucksack.RucksackApp
import app.rucksack.core.Storage
import app.rucksack.core.formatBytes

@Composable
fun HomeScreen(onOpen: (Tab) -> Unit) {
    var settings by rememberSaveable { mutableStateOf(false) }
    if (settings) {
        SettingsScreen { settings = false }
        return
    }
    val app = RucksackApp.instance
    val ctx = LocalContext.current
    val books by app.wiki.books.collectAsState()
    val mapFiles by app.mapLibrary.files.collectAsState()
    val mapJobs by app.mapLibrary.jobs.collectAsState()
    val loaded by app.ai.loadedModel.collectAsState()
    val downloads by app.downloads.active.collectAsState()
    val models = remember(downloads.size, loaded) { app.ai.localModels() }

    val free = remember(downloads.size, books.size) { Storage.freeBytes(ctx) }
    val total = remember { Storage.totalBytes(ctx) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text("Rucksack", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    tr("Wissen, Karten, Naturführer und KI – auf deinem Handy, ohne Internet.", "Knowledge, maps, nature guide and AI – on your phone, without internet."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { settings = true }) {
                Icon(Icons.Filled.Settings, contentDescription = tr("Einstellungen", "Settings"))
            }
        }

        InfoCard {
            Text(tr("Speicher", "Storage"), fontWeight = FontWeight.SemiBold)
            if (total > 0) {
                LinearProgressIndicator(
                    progress = { (1f - free.toFloat() / total).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(tr("${formatBytes(free)} frei von ${formatBytes(total)}", "${formatBytes(free)} free of ${formatBytes(total)}"), style = MaterialTheme.typography.bodySmall)
        }

        val wikiDone = books.isNotEmpty()
        val mapDone = mapFiles.isNotEmpty()
        val aiDone = models.isNotEmpty()

        StepCard(
            done = wikiDone,
            title = tr("Wissen", "Library"),
            text = if (wikiDone) tr("${books.size} Bibliothek(en): ", "${books.size} book(s): ") + books.joinToString { it.title }
            else tr("Lade Wikipedia oder andere Nachschlagewerke herunter.", "Download Wikipedia or other reference works."),
            button = if (wikiDone) tr("Öffnen", "Open") else tr("Einrichten", "Set up"),
            onClick = { onOpen(Tab.WIKI) },
        )
        StepCard(
            done = mapDone,
            title = tr("Karte", "Map"),
            text = when {
                mapFiles.isNotEmpty() -> tr("${mapFiles.size} Karte(n): ", "${mapFiles.size} map(s): ") + mapFiles.joinToString { it.name } +
                    if (mapJobs.isNotEmpty()) tr(" · ${mapJobs.size} im Download", " · ${mapJobs.size} downloading") else ""
                mapJobs.isNotEmpty() -> tr("${mapJobs.size} Karte(n) im Download", "${mapJobs.size} map(s) downloading")
                else -> tr("Lade die Weltkarte und die Länder herunter, die du brauchst.", "Download the world map and the countries you need.")
            },
            button = if (mapDone) tr("Öffnen", "Open") else tr("Einrichten", "Set up"),
            onClick = { onOpen(Tab.MAP) },
        )
        val natureDone by app.nature.installed.collectAsState()
        StepCard(
            done = natureDone,
            title = tr("Natur", "Nature"),
            text = if (natureDone) tr("Arterkennung bereit: Pflanzen, Pilze und Tiere fotografieren und bestimmen.", "Species recognition ready: photograph and identify plants, fungi and animals.")
            else tr("Pflanzen, Pilze und Tiere per Foto bestimmen – rund 90 000 Arten weltweit, offline.", "Identify plants, fungi and animals by photo – about 90,000 species worldwide, offline."),
            button = if (natureDone) tr("Öffnen", "Open") else tr("Einrichten", "Set up"),
            onClick = { onOpen(Tab.NATURE) },
        )
        StepCard(
            done = aiDone,
            title = tr("KI-Assistent", "AI assistant"),
            text = when {
                loaded != null -> tr("Bereit: ${loaded!!.name}", "Ready: ${loaded!!.name}")
                aiDone -> tr("${models.size} Modell(e) heruntergeladen.", "${models.size} model(s) downloaded.")
                else -> tr("Lade ein Sprachmodell herunter, das direkt auf dem Handy läuft.", "Download a language model that runs directly on your phone.")
            },
            button = if (aiDone) tr("Öffnen", "Open") else tr("Einrichten", "Set up"),
            onClick = { onOpen(Tab.AI) },
        )

        if (downloads.isNotEmpty()) {
            SectionTitle("Downloads")
            InfoCard {
                downloads.forEach { d -> DownloadRow(d, onRetry = { app.downloads.retry(d.id) }) { app.downloads.cancel(d.id) } }
            }
        }

        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                tr("Tipp: Lade alles im WLAN herunter, solange du Internet hast. Danach funktioniert die App komplett offline.", "Tip: download everything over Wi-Fi while you have internet. After that the app works completely offline."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = { settings = true }) { Text(tr("Einstellungen, Sprache, Hinweis und Haftung", "Settings, language, notice and liability")) }
    }
}

@Composable
private fun StepCard(done: Boolean, title: String, text: String, button: String, onClick: () -> Unit) {
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = if (done) tr("Erledigt", "Done") else null,
                tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = onClick) { Text(button) }
        }
    }
}
