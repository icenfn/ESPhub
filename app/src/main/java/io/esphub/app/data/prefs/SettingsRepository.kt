package io.esphub.app.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

data class AppSettings(
    val darkTheme: Boolean = false,
    val themeMode: String = "system",
    val accentKey: String = "green",
    val baudRate: Int = 115200,
    val developerMode: Boolean = false,
    val logLevel: String = "INFO",
    val compress: Boolean = true,
    val stubMode: Boolean = true,
    val resetStrategy: String = "Classic",
    val showTimestamps: Boolean = false,
    val hexMode: Boolean = false,
    val autoScroll: Boolean = true,
    val newline: Boolean = true,
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val DARK = booleanPreferencesKey("dark_theme")
        val THEME = stringPreferencesKey("theme_mode")
        val BAUD = intPreferencesKey("baud_rate")
        val DEV = booleanPreferencesKey("developer_mode")
        val LOG_LEVEL = stringPreferencesKey("log_level")
        val COMPRESS = booleanPreferencesKey("compress")
        val STUB = booleanPreferencesKey("stub_mode")
        val RESET = stringPreferencesKey("reset_strategy")
        val TIMESTAMPS = booleanPreferencesKey("show_timestamps")
        val HEX = booleanPreferencesKey("hex_mode")
        val AUTO_SCROLL = booleanPreferencesKey("auto_scroll")
        val NEWLINE = booleanPreferencesKey("newline")
        val ACCENT_KEY = stringPreferencesKey("accent_key")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            darkTheme = p[Keys.DARK] ?: false,
            themeMode = p[Keys.THEME] ?: "system",
            accentKey = p[Keys.ACCENT_KEY] ?: "green",
            baudRate = p[Keys.BAUD] ?: 115200,
            developerMode = p[Keys.DEV] ?: false,
            logLevel = p[Keys.LOG_LEVEL] ?: "INFO",
            compress = p[Keys.COMPRESS] ?: true,
            stubMode = p[Keys.STUB] ?: true,
            resetStrategy = p[Keys.RESET] ?: "Classic",
            showTimestamps = p[Keys.TIMESTAMPS] ?: false,
            hexMode = p[Keys.HEX] ?: false,
            autoScroll = p[Keys.AUTO_SCROLL] ?: true,
            newline = p[Keys.NEWLINE] ?: true,
        )
    }

    suspend fun setDarkTheme(value: Boolean) = context.dataStore.edit { it[Keys.DARK] = value }

    suspend fun setAccentKey(value: String) = context.dataStore.edit { it[Keys.ACCENT_KEY] = value }
    suspend fun setThemeMode(value: String) = context.dataStore.edit { it[Keys.THEME] = value }
    suspend fun setBaudRate(value: Int) = context.dataStore.edit { it[Keys.BAUD] = value }
    suspend fun setDeveloperMode(value: Boolean) = context.dataStore.edit { it[Keys.DEV] = value }
    suspend fun setLogLevel(value: String) = context.dataStore.edit { it[Keys.LOG_LEVEL] = value }
    suspend fun setCompress(value: Boolean) = context.dataStore.edit { it[Keys.COMPRESS] = value }
    suspend fun setStubMode(value: Boolean) = context.dataStore.edit { it[Keys.STUB] = value }
    suspend fun setResetStrategy(value: String) = context.dataStore.edit { it[Keys.RESET] = value }
    suspend fun setShowTimestamps(value: Boolean) = context.dataStore.edit { it[Keys.TIMESTAMPS] = value }
    suspend fun setHexMode(value: Boolean) = context.dataStore.edit { it[Keys.HEX] = value }
    suspend fun setAutoScroll(value: Boolean) = context.dataStore.edit { it[Keys.AUTO_SCROLL] = value }
    suspend fun setNewline(value: Boolean) = context.dataStore.edit { it[Keys.NEWLINE] = value }
}
