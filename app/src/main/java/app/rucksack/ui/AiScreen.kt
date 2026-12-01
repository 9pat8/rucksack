@file:OptIn(ExperimentalMaterial3Api::class)

package app.rucksack.ui

import app.rucksack.core.tr

import android.net.ConnectivityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.interaction.DragInteraction
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import app.rucksack.ai.ImagePrep
import androidx.core.content.FileProvider
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.Image
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.compose.rememberLauncherForActivityResult
import android.net.Uri
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rucksack.RucksackApp
import app.rucksack.ai.ChatMessage
import app.rucksack.ai.GUIDE_URL_PREFIX
import app.rucksack.ai.ATLAS_SPECIES_PREFIX
import app.rucksack.ai.ATLAS_REGION_PREFIX
import app.rucksack.wiki.RagSource
import app.rucksack.ai.ModelInfo
import app.rucksack.ai.Models
import app.rucksack.ai.Role
import app.rucksack.core.DownloadKind
import app.rucksack.core.Storage
import app.rucksack.core.formatBytes
import java.io.File
import java.util.Locale

@Composable
fun AiScreen() {
    val app = RucksackApp.instance
    val loaded by app.ai.loadedModel.collectAsState()
    val busy by app.ai.busy.collectAsState()
    val status by app.ai.status.collectAsState()
    val error by app.ai.error.collectAsState()
    var showModels by rememberSaveable { mutableStateOf(false) }

    if (loaded == null || showModels) {
        ModelManager(
            onClose = if (loaded != null) ({ showModels = false }) else null,
            onLoaded = { showModels = false },
        )
    } else {
        ChatView(onManageModels = { showModels = true })
    }

    error?.let {
        AlertDialog(
            onDismissRequest = { app.ai.clearError() },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { app.ai.clearError() }) { Text("OK") } },
        )
    }

    if (busy && loaded == null && status != null) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = 0.85f)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.size(12.dp))
                Text(status ?: "")
            }
        }
    }
}

@Composable
private fun ModelManager(onClose: (() -> Unit)?, onLoaded: () -> Unit) {
    val app = RucksackApp.instance
    val ctx = LocalContext.current
    val downloads by app.downloads.active.collectAsState()
    val loaded by app.ai.loadedModel.collectAsState()
    val busy by app.ai.busy.collectAsState()
    var version by remember { mutableStateOf(0) }
    val local = remember(downloads.size, loaded, version) { app.ai.localModels() }
    val ram = remember { app.ai.totalRamGb() }
    var confirm by remember { mutableStateOf<Pair<ModelInfo, String>?>(null) }
    var toDelete by remember { mutableStateOf<File?>(null) }

    // Nur zum Chat wechseln, wenn hier ein (anderes) Modell gestartet wurde
    val initiallyLoaded = remember { loaded }
    LaunchedEffect(loaded) { if (loaded != null && loaded != initiallyLoaded) onLoaded() }

    fun startDownload(m: ModelInfo) {
        app.downloads.start(m.url, DownloadKind.MODEL, m.fileName, tr("KI-Modell: ${m.name}", "AI model: ${m.name}"))
    }

    fun requestDownload(m: ModelInfo) {
        val free = Storage.freeBytes(ctx)
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        when {
            free in 0 until m.sizeBytes + 300_000_000 ->
                confirm = m to tr("Nur noch ${formatBytes(free)} frei, das Modell braucht ${formatBytes(m.sizeBytes)}. Trotzdem versuchen?",
                    "Only ${formatBytes(free)} free, the model needs ${formatBytes(m.sizeBytes)}. Try anyway?")
            ram + 0.5 < m.minRamGb ->
                confirm = m to tr(
                    "Dein Handy hat etwa ${"%.0f".format(Locale.GERMAN, ram)} GB Arbeitsspeicher. Für dieses Modell werden ${m.minRamGb} GB empfohlen – es kann abstürzen oder sehr langsam sein. Trotzdem herunterladen?",
                    "Your phone has about ${"%.0f".format(Locale.ENGLISH, ram)} GB of memory. This model needs ${m.minRamGb} GB – it may crash or be very slow. Download anyway?",
                )
            cm.isActiveNetworkMetered ->
                confirm = m to tr("Du bist nicht im WLAN. Der Download ist ${formatBytes(m.sizeBytes)} gross. Trotzdem starten?",
                    "You are not on Wi-Fi. The download is ${formatBytes(m.sizeBytes)}. Start anyway?")
            else -> startDownload(m)
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("KI-Assistent", "AI assistant"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (onClose != null) TextButton(onClick = onClose) { Text(tr("Zum Chat", "To chat")) }
            }
            Text(
                tr(
                    "Das Sprachmodell läuft direkt auf deinem Handy. Deine Fragen verlassen das Gerät nicht. " +
                        "Dein Handy hat etwa ${"%.0f".format(Locale.GERMAN, ram)} GB Arbeitsspeicher.",
                    "The language model runs directly on your phone. Your questions never leave the device. " +
                        "Your phone has about ${"%.0f".format(Locale.ENGLISH, ram)} GB of memory.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val modelDownloads = downloads.filter { it.kind == DownloadKind.MODEL }
        if (modelDownloads.isNotEmpty()) {
            item {
                InfoCard {
                    Text(tr("Wird heruntergeladen", "Downloading"), fontWeight = FontWeight.SemiBold)
                    modelDownloads.forEach { d -> DownloadRow(d, onRetry = { app.downloads.retry(d.id) }) { app.downloads.cancel(d.id) } }
                }
            }
        }

        if (local.isNotEmpty()) {
            item { SectionTitle(tr("Auf dem Handy", "On the phone")) }
            items(local, key = { it.absolutePath }) { f ->
                val info = Models.byFile(f.name)
                val isLoaded = loaded == f
                InfoCard {
                    Text(info?.name ?: f.name, fontWeight = FontWeight.SemiBold)
                    Text(formatBytes(f.length()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (info?.visionFile != null && info.visionUrl != null) {
                        val vf = java.io.File(Storage.modelDir(ctx), info.visionFile)
                        val vRunning = downloads.any { it.fileName == info.visionFile && !it.failed }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                when {
                                    vf.exists() -> tr("✓ Bilderkennung installiert", "✓ Image recognition installed")
                                    vRunning -> tr("Bilderkennung wird geladen …", "Loading image recognition …")
                                    else -> tr("Bilderkennung: Fotos an die KI schicken (${formatBytes(info.visionBytes)})", "Image recognition: send photos to the AI (${formatBytes(info.visionBytes)})")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (vf.exists()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            if (!vf.exists() && !vRunning) {
                                TextButton(onClick = {
                                    app.downloads.start(info.visionUrl, DownloadKind.MODEL, info.visionFile, tr("Bilderkennung: ${info.name}", "Image recognition: ${info.name}"))
                                }) { Text(tr("Laden", "Get")) }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isLoaded) {
                            Text(tr("✓ Aktiv", "✓ Active"), color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 12.dp))
                            OutlinedButton(onClick = { app.ai.unload() }) { Text(tr("Beenden", "Stop")) }
                        } else {
                            Button(enabled = !busy, onClick = { app.ai.load(f) }) { Text(tr("Starten", "Start")) }
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { toDelete = f }) { Text(tr("Löschen", "Delete")) }
                    }
                }
            }
        }

        item { SectionTitle(if (local.isEmpty()) tr("Modell auswählen", "Choose a model") else tr("Weitere Modelle", "More models")) }
        items(Models.recommended.filter { m -> local.none { it.name == m.fileName } }, key = { it.id }) { m ->
            val running = downloads.any { it.fileName == m.fileName && !it.failed }
            InfoCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (m.id == Models.recommendedId(ram)) {
                        Text(
                            tr("Empfohlen", "Recommended"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(m.description, style = MaterialTheme.typography.bodySmall)
                Text(
                    tr("${formatBytes(m.sizeBytes)} · ab ${m.minRamGb} GB Arbeitsspeicher", "${formatBytes(m.sizeBytes)} · needs ${m.minRamGb} GB of memory"),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (ram + 0.5 < m.minRamGb) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (running) Text(tr("Wird heruntergeladen …", "Downloading …"), color = MaterialTheme.colorScheme.primary)
                else FilledTonalButton(onClick = { requestDownload(m) }) { Text(tr("Herunterladen", "Download")) }
            }
        }
        item {
            Text(
                tr(
                    "Die Modelle stammen von Hugging Face (Apache-2.0-Lizenz). Kleine Modelle machen mehr Fehler – " +
                        "mit Wikipedia als Quelle werden die Antworten deutlich zuverlässiger.",
                    "The models come from Hugging Face (Apache 2.0 license). Small models make more mistakes – " +
                        "with Wikipedia as a source the answers become much more reliable.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    confirm?.let { (m, text) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(tr("Herunterladen?", "Download?")) },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = {
                    startDownload(m)
                    confirm = null
                }) { Text(tr("Ja", "Yes")) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(tr("Abbrechen", "Cancel")) } },
        )
    }
    toDelete?.let { f ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(tr("Modell löschen?", "Delete model?")) },
            text = { Text(tr("${f.name} (${formatBytes(f.length())}) wird vom Handy gelöscht.", "${f.name} (${formatBytes(f.length())}) will be deleted from the phone.")) },
            confirmButton = {
                TextButton(onClick = {
                    app.ai.deleteModel(f)
                    toDelete = null
                    version++
                }) { Text(tr("Löschen", "Delete")) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text(tr("Abbrechen", "Cancel")) } },
        )
    }
}

@Composable
private fun ChatView(onManageModels: () -> Unit) {
    val app = RucksackApp.instance
    val messages by app.ai.messages.collectAsState()
    val busy by app.ai.busy.collectAsState()
    val status by app.ai.status.collectAsState()
    val loaded by app.ai.loadedModel.collectAsState()
    val useWiki by app.ai.useWiki.collectAsState()
    val books by app.wiki.books.collectAsState()
    val wikiAvailable = books.any { it.hasFulltext }
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val vision by app.ai.vision.collectAsState()
    val natureReady by app.nature.installed.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var photo by remember { mutableStateOf<File?>(null) }
    var photoMenu by remember { mutableStateOf(false) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    var preparing by remember { mutableStateOf(false) }

    fun usePhoto(uri: Uri) {
        preparing = true
        scope.launch {
            photo = withContext(Dispatchers.IO) { runCatching { ImagePrep.prepare(ctx, uri) }.getOrNull() }
            preparing = false
        }
    }
    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) usePhoto(uri)
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = cameraUri
        if (ok && u != null) usePhoto(u)
    }

    // Mitlaufen, solange man unten ist. Wer während des Schreibens hochscrollt, bleibt dort,
    // bis er wieder ganz nach unten scrollt (oder auf «↓» tippt).
    var follow by remember { mutableStateOf(true) }
    val atBottom by remember { derivedStateOf { !listState.canScrollForward } }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { i ->
            when (i) {
                is DragInteraction.Start -> follow = false
                is DragInteraction.Stop, is DragInteraction.Cancel -> if (!listState.canScrollForward) follow = true
            }
        }
    }
    LaunchedEffect(atBottom) { if (atBottom) follow = true }
    // Neue Nachricht: immer nach unten
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            follow = true
            listState.scrollToItem(messages.size - 1, Int.MAX_VALUE / 2)
        }
    }
    val lastText = messages.lastOrNull()?.text?.length ?: 0
    LaunchedEffect(lastText) {
        if (follow && messages.isNotEmpty()) listState.scrollToItem(messages.size - 1, Int.MAX_VALUE / 2)
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("KI-Assistent", "AI assistant"), fontWeight = FontWeight.SemiBold)
                Text(
                    Models.byFile(loaded?.name ?: "")?.name ?: loaded?.name ?: "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { app.ai.newChat() }, enabled = messages.isNotEmpty()) { Text(tr("Neu", "New")) }
            TextButton(onClick = onManageModels) { Text(tr("Modelle", "Models")) }
        }
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(
                selected = useWiki && wikiAvailable,
                enabled = wikiAvailable,
                onClick = { app.ai.setUseWiki(!useWiki) },
                label = { Text(if (wikiAvailable) tr("Wikipedia als Quelle", "Wikipedia as source") else tr("Wikipedia als Quelle (erst herunterladen)", "Wikipedia as source (download first)")) },
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (messages.isEmpty()) {
                item {
                    InfoCard {
                        Text(tr("Frag mich etwas", "Ask me something"), fontWeight = FontWeight.SemiBold)
                        Text(
                            tr(
                                "Zum Beispiel: «Wie reinige ich Wasser zum Trinken?», «Was hilft bei einem Bienenstich?» " +
                                    "oder «Erkläre mir, wie eine Solarzelle funktioniert.»",
                                "For example: “How do I make water safe to drink?”, “What helps with a bee sting?” " +
                                    "or “Explain how a solar cell works.”",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (wikiAvailable && useWiki) {
                            Text(
                                tr("Ich suche dafür zuerst passende Artikel in deiner Offline-Bibliothek und nenne sie als Quellen.", "I first look for matching articles in your offline library and cite them as sources."),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (!wikiAvailable) {
                            Text(
                                tr(
                                    "Ohne Wikipedia antwortet die KI nur aus dem Gedächtnis. Kleine Modelle liegen dabei oft daneben. " +
                                        "Mit der Wikipedia-Kurzfassung (4,7 GB) werden die Antworten deutlich zuverlässiger.",
                                    "Without Wikipedia the AI answers from memory only, and small models are often wrong. " +
                                        "With the short Wikipedia edition the answers become much more reliable.",
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = { app.openTab.value = "WIKI" }) { Text(tr("Wikipedia herunterladen", "Download Wikipedia")) }
                        }
                        val ram = remember { app.ai.totalRamGb() }
                        val loadedId = Models.byFile(loaded?.name ?: "")?.id
                        val better = Models.recommendedId(ram)
                        if (loadedId != null && loadedId != better && loadedId != "qwen35-4b") {
                            Text(
                                tr(
                                    "Tipp: Auf deinem Handy läuft auch ${Models.recommended.first { it.id == better }.name}. " +
                                        "Es antwortet auf Deutsch deutlich besser.",
                                    "Tip: your phone can also run ${Models.recommended.first { it.id == better }.name}. " +
                                        "It gives clearly better answers.",
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            TextButton(onClick = onManageModels) { Text(tr("Modelle ansehen", "See models")) }
                        }
                    }
                }
            }
            items(messages, key = { it.id }) { m -> MessageBubble(m) }
        }
        if (!follow && messages.isNotEmpty() && listState.canScrollForward) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                SmallFloatingActionButton(
                    onClick = {
                        follow = true
                        scope.launch { listState.scrollToItem(messages.size - 1, Int.MAX_VALUE / 2) }
                    },
                    modifier = Modifier.padding(4.dp),
                ) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = tr("Nach unten", "Scroll down")) }
            }
        }

        if (busy && status != null) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(status ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (messages.isNotEmpty()) {
            Text(
                tr("KI-Antworten können falsch sein. Bei Gesundheit und Sicherheit immer die Quellen prüfen.", "AI answers can be wrong. For health and safety, always check the sources."),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        photo?.let { p ->
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val thumb = remember(p) { ImagePrep.thumbnail(p.absolutePath, 200)?.asImageBitmap() }
                if (thumb != null) {
                    Image(thumb, contentDescription = tr("Foto", "Photo"), modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                }
                Spacer(Modifier.width(8.dp))
                Text(tr("Foto wird mitgeschickt", "Photo will be sent"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { photo = null }) { Text(tr("Entfernen", "Remove")) }
            }
        }
        if (preparing) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Bottom) {
            if (vision || natureReady) {
                Box {
                    OutlinedButton(
                        onClick = { photoMenu = true },
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.padding(end = 6.dp),
                    ) { Text(tr("Foto", "Photo")) }
                    DropdownMenu(expanded = photoMenu, onDismissRequest = { photoMenu = false }) {
                        DropdownMenuItem(text = { Text(tr("Foto aufnehmen", "Take photo")) }, onClick = {
                            photoMenu = false
                            val f = ImagePrep.cameraFile(ctx)
                            val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                            cameraUri = u
                            try {
                                cameraLauncher.launch(u)
                            } catch (e: Exception) {
                                android.widget.Toast.makeText(ctx, tr("Keine Kamera-App gefunden", "No camera app found"), android.widget.Toast.LENGTH_SHORT).show()
                            }
                        })
                        DropdownMenuItem(text = { Text(tr("Aus der Galerie", "From gallery")) }, onClick = {
                            photoMenu = false
                            pickLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        })
                    }
                }
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text(if (photo != null) tr("Frage zum Foto (optional)", "Question about the photo (optional)") else tr("Deine Frage …", "Your question …")) },
                modifier = Modifier.weight(1f),
                maxLines = 5,
            )
            Spacer(Modifier.width(8.dp))
            if (busy) {
                OutlinedButton(onClick = { app.ai.stop() }) { Text(tr("Stopp", "Stop")) }
            } else {
                Button(enabled = input.isNotBlank() || photo != null, onClick = {
                    app.ai.send(input, photo)
                    input = ""
                    photo = null
                }) { Text(tr("Senden", "Send")) }
            }
        }
    }
}

@Composable
private fun MessageBubble(m: ChatMessage) {
    val app = RucksackApp.instance
    val mine = m.role == Role.USER
    var guideOpen by remember { mutableStateOf<RagSource?>(null) }
    // Quelle aus den Verbreitungsdaten: Art oder Artenliste eines Landes öffnen
    var atlasOpen by remember { mutableStateOf<String?>(null) }
    atlasOpen?.let { u ->
        if (u.startsWith(ATLAS_REGION_PREFIX)) {
            val r = app.mapLibrary.regions.firstOrNull { it.id == u.removePrefix(ATLAS_REGION_PREFIX) }
            if (r != null) SpeciesListDialog(r) { atlasOpen = null } else atlasOpen = null
        } else {
            var sp by remember(u) { mutableStateOf<app.rucksack.nature.Species?>(null) }
            LaunchedEffect(u) {
                sp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { app.atlas.byScientific(u.removePrefix(ATLAS_SPECIES_PREFIX)) }
                if (sp == null) atlasOpen = null
            }
            sp?.let { SpeciesDetailDialog(it, onClose = { atlasOpen = null }) }
        }
    }
    guideOpen?.let { g -> GuideDialog(g.title, g.text, app.ai.guide().firstOrNull { it.title == g.title }?.wikiTitles.orEmpty()) { guideOpen = null } }
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier
                .widthIn(max = 340.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            m.image?.let { path ->
                val thumb = remember(path) { ImagePrep.thumbnail(path, 600)?.asImageBitmap() }
                if (thumb != null) {
                    Image(thumb, contentDescription = tr("Foto", "Photo"), modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.FillWidth)
                }
            }
            if (m.species.isNotEmpty() || m.speciesUnclear) {
                val shown = m.species.filterIndexed { i, h -> i == 0 || h.probability >= 0.05f }.take(3)
                Text(
                    if (m.speciesUnclear || shown.isEmpty()) tr("Arterkennung: kein eindeutiges Ergebnis", "Species recognition: no clear result")
                    else tr("Arterkennung: ", "Species recognition: ") + shown.joinToString(" · ") { "${it.species.displayName} ${(it.probability * 100).toInt()} %" },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (m.text.isNotBlank()) {
                SelectionContainer {
                    if (mine) Text(m.text, style = MaterialTheme.typography.bodyMedium)
                    else Text(remember(m.text) { Markdown.toAnnotated(m.text) }, style = MaterialTheme.typography.bodyMedium)
                }
            } else if (m.pending) {
                Text("…", style = MaterialTheme.typography.bodyMedium)
            }
            m.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (m.aboutImage && !m.pending && m.role == Role.ASSISTANT) {
                Text(
                    tr("⚠ Die Bilderkennung irrt sich oft, besonders bei Pflanzen und Pilzen. Wilde Pflanzen, Pilze und Beeren nie aufgrund dieser Antwort essen.", "⚠ Image recognition is often wrong, especially with plants and fungi. Never eat wild plants, mushrooms or berries based on this answer."),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (m.sources.isNotEmpty()) {
                Text(tr("Quellen", "Sources"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                m.sources.forEach { s ->
                    val isGuide = s.url.startsWith(GUIDE_URL_PREFIX)
                    Text(
                        "[${s.index}] ${s.title}" + if (isGuide) tr(" · Notfall-Handbuch", " · Emergency handbook") else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(enabled = s.url.isNotBlank()) {
                            when {
                                isGuide -> guideOpen = s
                                s.url.startsWith(ATLAS_SPECIES_PREFIX) -> atlasOpen = s.url
                                s.url.startsWith(ATLAS_REGION_PREFIX) -> atlasOpen = s.url
                                else -> app.pendingArticle.value = s.url
                            }
                        },
                    )
                }
            }
        }
    }
}
