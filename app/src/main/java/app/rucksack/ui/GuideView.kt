package app.rucksack.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.rucksack.RucksackApp
import app.rucksack.core.tr
import kotlinx.coroutines.launch

/**
 * Gliedert ein Kapitel des Notfall-Handbuchs für die Anzeige. Das Format der Textdatei bleibt einfach
 * (die KI bekommt denselben Text): Absätze, «Überschrift: Text», nummerierte Schritte «1. …» und Punkte «- …».
 */
object GuideFormat {
    enum class Kind { NORMAL, SAFETY, DONT }
    enum class LineType { TEXT, STEP, BULLET }

    data class Line(val type: LineType, val text: String, val label: String? = null, val number: Int? = null)
    data class Section(val heading: String?, val kind: Kind, val lines: List<Line>)

    private val SAFETY = setOf("sicherheit", "safety")
    private val DONT = setOf("nicht tun", "nicht verwenden", "nicht verlässlich", "do not", "do not use", "not reliable")

    private val headingOnly = Regex("^([^.:]{2,60}):\\s*$")
    private val headingWithText = Regex("^([^:]{2,50}?):\\s+(.+)$")
    private val step = Regex("^(\\d{1,2})\\.\\s+(.+)$")
    private val bullet = Regex("^[-•]\\s+(.+)$")

    /** «Label: Text» mit kurzem Label ohne Satzende davor */
    private fun splitLabel(s: String): Pair<String?, String> {
        val m = headingWithText.find(s) ?: return null to s
        val label = m.groupValues[1]
        // Klammern zählen nicht: «Schock (blass, kalter Schweiss, schneller Puls)» ist ein Label
        val core = label.replace(Regex("\\([^)]*\\)"), "").trim()
        if (core.isEmpty() || core.length > 45 || label.length > 70) return null to s
        if (core.contains(". ") || core.endsWith(".") || core.contains("z.B") || core.contains("e.g")) return null to s
        return label to m.groupValues[2]
    }

    fun parse(text: String): List<Section> {
        val out = mutableListOf<Section>()
        for (para in text.trim().split(Regex("\\n\\s*\\n"))) {
            val lines = para.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            var heading: String? = null
            val body = mutableListOf<String>()
            val first = lines.first()
            when {
                step.matches(first) || bullet.matches(first) -> body += lines
                headingOnly.matches(first) -> {
                    heading = headingOnly.find(first)!!.groupValues[1]
                    body += lines.drop(1)
                }
                else -> {
                    val (label, rest) = splitLabel(first)
                    heading = label
                    body += if (label != null) rest.replaceFirstChar { it.uppercase() } else rest
                    body += lines.drop(1)
                }
            }
            val kind = when (heading?.lowercase()) {
                in SAFETY -> Kind.SAFETY
                in DONT -> Kind.DONT
                else -> Kind.NORMAL
            }
            val parsed = body.map { l ->
                step.find(l)?.let { m ->
                    val t = m.groupValues[2]
                    // «3. Helfen:» – nur eine Überschrift für die folgenden Punkte
                    if (t.endsWith(":") && t.length <= 40) return@map Line(LineType.STEP, "", t.dropLast(1), m.groupValues[1].toInt())
                    val (label, rest) = splitLabel(t)
                    // Der Text steht unter der Überschrift, also gross beginnen
                    return@map Line(LineType.STEP, if (label != null) rest.replaceFirstChar { it.uppercase() } else rest, label, m.groupValues[1].toInt())
                }
                bullet.find(l)?.let { m ->
                    val (label, rest) = splitLabel(m.groupValues[1])
                    return@map Line(LineType.BULLET, rest, label)
                }
                Line(LineType.TEXT, l)
            }
            out += Section(heading, kind, parsed)
        }
        return out
    }

    // Notrufnummern hervorheben
    private val numbers = Regex("(?<![\\d+])(112|144|1414|140|145|19240|030 19240|\\+43 1 406 43 43)(?![\\d])")
    // Kurze Stichwörter am Satzanfang, z.B. «Zunder:», «Anzündholz:»
    private val inlineLabel = Regex("(?:^|(?<=[.!?] ))([A-ZÄÖÜ][\\p{L}-]{2,20}):")

    fun styled(text: String, highlight: Color): AnnotatedString = buildAnnotatedString {
        append(text)
        for (m in inlineLabel.findAll(text)) {
            addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), m.groups[1]!!.range.first, m.groups[1]!!.range.last + 2)
        }
        for (m in numbers.findAll(text)) {
            addStyle(SpanStyle(fontWeight = FontWeight.Bold, color = highlight), m.range.first, m.range.last + 1)
        }
    }
}

/** Ein Kapitel des Notfall-Handbuchs, bildschirmfüllend und gut lesbar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GuideDialog(title: String, text: String, wikiTitles: List<String> = emptyList(), onClose: () -> Unit) {
    val app = RucksackApp.instance
    val scope = rememberCoroutineScope()
    val sections = androidx.compose.runtime.remember(text) { GuideFormat.parse(text) }
    val hasBooks = app.wiki.books.value.isNotEmpty()
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        AppDensity { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Notfall-Handbuch", "Emergency handbook"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    }
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = tr("Schliessen", "Close")) }
                }
                HorizontalDivider()
                GuideBody(sections, Modifier.weight(1f)) {
                        if (hasBooks && wikiTitles.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(tr("Mehr dazu in der Bibliothek", "More in the library"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    wikiTitles.take(3).forEach { t ->
                                        AssistChip(onClick = {
                                            scope.launch {
                                                val a = app.wiki.findArticle(listOf(t))
                                                if (a != null) {
                                                    app.pendingArticle.value = a.url
                                                    onClose()
                                                }
                                            }
                                        }, label = { Text(t, maxLines = 1) })
                                    }
                                }
                            }
                        }
                }
            }
        } }
    }
}

/** Inhalt eines Kapitels (auch für Tests ohne Dialog) */
@Composable
fun GuideBody(sections: List<GuideFormat.Section>, modifier: Modifier = Modifier, footer: @Composable () -> Unit = {}) {
    SelectionContainer(modifier) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            sections.forEach { GuideSection(it) }
            footer()
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun GuideSection(s: GuideFormat.Section) {
    val highlight = MaterialTheme.colorScheme.primary
    val body = MaterialTheme.typography.bodyLarge
    val content: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (s.heading != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (s.kind == GuideFormat.Kind.SAFETY) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        s.heading,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = when (s.kind) {
                            GuideFormat.Kind.SAFETY -> MaterialTheme.colorScheme.error
                            GuideFormat.Kind.DONT -> MaterialTheme.colorScheme.secondary
                            GuideFormat.Kind.NORMAL -> MaterialTheme.colorScheme.primary
                        },
                    )
                }
            }
            s.lines.forEach { l ->
                when (l.type) {
                    GuideFormat.LineType.TEXT -> Text(GuideFormat.styled(l.text, highlight), style = body)
                    GuideFormat.LineType.STEP -> Row {
                        Box(
                            Modifier.padding(top = 1.dp).size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${l.number}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            if (l.label != null) Text(l.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            if (l.text.isNotBlank()) Text(GuideFormat.styled(l.text, highlight), style = body)
                        }
                    }
                    GuideFormat.LineType.BULLET -> Row(Modifier.padding(start = 8.dp)) {
                        Text("•", style = body, color = highlight, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            buildAnnotatedString {
                                if (l.label != null) {
                                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(l.label) }
                                    append(": ")
                                }
                                append(GuideFormat.styled(l.text, highlight))
                            },
                            style = body,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
    when (s.kind) {
        GuideFormat.Kind.SAFETY -> Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)).padding(14.dp),
        ) { content() }
        GuideFormat.Kind.DONT -> Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)).padding(14.dp),
        ) { content() }
        GuideFormat.Kind.NORMAL -> content()
    }
}
