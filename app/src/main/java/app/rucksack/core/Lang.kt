package app.rucksack.core

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.util.Locale

/** Sprachen der App. [catalog]: Sprache im Kiwix-Katalog, [mapLabels]: Sprache der Ortsnamen auf der Karte. */
enum class Language(
    val code: String,
    val nativeName: String,
    val catalog: String,
    val mapLabels: String,
    val rtl: Boolean = false,
) {
    DE("de", "Deutsch", "deu", "de"),
    EN("en", "English", "eng", "en"),
    ZH("zh", "中文", "zho", "en"),
    HI("hi", "हिन्दी", "hin", "en"),
    ES("es", "Español", "spa", "es"),
    AR("ar", "العربية", "ara", "en", rtl = true),
    FR("fr", "Français", "fra", "fr"),
    BN("bn", "বাংলা", "ben", "en"),
    PT("pt", "Português", "por", "pt"),
    RU("ru", "Русский", "rus", "ru"),
    ;

    companion object {
        fun of(code: String): Language? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Sprache der App. Die Texte stehen als tr("Deutsch", "English") direkt im Code; die übrigen Sprachen
 * kommen aus Übersetzungstabellen (assets/i18n/<code>.json, Schlüssel = englischer Text).
 * «Automatisch» folgt der Handysprache (sonst Englisch). Compose-Zustand: die Oberfläche wechselt sofort.
 */
object Lang {
    enum class Choice(val language: Language?) {
        SYSTEM(null), DE(Language.DE), EN(Language.EN), ZH(Language.ZH), HI(Language.HI), ES(Language.ES),
        AR(Language.AR), FR(Language.FR), BN(Language.BN), PT(Language.PT), RU(Language.RU),
    }

    private var prefs: SharedPreferences? = null
    internal var appContext: Context? = null

    var choice by mutableStateOf(Choice.SYSTEM)
        private set

    val current: Language
        get() = choice.language ?: (Language.of(Locale.getDefault().language) ?: Language.EN)

    /** Nicht Deutsch: Inhalte, die es nur deutsch und englisch gibt (Handbuch, KI-Anweisungen, Artnamen), auf Englisch */
    val english: Boolean get() = current != Language.DE

    /** ISO-639-3 für den Kiwix-Katalog */
    val catalogLanguage: String get() = current.catalog

    /** ISO-639-1, z.B. für die Kiwix-Suche */
    val code: String get() = current.code

    fun init(ctx: Context) {
        appContext = ctx.applicationContext
        val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        prefs = p
        choice = runCatching { Choice.valueOf(p.getString("language", Choice.SYSTEM.name)!!) }.getOrDefault(Choice.SYSTEM)
    }

    fun select(c: Choice) {
        choice = c
        prefs?.edit()?.putString("language", c.name)?.apply()
    }
}

/**
 * Übersetzungen für die weiteren Sprachen. Schlüssel ist der englische Text als Vorlage mit {0}, {1} …
 * für eingesetzte Werte (z.B. «{0} articles»). Fehlt eine Übersetzung, bleibt der englische Text.
 */
object I18n {
    private class Pattern(val regex: Regex, val translated: String, val hint: String, val literal: Int)

    private class Table(val exact: Map<String, String>, val patterns: List<Pattern>)

    private val tables = HashMap<String, Table>()
    private val cache = object : LinkedHashMap<String, String>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 3000
    }
    private var cacheLang = ""

    /** Für Tests: Tabelle direkt setzen */
    fun load(code: String, json: String) {
        synchronized(this) { tables[code] = parse(json) }
    }

    private fun parse(json: String): Table {
        val o = JSONObject(json)
        val exact = HashMap<String, String>()
        val patterns = ArrayList<Pattern>()
        for (k in o.keys()) {
            val v = o.getString(k)
            if (!k.contains("{0}")) {
                exact[unescape(k)] = unescape(v)
                continue
            }
            // Vorlage in einen regulären Ausdruck verwandeln: Text wörtlich, {n} als Gruppe
            val sb = StringBuilder("^")
            var longest = ""
            var literal = 0
            Regex("\\{(\\d+)\\}|(\\{\\{|\\}\\}|[^{}]+)").findAll(k).forEach { m ->
                if (m.groupValues[1].isNotEmpty()) sb.append("(.*?)")
                else {
                    val lit = unescape(m.groupValues[2])
                    if (lit.length > longest.length) longest = lit
                    literal += lit.length
                    sb.append(Regex.escape(lit))
                }
            }
            sb.append("$")
            patterns += Pattern(Regex(sb.toString(), RegexOption.DOT_MATCHES_ALL), v, longest, literal)
        }
        // genauere Vorlagen zuerst: längster fester Textteil, dann am meisten festen Text
        patterns.sortWith(compareByDescending<Pattern> { it.hint.length }.thenByDescending { it.literal })
        return Table(exact, patterns)
    }

    private fun unescape(s: String) = s.replace("{{", "{").replace("}}", "}")

    private fun table(code: String): Table? = synchronized(this) {
        tables[code] ?: run {
            val ctx = Lang.appContext ?: return@run null
            try {
                val t = parse(ctx.assets.open("i18n/$code.json").bufferedReader().use { it.readText() })
                tables[code] = t
                t
            } catch (e: Exception) {
                Log.w("I18n", "Keine Übersetzung für $code", e)
                null
            }
        }
    }

    fun translate(en: String, code: String = Lang.code): String {
        if (en.isEmpty()) return en
        synchronized(cache) {
            if (cacheLang != code) {
                cache.clear()
                cacheLang = code
            }
            cache[en]?.let { return it }
        }
        val t = table(code) ?: return en
        val result = t.exact[en] ?: run {
            var r: String? = null
            for (p in t.patterns) {
                if (p.hint.isNotEmpty() && !en.contains(p.hint)) continue
                val m = p.regex.matchEntire(en) ?: continue
                r = Regex("\\{(\\d+)\\}").replace(p.translated) { g ->
                    m.groupValues.getOrNull(g.groupValues[1].toInt() + 1) ?: g.value
                }.replace("{{", "{").replace("}}", "}")
                break
            }
            r
        } ?: en
        synchronized(cache) { cache[en] = result }
        return result
    }
}

/** Text in der gewählten Sprache. */
fun tr(de: String, en: String): String = when (Lang.current) {
    Language.DE -> de
    Language.EN -> en
    else -> I18n.translate(en)
}

/** Englischer Text, für die weiteren Sprachen übersetzt (wo es keine deutsche Fassung gibt). */
fun tx(en: String): String = when (Lang.current) {
    Language.DE, Language.EN -> en
    else -> I18n.translate(en)
}
