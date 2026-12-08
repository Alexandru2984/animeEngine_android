package eu.animaengine.android.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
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

/** The app's own settings, kept with DataStore. */
class AppSettings(private val context: Context) {
    private val theme = stringPreferencesKey("theme")

    val themeMode: Flow<ThemeMode> = context.dataStore.data.map { ThemeMode.of(it[theme]) }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[theme] = mode.key }
    }
}
