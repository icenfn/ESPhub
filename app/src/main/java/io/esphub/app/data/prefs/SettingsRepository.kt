package io.esphub.app.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

data class AppSettings(
    val themeMode: String = "system",
    val accentKey: String = "green",
    val resetStrategy: String = "Classic",
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME = stringPreferencesKey("theme_mode")
        val RESET = stringPreferencesKey("reset_strategy")
        val ACCENT_KEY = stringPreferencesKey("accent_key")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            themeMode = p[Keys.THEME] ?: "system",
            accentKey = p[Keys.ACCENT_KEY] ?: "green",
            resetStrategy = p[Keys.RESET] ?: "Classic",
        )
    }

    suspend fun setAccentKey(value: String) = context.dataStore.edit { it[Keys.ACCENT_KEY] = value }
    suspend fun setThemeMode(value: String) = context.dataStore.edit { it[Keys.THEME] = value }
    suspend fun setResetStrategy(value: String) = context.dataStore.edit { it[Keys.RESET] = value }
}
