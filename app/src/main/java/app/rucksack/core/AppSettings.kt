package app.rucksack.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Einstellungen der App (Design, Schriftgrösse usw.). Compose-Zustand, damit Änderungen sofort sichtbar sind.
 * Die Sprache steht in [Lang].
 */
object AppSettings {
    enum class Theme { SYSTEM, LIGHT, DARK }

    private var prefs: SharedPreferences? = null

    var theme by mutableStateOf(Theme.SYSTEM)
        private set

    /** Zusätzlicher Faktor zur Schriftgrösse des Handys */
    var fontScale by mutableFloatStateOf(1f)
        private set

    /** Wikipedia-Artikel im dunklen Design abdunkeln */
    var darkArticles by mutableStateOf(true)
        private set

    /** Bildschirm nicht ausschalten, solange die App offen ist (z.B. beim Lesen einer Anleitung) */
    var keepScreenOn by mutableStateOf(false)
        private set

    val FONT_STEPS = listOf(0.85f, 1f, 1.15f, 1.3f, 1.5f)

    fun init(ctx: Context) {
        val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        prefs = p
        theme = runCatching { Theme.valueOf(p.getString("theme", Theme.SYSTEM.name)!!) }.getOrDefault(Theme.SYSTEM)
        fontScale = p.getFloat("fontScale", 1f).coerceIn(FONT_STEPS.first(), FONT_STEPS.last())
        darkArticles = p.getBoolean("darkArticles", true)
        keepScreenOn = p.getBoolean("keepScreenOn", false)
    }

    fun select(t: Theme) {
        theme = t
        prefs?.edit()?.putString("theme", t.name)?.apply()
    }

    fun selectFontScale(f: Float) {
        fontScale = f.coerceIn(FONT_STEPS.first(), FONT_STEPS.last())
        prefs?.edit()?.putFloat("fontScale", fontScale)?.apply()
    }

    fun selectDarkArticles(on: Boolean) {
        darkArticles = on
        prefs?.edit()?.putBoolean("darkArticles", on)?.apply()
    }

    fun selectKeepScreenOn(on: Boolean) {
        keepScreenOn = on
        prefs?.edit()?.putBoolean("keepScreenOn", on)?.apply()
    }

    @Composable
    fun isDark(): Boolean = when (theme) {
        Theme.SYSTEM -> isSystemInDarkTheme()
        Theme.LIGHT -> false
        Theme.DARK -> true
    }
}
