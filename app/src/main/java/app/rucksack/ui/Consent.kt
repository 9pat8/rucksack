package app.rucksack.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rucksack.core.Lang
import app.rucksack.core.Language
import java.util.Locale
import app.rucksack.core.tr

/** Hinweis und Einverständnis: wird beim ersten Start angezeigt und muss bestätigt werden. */
object Consent {
    private const val KEY = "consent_v1"

    fun accepted(ctx: Context): Boolean = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun accept(ctx: Context) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean(KEY, true).apply()
    }

    val title: String get() = tr("Hinweis und Einverständnis", "Notice and consent")

    val paragraphs: List<String>
        get() = listOf(
            tr(
                "Rucksack ist ein Hilfsmittel zur Selbsthilfe. Die Inhalte – Notfall-Handbuch, Wikipedia und andere " +
                "Nachschlagewerke, Antworten der KI, Arterkennung und Karten – können unvollständig, veraltet oder falsch " +
                "sein. Die KI und die Arterkennung können sich irren.",
                "Rucksack is a tool for self-help. Its content – emergency handbook, Wikipedia and other reference works, " +
                "AI answers, species recognition and maps – may be incomplete, outdated or wrong. The AI and the species " +
                "recognition can make mistakes.",
            ),
            tr(
                "Die Nutzung der App und das Befolgen ihrer Informationen erfolgen auf eigene Verantwortung und auf eigenes " +
                "Risiko. Eine Haftung für Schäden, die aus der Nutzung entstehen, ist ausgeschlossen, soweit das Gesetz es zulässt.",
                "You use the app and follow its information on your own responsibility and at your own risk. To the extent " +
                "permitted by law, no liability is accepted for any damage resulting from its use.",
            ),
            tr(
                "Die App ersetzt keine ärztliche Beratung, keine Erste-Hilfe-Ausbildung und keine fachkundige Bestimmung von " +
                "Pflanzen und Pilzen. Iss nie etwas allein aufgrund der App. Im Notfall wenn möglich den Notruf 112 wählen.",
                "The app does not replace medical advice, first-aid training or an expert identification of plants and " +
                "mushrooms. Never eat anything based on the app alone. In an emergency, call 112 if you can.",
            ),
            tr(
                "Die App kontaktiert niemanden und sendet keine Daten. Alles läuft auf deinem Gerät; das Internet wird nur " +
                "für Downloads gebraucht, die du selbst startest.",
                "The app never contacts anyone and sends no data. Everything runs on your device; the internet is only " +
                "used for downloads you start yourself.",
            ),
        )
}

/** Auswahl der Sprache als Aufklappliste: «Automatisch» (Handysprache) und alle Sprachen der App. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguagePicker(modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val system = Language.of(Locale.getDefault().language) ?: Language.EN
    fun label(c: Lang.Choice): String =
        c.language?.nativeName ?: (tr("Automatisch", "Automatic") + " (" + system.nativeName + ")")
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }, modifier = modifier) {
        OutlinedTextField(
            value = label(Lang.choice),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(tr("Sprache", "Language")) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Lang.Choice.entries.forEach { c ->
                DropdownMenuItem(
                    text = { Text(label(c), fontWeight = if (c == Lang.choice) FontWeight.SemiBold else null) },
                    leadingIcon = if (c == Lang.choice) ({ Icon(Icons.Filled.Check, contentDescription = null) }) else null,
                    onClick = {
                        Lang.select(c)
                        open = false
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

/** Ganzer Bildschirm beim ersten Start: ohne Zustimmung geht es nicht weiter. */
@Composable
fun ConsentScreen(onAccept: () -> Unit) {
    var checked by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Rucksack", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            LanguagePicker(Modifier.fillMaxWidth())
            Text(Consent.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Consent.paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Row(
                Modifier.fillMaxWidth().toggleable(value = checked, onValueChange = { checked = it }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked, onCheckedChange = null)
                Text(
                    tr("Ich habe den Hinweis gelesen und bin einverstanden.", "I have read this notice and agree."),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            Button(onClick = onAccept, enabled = checked, modifier = Modifier.fillMaxWidth()) {
                Text(tr("Zustimmen und weiter", "Agree and continue"))
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Zum Nachlesen (Start-Bildschirm). */
@Composable
fun ConsentDialog(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(Consent.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Consent.paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("Schliessen", "Close")) } },
    )
}
