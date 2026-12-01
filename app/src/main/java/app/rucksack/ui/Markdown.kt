package app.rucksack.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

/**
 * Wandelt das einfache Markdown der KI-Antworten (fett, kursiv, Listen, Überschriften)
 * in formatierten Text um, damit keine Sternchen und Rauten herumstehen.
 */
object Markdown {
    private val latex = listOf(
        "\\rightarrow" to "→", "\\to" to "→", "\\leftarrow" to "←", "\\Rightarrow" to "⇒",
        "\\times" to "×", "\\cdot" to "·", "\\approx" to "≈", "\\le" to "≤", "\\ge" to "≥",
        "\\pm" to "±", "\\degree" to "°", "^\\circ" to "°",
    )

    fun clean(raw: String): String {
        var s = raw
        for ((k, v) in latex) s = s.replace("$$k$", v).replace(k, v)
        // einfache Formeln: $...$ -> Inhalt
        s = Regex("\\$([^$\\n]{1,40})\\$").replace(s) { it.groupValues[1] }
        return s
    }

    fun toAnnotated(raw: String): AnnotatedString = buildAnnotatedString {
        val lines = clean(raw).split('\n')
        lines.forEachIndexed { i, line0 ->
            var line = line0.trimEnd()
            val indent = line.length - line.trimStart().length
            line = line.trimStart()
            when {
                line.matches(Regex("^(-{3,}|\\*{3,}|_{3,})$")) -> {}
                line.startsWith("#") -> {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { inline(line.trimStart('#').trim()) }
                }
                Regex("^[*+\\-] ").containsMatchIn(line) -> {
                    append("   ".repeat(minOf(indent / 2, 3)))
                    append("• ")
                    inline(line.substring(2))
                }
                else -> {
                    if (indent > 0 && Regex("^\\d+[.)] ").containsMatchIn(line)) append("   ".repeat(minOf(indent / 2, 3)))
                    inline(line)
                }
            }
            if (i < lines.lastIndex) append('\n')
        }
    }

    /** Fett (**…**), kursiv (*…*) und Code (`…`) innerhalb einer Zeile. */
    private fun AnnotatedString.Builder.inline(text: String) {
        var i = 0
        while (i < text.length) {
            when {
                text.startsWith("**", i) || text.startsWith("__", i) -> {
                    val mark = text.substring(i, i + 2)
                    val end = text.indexOf(mark, i + 2)
                    if (end > i + 2) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { inline(text.substring(i + 2, end)) }
                        i = end + 2
                    } else {
                        i += 2 // einzelnes ** ohne Gegenstück weglassen
                    }
                }
                text[i] == '*' && i + 1 < text.length && text[i + 1] != ' ' -> {
                    val end = text.indexOf('*', i + 1)
                    if (end > i + 1) {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(text.substring(i + 1, end)) }
                        i = end + 1
                    } else {
                        append('*'); i++
                    }
                }
                text[i] == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i) {
                        withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(text.substring(i + 1, end)) }
                        i = end + 1
                    } else {
                        i++
                    }
                }
                else -> {
                    append(text[i]); i++
                }
            }
        }
    }
}
