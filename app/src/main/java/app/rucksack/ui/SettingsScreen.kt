package app.rucksack.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rucksack.RucksackApp
import app.rucksack.core.AppSettings
import app.rucksack.core.Storage
import app.rucksack.core.formatBytes
import app.rucksack.core.tr
import app.rucksack.core.tx
import app.rucksack.core.Language
import app.rucksack.core.Lang
import kotlin.math.abs

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var showConsent by remember { mutableStateOf(false) }
    var showLicenses by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("Zurück", "Back")) }
            Text(tr("Einstellungen", "Settings"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionTitle(tr("Darstellung", "Appearance"))
            InfoCard {
                Text(tr("Design", "Theme"), fontWeight = FontWeight.SemiBold)
                val opts = listOf(
                    AppSettings.Theme.SYSTEM to tr("Wie Handy", "System"),
                    AppSettings.Theme.LIGHT to tr("Hell", "Light"),
                    AppSettings.Theme.DARK to tr("Dunkel", "Dark"),
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    opts.forEachIndexed { i, (t, label) ->
                        SegmentedButton(
                            selected = AppSettings.theme == t,
                            onClick = { AppSettings.select(t) },
                            shape = SegmentedButtonDefaults.itemShape(i, opts.size),
                        ) { Text(label, maxLines = 1) }
                    }
                }
            }
            InfoCard {
                FontSizeSetting()
            }
            InfoCard {
                SwitchRow(
                    title = tr("Artikel dunkel darstellen", "Dark articles"),
                    text = tr(
                        "Wikipedia und andere Bücher im dunklen Design ebenfalls dunkel anzeigen.",
                        "Show Wikipedia and other books dark as well when the dark theme is on.",
                    ),
                    checked = AppSettings.darkArticles,
                    onChange = { AppSettings.selectDarkArticles(it) },
                )
                HorizontalDivider()
                SwitchRow(
                    title = tr("Bildschirm anlassen", "Keep screen on"),
                    text = tr(
                        "Solange die App offen ist, schaltet sich der Bildschirm nicht aus – praktisch beim Lesen einer Anleitung. Braucht mehr Akku.",
                        "While the app is open, the screen stays on – handy when following instructions. Uses more battery.",
                    ),
                    checked = AppSettings.keepScreenOn,
                    onChange = { AppSettings.selectKeepScreenOn(it) },
                )
            }

            SectionTitle(tr("Sprache", "Language"))
            InfoCard {
                LanguagePicker(Modifier.fillMaxWidth())
                Text(
                    tr("«Automatisch» folgt der Sprache des Handys.", "“Automatic” follows the phone's language."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (Lang.current != Language.DE && Lang.current != Language.EN) {
                    Text(
                        tx("The emergency handbook and the species names only exist in German and English, so they are shown in English here. This translation was made with AI and may contain errors."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionTitle(tr("Speicher", "Storage"))
            StorageCard()

            SectionTitle(tr("Datenschutz", "Privacy"))
            InfoCard {
                Text(
                    tr(
                        "Alles bleibt auf deinem Gerät: Fragen an die KI, Fotos, Standort und Suchen werden nirgends hin gesendet. " +
                            "Die App kontaktiert niemanden. Internet braucht es nur für Downloads, die du selbst startest.",
                        "Everything stays on your device: questions to the AI, photos, location and searches are not sent anywhere. " +
                            "The app never contacts anyone. Internet is only needed for downloads you start yourself.",
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            SectionTitle(tr("Über die App", "About"))
            InfoCard {
                val ctx = LocalContext.current
                val version = remember {
                    try {
                        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
                    } catch (e: Exception) {
                        null
                    }
                }
                Text("Rucksack ${version.orEmpty()}", fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { showConsent = true }) { Text(tr("Hinweis und Haftung", "Notice and liability")) }
                TextButton(onClick = { showLicenses = true }) { Text(tr("Quellen und Lizenzen", "Sources and licenses")) }
            }
        }
    }
    if (showConsent) ConsentDialog { showConsent = false }
    if (showLicenses) {
        AlertDialog(
            onDismissRequest = { showLicenses = false },
            title = { Text(tr("Quellen und Lizenzen", "Sources and licenses")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LICENSES.forEach { (name, what) ->
                        Column {
                            Text(name, fontWeight = FontWeight.SemiBold)
                            Text(what, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showLicenses = false }) { Text(tr("Schliessen", "Close")) } },
        )
    }
}

private val LICENSES: List<Pair<String, String>>
    get() = listOf(
        "Kiwix (libkiwix, libzim)" to tr("ZIM-Dateien lesen und teilen – GPL-3.0", "Reading and sharing ZIM files – GPL-3.0"),
        "Wikipedia & Co." to tr("Inhalte der Nachschlagewerke – meist CC BY-SA", "Content of the reference works – mostly CC BY-SA"),
        "MapLibre Native" to "BSD-2-Clause",
        "OpenStreetMap / Protomaps" to tr("Kartendaten © OpenStreetMap-Mitwirkende – ODbL", "Map data © OpenStreetMap contributors – ODbL"),
        "Natural Earth" to tr("Ländergrenzen – gemeinfrei", "Country borders – public domain"),
        tr("Notfall-Orte", "Emergency places") to tr("© OpenStreetMap-Mitwirkende (planet.openstreetmap.org bzw. Overpass-API) – ODbL", "© OpenStreetMap contributors (planet.openstreetmap.org or the Overpass API) – ODbL"),
        tr("Verbreitung der Arten", "Species distribution") to tr("GBIF.org, Beobachtungen seit 2000 – CC BY / CC0 der jeweiligen Datensätze", "GBIF.org, observations since 2000 – CC BY / CC0 of the respective datasets"),
        "llama.cpp" to tr("Sprachmodelle auf dem Handy – MIT", "Language models on the phone – MIT"),
        "Qwen, Gemma" to tr("Sprachmodelle – Apache-2.0", "Language models – Apache-2.0"),
        "BioCLIP 2 (Imageomics)" to tr("Arterkennung – MIT", "Species recognition – MIT"),
        "iNaturalist, GBIF" to tr("Artenliste und Namen", "Species list and names"),
        "Wikidata" to tr("Essbarkeit und Giftpilz-Hinweise – CC0", "Edibility and poisonous mushroom notes – CC0"),
        "ONNX Runtime" to "MIT",
        "AndroidX, Jetpack Compose, Kotlin" to "Apache-2.0",
    )

private val FONT_LABELS: List<String>
    get() = listOf(tr("Klein", "Small"), tr("Normal", "Normal"), tr("Gross", "Large"), tr("Sehr gross", "Very large"), tr("Riesig", "Huge"))

@Composable
private fun FontSizeSetting() {
    val steps = AppSettings.FONT_STEPS
    val index = steps.indices.minByOrNull { abs(steps[it] - AppSettings.fontScale) } ?: 1
    var pos by remember(index) { mutableStateOf(index.toFloat()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(tr("Schriftgrösse", "Text size"), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(FONT_LABELS[pos.toInt().coerceIn(steps.indices)], color = MaterialTheme.colorScheme.primary)
    }
    Slider(
        value = pos,
        onValueChange = { pos = it },
        onValueChangeFinished = { AppSettings.selectFontScale(steps[pos.toInt().coerceIn(steps.indices)]) },
        valueRange = 0f..(steps.size - 1).toFloat(),
        steps = steps.size - 2,
    )
    Text(
        tr("Gilt für die ganze App, auch für Artikel und das Notfall-Handbuch.", "Applies to the whole app, including articles and the emergency handbook."),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SwitchRow(title: String, text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun StorageCard() {
    val app = RucksackApp.instance
    val ctx = LocalContext.current
    val books by app.wiki.books.collectAsState()
    val maps by app.mapLibrary.files.collectAsState()
    val natureInstalled by app.nature.installed.collectAsState()
    val rows = remember(books, maps, natureInstalled) {
        val models = Storage.modelDir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".gguf") }?.sumOf { it.length() } ?: 0L
        val nature = app.nature.modelFile.let { if (it.exists()) it.length() else 0L }
        listOf(
            tr("Wissen", "Library") to books.sumOf { it.sizeBytes },
            tr("Karten", "Maps") to maps.sumOf { it.bytes },
            tr("KI-Modelle", "AI models") to models,
            tr("Arterkennung", "Species recognition") to nature,
        )
    }
    val free = remember(books, maps) { Storage.freeBytes(ctx) }
    InfoCard {
        rows.forEach { (label, bytes) ->
            Row {
                Text(label, modifier = Modifier.weight(1f))
                Text(if (bytes > 0) formatBytes(bytes) else "–", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider()
        Row {
            Text(tr("Frei auf dem Handy", "Free on the phone"), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(formatBytes(free), fontWeight = FontWeight.SemiBold)
        }
        Text(
            tr("Löschen kannst du Inhalte im jeweiligen Bereich (Wissen → Bibliothek, Karte, Natur, KI).", "You can delete content in each section (Library, Map, Nature, AI)."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
