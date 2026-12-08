package eu.animaengine.android

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.animaengine.android.data.ThemeMode
import eu.animaengine.android.ui.AnimaNavHost
import eu.animaengine.android.ui.theme.AnimaTheme

class MainActivity : ComponentActivity() {
    /** Opened by the wallpaper picker's settings button (the `.WallpaperSettings` alias). */
    private fun openedForWallpaper(): Boolean =
        intent?.component?.className == WALLPAPER_SETTINGS

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val settings = (application as AnimaApp).settings
        setContent {
            val mode by settings.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val systemDark = isSystemInDarkTheme()
            val dark = when (mode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // The system bars' icons as the app's theme has it, not the system's.
            DisposableEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            AnimaTheme(dark = dark) {
                AnimaNavHost(openWallpaper = openedForWallpaper(), onExit = ::finish)
            }
        }
    }
}

/** The alias the wallpaper's settings button opens (`res/xml/wallpaper.xml`): named by the namespace, whatever the application id. */
private const val WALLPAPER_SETTINGS = "eu.animaengine.android.WallpaperSettings"
