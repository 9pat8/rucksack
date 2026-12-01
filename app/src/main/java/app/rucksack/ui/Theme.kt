package app.rucksack.ui

import app.rucksack.core.AppSettings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import app.rucksack.core.Lang
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection

private val Forest = Color(0xFF2F5D50)
private val ForestDark = Color(0xFF9BCFBE)
private val Amber = Color(0xFFB5762A)
private val Sand = Color(0xFFF6F3EC)

private val LightColors = lightColorScheme(
    primary = Forest,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFE6DD),
    onPrimaryContainer = Color(0xFF0B2A21),
    secondary = Amber,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF7DDB8),
    onSecondaryContainer = Color(0xFF3A2400),
    background = Sand,
    onBackground = Color(0xFF1C1B18),
    surface = Sand,
    onSurface = Color(0xFF1C1B18),
    surfaceVariant = Color(0xFFE7E2D6),
    onSurfaceVariant = Color(0xFF4A473F),
    surfaceContainer = Color(0xFFEFEADF),
    surfaceContainerLow = Color(0xFFF2EEE5),
    surfaceContainerHigh = Color(0xFFE9E4D8),
    outline = Color(0xFF7B776C),
)

private val DarkColors = darkColorScheme(
    primary = ForestDark,
    onPrimary = Color(0xFF00382B),
    primaryContainer = Color(0xFF16473A),
    onPrimaryContainer = Color(0xFFCFE6DD),
    secondary = Color(0xFFF0BE7E),
    onSecondary = Color(0xFF462A00),
    secondaryContainer = Color(0xFF5E3F12),
    onSecondaryContainer = Color(0xFFF7DDB8),
    background = Color(0xFF151513),
    surface = Color(0xFF151513),
)

@Composable
fun RucksackTheme(content: @Composable () -> Unit) {
    val dark = AppSettings.isDark()
    AppDensity {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            content = content,
        )
    }
}

/**
 * Schriftgrösse aus den Einstellungen zusätzlich zur Einstellung des Handys, dazu die Schreibrichtung der App-Sprache. Dialoge bekommen von Android
 * wieder die normale Dichte, deshalb rufen sie das selbst nochmals auf (absolut berechnet, nicht doppelt).
 */
@Composable
fun AppDensity(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val cfg = LocalConfiguration.current
    val density = Density(ctx.resources.displayMetrics.density, cfg.fontScale * AppSettings.fontScale)
    // Schreibrichtung nach der App-Sprache (Arabisch von rechts nach links), unabhängig von der Handysprache
    val direction = if (Lang.current.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalDensity provides density, LocalLayoutDirection provides direction, content = content)
}
