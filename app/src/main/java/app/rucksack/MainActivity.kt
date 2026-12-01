package app.rucksack

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import app.rucksack.core.AppSettings
import app.rucksack.ui.RucksackRoot
import app.rucksack.ui.RucksackTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = AppSettings.isDark()
            // Statusleiste passend zum gewählten Design (auch wenn es vom Handy abweicht)
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(Color.argb(0xe6, 0xff, 0xff, 0xff), Color.argb(0x80, 0x1b, 0x1b, 0x1b)) { dark },
                )
            }
            val keepOn = AppSettings.keepScreenOn
            LaunchedEffect(keepOn) {
                if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            RucksackTheme {
                RucksackRoot()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val app = application as RucksackApp
        // alte Downloads übernehmen, wartende fortsetzen (Dienst darf nur aus dem Vordergrund starten)
        app.downloads.resume()
    }
}
