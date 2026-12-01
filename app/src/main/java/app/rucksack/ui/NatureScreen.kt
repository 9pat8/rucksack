package app.rucksack.ui

import app.rucksack.core.tr

import android.net.ConnectivityManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.rucksack.RucksackApp
import app.rucksack.ai.ImagePrep
import app.rucksack.core.DownloadKind
import app.rucksack.core.Storage
import app.rucksack.core.formatBytes
import app.rucksack.nature.Identification
import app.rucksack.nature.NatureEngine
import app.rucksack.nature.SpeciesHit
import app.rucksack.wiki.RagSource
import java.io.File

@Composable
fun NatureScreen() {
    val app = RucksackApp.instance
    val ctx = LocalContext.current
    val installed by app.nature.installed.collectAsState()
    val verifying by app.nature.verifying.collectAsState()
    val error by app.nature.error.collectAsState()
    val current by app.nature.current.collectAsState()
    val downloads by app.downloads.active.collectAsState()
    val download = downloads.firstOrNull { it.kind == DownloadKind.MODEL && it.fileName == NatureEngine.MODEL_FILE }
    val active = LocalTabActive.current
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    BackHandler(enabled = active && current != null) { app.nature.clear() }
    LaunchedEffect(installed, active) { if (installed && active) app.nature.prewarm() }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) app.nature.identifyPhoto(uri)
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = cameraUri
        if (ok && u != null) app.nature.identifyPhoto(u)
    }

    fun takePhoto() {
        val f = ImagePrep.cameraFile(ctx)
        val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        cameraUri = u
        try {
            cameraLauncher.launch(u)
        } catch (e: Exception) {
            Toast.makeText(ctx, tr("Keine Kamera-App gefunden", "No camera app found"), Toast.LENGTH_SHORT).show()
        }
    }

    fun requestDownload() {
        val free = Storage.freeBytes(ctx)
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        when {
            free in 0 until NatureEngine.MODEL_BYTES + 200_000_000 ->
                confirm = tr("Nur noch ${formatBytes(free)} frei, das Erkennungsmodell braucht ${formatBytes(NatureEngine.MODEL_BYTES)}. Trotzdem versuchen?",
                    "Only ${formatBytes(free)} free, the recognition model needs ${formatBytes(NatureEngine.MODEL_BYTES)}. Try anyway?")
            cm.isActiveNetworkMetered ->
                confirm = tr("Du bist nicht im WLAN. Der Download ist ${formatBytes(NatureEngine.MODEL_BYTES)} gross. Trotzdem starten?",
                    "You are not on Wi-Fi. The download is ${formatBytes(NatureEngine.MODEL_BYTES)}. Start anyway?")
            else -> app.nature.download()
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column {
                Text(tr("Natur bestimmen", "Identify nature"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    tr("Pflanzen, Pilze und Tiere fotografieren und bestimmen – ohne Internet.", "Photograph and identify plants, fungi and animals – without internet."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (!installed) {
            item {
                InfoCard {
                    Text(tr("Arterkennung einrichten", "Set up species recognition"), fontWeight = FontWeight.SemiBold)
                    Text(
                        tr(
                            "Erkennt rund 90 000 Pflanzen, Pilze, Vögel, Insekten und andere Tiere aus aller Welt. " +
                                "Die Erkennung läuft komplett auf dem Handy. Dafür wird einmalig ein Erkennungsmodell " +
                                "geladen (${formatBytes(NatureEngine.MODEL_BYTES)}).",
                            "Recognises about 90,000 plants, fungi, birds, insects and other animals from around the world. " +
                                "Recognition runs entirely on the phone. A recognition model is downloaded once " +
                                "(${formatBytes(NatureEngine.MODEL_BYTES)}).",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    when {
                        verifying -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(tr("Download wird geprüft …", "Checking download …"), style = MaterialTheme.typography.bodySmall)
                        }
                        download != null -> {
                            DownloadRow(download) { app.downloads.cancel(download.id) }
                            if (download.failed) {
                                FilledTonalButton(onClick = { app.nature.retryOtherSource(download.id) }) { Text(tr("Andere Quelle versuchen", "Try another source")) }
                            }
                        }
                        else -> FilledTonalButton(onClick = { requestDownload() }) {
                            Text(if (error != null) tr("Nochmals herunterladen", "Download again") else tr("Herunterladen", "Download"))
                        }
                    }
                    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            }
        } else {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { takePhoto() }, modifier = Modifier.weight(1f)) { Text(tr("Foto aufnehmen", "Take photo")) }
                    OutlinedButton(onClick = {
                        pickLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }, modifier = Modifier.weight(1f)) { Text(tr("Aus der Galerie", "From gallery")) }
                }
            }
            error?.let { e ->
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(e, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                        TextButton(onClick = { app.nature.clearError() }) { Text("OK") }
                    }
                }
            }
            val id = current
            if (id == null) {
                item {
                    InfoCard {
                        Text(tr("Tipps für gute Ergebnisse", "Tips for good results"), fontWeight = FontWeight.SemiBold)
                        Text(
                            tr(
                                "• Das Lebewesen gross und scharf in die Bildmitte nehmen – ausgewertet wird der quadratische Ausschnitt in der Mitte.\n" +
                                    "• Pflanzen: Blüte oder Blätter von nahem. Pilze: von der Seite, mit Stiel und Hutunterseite.\n" +
                                    "• Bei Unsicherheit mehrere Fotos aus verschiedenen Blickwinkeln machen.",
                                "• Fill the frame with the organism and keep it sharp – the square area in the centre is analysed.\n" +
                                    "• Plants: flower or leaves up close. Mushrooms: from the side, with stem and underside of the cap.\n" +
                                    "• If unsure, take several photos from different angles.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            } else {
                resultItems(id)
            }
        }

        item { AtlasCard() }

        item {
            Text(
                tr(
                    "So funktioniert es: Das Bildmodell BioCLIP 2 (Imageomics Institute, MIT-Lizenz) vergleicht das Foto mit " +
                        "rund 90 000 Arten aus aller Welt (iNaturalist); häufige Arten und Arten aus dem Land des Fotos werden bevorzugt. " +
                        "Die Erkennung liegt oft richtig, ersetzt aber keine Bestimmung durch Fachleute.",
                    "How it works: the image model BioCLIP 2 (Imageomics Institute, MIT license) compares the photo with " +
                        "about 90,000 species from around the world (iNaturalist); common species and species from the photo's country are preferred. " +
                        "It is often right, but it does not replace identification by an expert.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (installed) {
                TextButton(onClick = { confirmDelete = true }) { Text(tr("Erkennungsmodell löschen", "Delete recognition model") + " (${formatBytes(NatureEngine.MODEL_BYTES)})") }
            }
        }
    }

    confirm?.let { text ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(tr("Herunterladen?", "Download?")) },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = {
                    app.nature.download()
                    confirm = null
                }) { Text(tr("Ja", "Yes")) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(tr("Abbrechen", "Cancel")) } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(tr("Erkennungsmodell löschen?", "Delete recognition model?")) },
            text = { Text(tr("Die Arterkennung funktioniert danach erst wieder, wenn du das Modell neu herunterlädst.", "Species recognition will only work again after you download the model again.")) },
            confirmButton = {
                TextButton(onClick = {
                    app.nature.delete()
                    confirmDelete = false
                }) { Text(tr("Löschen", "Delete")) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("Abbrechen", "Cancel")) } },
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.resultItems(id: Identification) {
    item {
        val thumb = remember(id.photo) { ImagePrep.thumbnail(id.photo.absolutePath, 900)?.asImageBitmap() }
        if (thumb != null) {
            // Genau der Ausschnitt, den die Erkennung auswertet
            Image(
                thumb,
                contentDescription = tr("Foto", "Photo"),
                modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)),
                contentScale = ContentScale.Crop,
            )
        }
    }
    if (id.busy) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(tr("Wird bestimmt …", "Identifying …"))
            }
        }
    }
    id.error?.let { e ->
        item { Text(e, color = MaterialTheme.colorScheme.error) }
    }
    val r = id.ranking ?: return
    val shown = r.hits.filterIndexed { i, h -> i == 0 || h.probability >= 0.01f }

    item {
        Column {
            Text(r.verdict, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            r.region?.let { reg ->
                Text(
                    tr("Arten aus $reg werden bevorzugt (Ort des Fotos oder Standort).", "Species from $reg are preferred (photo location or your location)."),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (r.unclear) {
                Text(
                    tr(
                        "Vielleicht ist kein Tier, keine Pflanze und kein Pilz zu sehen, das Foto ist unscharf, " +
                            "oder die Art ist nicht in der Liste. Versuche ein näheres, scharfes Foto.",
                        "Maybe there is no animal, plant or fungus in the photo, it is blurry, " +
                            "or the species is not in the list. Try a closer, sharper photo.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    val dangerous = shown.filter { it.species.danger.isNotBlank() }
    if (dangerous.isNotEmpty() && !r.unclear) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("⚠ Achtung", "⚠ Warning"), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onErrorContainer)
                    Text(
                        dangerous.joinToString("\n") { "${nameOf(it, id.articles[it.species.scientific])}: ${it.species.dangerText}" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
    }

    items(shown, key = { it.species.scientific }) { h -> HitCard(h, id.articles[h.species.scientific]) }

    if (shown.any { it.species.edibleRisk }) {
        item {
            Text(
                tr(
                    "Nie etwas essen oder als Heilmittel verwenden, nur weil die App es erkannt hat. Fotos zeigen nicht alle " +
                        "Merkmale, und viele essbare Arten haben giftige Doppelgänger. Pilze immer von einer Pilzkontrolle oder Pilzberatung prüfen lassen.",
                    "Never eat anything or use it as a remedy just because the app recognised it. Photos do not show every " +
                        "feature, and many edible species have poisonous look-alikes. Always have mushrooms checked by a mushroom expert.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }

    item { AskAiButton(id) }
}

private fun nameOf(h: SpeciesHit, article: RagSource?): String {
    val s = h.species
    if (s.hasCommonName) return s.displayName
    if (article != null && !article.title.equals(s.scientific, ignoreCase = true)) return article.title
    return s.scientific
}

private fun percent(p: Float): String = if (p < 0.01f) "< 1 %" else "${(p * 100).toInt()} %"

@Composable
private fun HitCard(h: SpeciesHit, article: RagSource?) {
    val app = RucksackApp.instance
    val s = h.species
    InfoCard {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(nameOf(h, article), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(s.scientific) }
                        append(" · ")
                        append(s.groupLabel)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(percent(h.probability), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        }
        LinearProgressIndicator(progress = { h.probability }, modifier = Modifier.fillMaxWidth())
        if (s.danger.isNotBlank()) {
            Text("⚠ ${s.dangerText}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
        }
        var detail by remember { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { detail = true }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                Text(tr("Wo kommt sie vor?", "Where does it occur?"))
            }
            if (article != null && article.url.isNotBlank()) {
                TextButton(onClick = { app.pendingArticle.value = article.url }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(tr("Nachlesen", "Read more"))
                }
            }
        }
        if (detail) SpeciesDetailDialog(s, onClose = { detail = false })
    }
}

/** «Was lebt wo?»: Artenliste eines Landes, ohne Foto und ohne Erkennungsmodell */
@Composable
private fun AtlasCard() {
    val app = RucksackApp.instance
    var region by remember { mutableStateOf<app.rucksack.maps.RegionDef?>(null) }
    var picker by remember { mutableStateOf(false) }
    InfoCard {
        Text(tr("Was lebt wo?", "What lives where?"), fontWeight = FontWeight.SemiBold)
        Text(
            tr(
                "Pflanzen, Pilze und Tiere eines Landes, häufigste zuerst – mit giftigen und gefährlichen Arten, Verbreitung auf der Karte, Artikel und KI.",
                "Plants, fungi and animals of a country, most common first – with poisonous and dangerous species, distribution on the map, articles and AI.",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val home = remember {
                val iso = java.util.Locale.getDefault().country
                app.mapLibrary.regions.firstOrNull { it.iso.equals(iso, ignoreCase = true) }
                    ?: app.mapLibrary.regions.firstOrNull { it.iso == "CH" }
            }
            if (home != null) FilledTonalButton(onClick = { region = home }) { Text(home.displayName) }
            OutlinedButton(onClick = { picker = true }) { Text(tr("Anderes Land", "Other country")) }
        }
    }
    region?.let { r -> SpeciesListDialog(r) { region = null } }
    if (picker) CountryPicker(tr("Land wählen", "Choose country"), onPick = { region = it; picker = false }, onDismiss = { picker = false })
}

@Composable
private fun AskAiButton(id: Identification) {
    val app = RucksackApp.instance
    val ctx = LocalContext.current
    val loaded by app.ai.loadedModel.collectAsState()
    val busy by app.ai.busy.collectAsState()
    OutlinedButton(
        enabled = !busy,
        onClick = {
            if (loaded != null) {
                // Foto in den Chat übernehmen (der Natur-Ordner wird beim nächsten Foto geleert)
                val copy = File(ImagePrep.chatDir(ctx), "natur_${System.currentTimeMillis()}.jpg")
                runCatching { id.photo.copyTo(copy, overwrite = true) }
                val question = if (id.ranking?.unclear == true) tr("Was ist auf diesem Foto zu sehen?", "What can be seen in this photo?")
                else tr("Was ist das für eine Art? Woran erkenne ich sie, und womit kann man sie verwechseln?", "What species is this? How do I recognise it, and what can it be confused with?")
                app.ai.send(question, if (copy.exists()) copy else null, id.ranking)
            }
            app.openTab.value = "AI"
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(if (loaded != null) tr("Die KI dazu fragen", "Ask the AI about it") else tr("KI-Assistent einrichten", "Set up AI assistant"))
    }
}
