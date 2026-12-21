package eu.animaengine.android

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.animaengine.android.data.Sharing
import eu.animaengine.android.data.ThemeMode
import eu.animaengine.android.ui.AnimaNavHost
import eu.animaengine.android.ui.StartScreen
import eu.animaengine.android.ui.theme.AnimaTheme

class MainActivity : ComponentActivity() {
    /**
     * The screen to open on: the wallpaper's for the wallpaper picker's
     * settings button (the `.WallpaperSettings` alias), the floating
     * characters' for their notification and for a long press on their
     * Quick Settings tile (`.FloatingTileSettings`), else home.
     */
    private fun startScreen(): StartScreen = when {
        intent?.component?.className == WALLPAPER_SETTINGS -> StartScreen.WALLPAPER
        intent?.component?.className == FLOATING_TILE_SETTINGS -> StartScreen.FLOATING
        intent?.getStringExtra(EXTRA_OPEN) == OPEN_FLOATING -> StartScreen.FLOATING
        else -> StartScreen.HOME
    }

    /**
     * A scene or character file another app handed in, until the scenes
     * screen takes it in. Read from the intent once: not again when the
     * activity is made again (rotation), which would take it in twice.
     */
    private var received by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) received = Sharing.received(intent)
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
                AnimaNavHost(
                    start = startScreen(),
                    received = received,
                    onReceivedTaken = { received = null },
                    onExit = ::finish,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Sharing.received(intent)?.let { received = it }
    }

    companion object {
        /** Which screen to open on, for an intent from inside the app. */
        const val EXTRA_OPEN = "eu.animaengine.android.OPEN"

        /** [EXTRA_OPEN] for the floating characters' screen. */
        const val OPEN_FLOATING = "floating"
    }
}

/** The alias the wallpaper's settings button opens (`res/xml/wallpaper.xml`): named by the namespace, whatever the application id. */
private const val WALLPAPER_SETTINGS = "eu.animaengine.android.WallpaperSettings"

/** The alias a long press on the floating characters' Quick Settings tile opens. */
private const val FLOATING_TILE_SETTINGS = "eu.animaengine.android.FloatingTileSettings"
