package io.esphub.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.esphub.app.data.prefs.AppSettings
import io.esphub.app.data.prefs.SettingsRepository
import io.esphub.app.ui.nav.AppNav
import io.esphub.app.ui.theme.ESPhubTheme
import java.io.File

class MainActivity : ComponentActivity() {

    private lateinit var settingsRepository: SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        settingsRepository = SettingsRepository(applicationContext)
        val app = this
        setContent {
            val settings by settingsRepository.settings
                .collectAsStateWithLifecycle(initialValue = AppSettings())
            ESPhubTheme(
                    themeMode = settings.themeMode,
                    accentKey = settings.accentKey,
                ) {
                AppNav(
                    settingsRepository = settingsRepository,
                )
            }
        }
    }
}
