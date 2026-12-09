package eu.animaengine.android.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import eu.animaengine.android.wallpaper.WallpaperBackdrop
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "app_settings")

/** How the app looks. The scene's own settings are the engine's, in its config. */
enum class ThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

/**
 * The app's own settings, kept with DataStore: how the app looks, what
 * the live wallpaper shows behind the scene, and how the scene takes
 * touches there and floating. One instance a process (`AnimaApp.settings`),
 * shared by the app, the wallpaper and the floating characters.
 */
class AppSettings(private val context: Context) {
    private val theme = stringPreferencesKey("theme")
    private val backdropKind = stringPreferencesKey("wallpaper_backdrop")
    private val backdropColor = intPreferencesKey("wallpaper_color")
    private val backdropTop = intPreferencesKey("wallpaper_top")
    private val backdropBottom = intPreferencesKey("wallpaper_bottom")
    private val pictureVersion = longPreferencesKey("wallpaper_picture")
    private val wallpaperTouch = booleanPreferencesKey("wallpaper_touch")
    private val floatingTouch = booleanPreferencesKey("floating_touch")

    val themeMode: Flow<ThemeMode> = context.dataStore.data.map { ThemeMode.of(it[theme]) }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[theme] = mode.key }
    }

    /** What the wallpaper shows behind the characters. */
    val backdrop: Flow<WallpaperBackdrop> = context.dataStore.data.map(::backdropOf).distinctUntilChanged()

    /** The version of the picture the user chose last, if any: it stays to go back to. */
    val pictureChosen: Flow<Long?> = context.dataStore.data.map { it[pictureVersion] }.distinctUntilChanged()

    suspend fun setBackdrop(backdrop: WallpaperBackdrop) {
        context.dataStore.edit {
            when (backdrop) {
                is WallpaperBackdrop.Solid -> {
                    it[backdropKind] = "solid"
                    it[backdropColor] = backdrop.color
                }
                is WallpaperBackdrop.Gradient -> {
                    it[backdropKind] = "gradient"
                    it[backdropTop] = backdrop.top
                    it[backdropBottom] = backdrop.bottom
                }
                is WallpaperBackdrop.Picture -> {
                    it[backdropKind] = "picture"
                    it[pictureVersion] = backdrop.version
                }
            }
        }
    }

    /** Whether a finger on the home screen may move the wallpaper's characters. Off unless asked for. */
    val wallpaperTouches: Flow<Boolean> = context.dataStore.data.map { it[wallpaperTouch] ?: false }.distinctUntilChanged()

    suspend fun setWallpaperTouches(on: Boolean) {
        context.dataStore.edit { it[wallpaperTouch] = on }
    }

    /**
     * Whether a finger on a floating character picks it up (on unless turned
     * off), or goes through to the app below.
     */
    val floatingTouches: Flow<Boolean> = context.dataStore.data.map { it[floatingTouch] ?: true }.distinctUntilChanged()

    suspend fun setFloatingTouches(on: Boolean) {
        context.dataStore.edit { it[floatingTouch] = on }
    }

    private fun backdropOf(prefs: Preferences): WallpaperBackdrop {
        val default = WallpaperBackdrop.DEFAULT
        return when (prefs[backdropKind]) {
            "solid" -> prefs[backdropColor]?.let { WallpaperBackdrop.Solid(it) }
            "gradient" -> {
                val top = prefs[backdropTop]
                val bottom = prefs[backdropBottom]
                if (top != null && bottom != null) WallpaperBackdrop.Gradient(top, bottom) else null
            }
            "picture" -> prefs[pictureVersion]?.let { WallpaperBackdrop.Picture(it) }
            else -> null
        } ?: default
    }
}
