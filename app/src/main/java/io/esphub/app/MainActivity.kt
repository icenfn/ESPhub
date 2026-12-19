package io.esphub.app

import android.os.Bundle
import android.os.Build
import android.graphics.drawable.ColorDrawable
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.esphub.app.data.prefs.AppSettings
import io.esphub.app.data.prefs.SettingsRepository
import io.esphub.app.ui.nav.AppNav
import io.esphub.app.ui.theme.ESPhubTheme
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

class MainActivity : ComponentActivity() {
    private var themeReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 等待保存的主题加载并应用后再绘制第一帧，避免先显示系统的明暗模式。
        val decorView = window.decorView
        decorView.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!themeReady) return false
                decorView.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
        val settingsRepository = SettingsRepository(applicationContext)
        setContent {
            val settingsFlow = remember {
                settingsRepository.settings.map<AppSettings, AppSettings?> { it }.catch { error ->
                    if (error is IOException) emit(AppSettings()) else throw error
                }
            }
            val loadedSettings by settingsFlow.collectAsStateWithLifecycle(initialValue = null)
            val settings = loadedSettings ?: return@setContent
            ESPhubTheme(
                themeMode = settings.themeMode,
                accentKey = settings.accentKey,
            ) {
                val background = MaterialTheme.colorScheme.background
                val dark = background.luminance() < 0.5f
                SideEffect {
                    window.setBackgroundDrawable(ColorDrawable(background.toArgb()))
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.auto(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        ) { dark },
                        navigationBarStyle = SystemBarStyle.auto(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        ) { dark },
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        window.isNavigationBarContrastEnforced = false
                    }
                    themeReady = true
                }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = background,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                ) {
                    AppNav(settingsRepository = settingsRepository)
                }
            }
        }
    }
}
