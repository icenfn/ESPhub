package io.esphub.app.core.project

import android.content.Context
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import org.eclipse.tm4e.core.registry.IThemeSource

object TextMateSetup {
    private var initialized = false

    fun initialize(context: Context) {
        if (initialized) return
        runCatching {
            val app = context.applicationContext
            FileProviderRegistry.getInstance().addFileProvider(AssetsFileResolver(app.assets))
            val themePath = "textmate/esphub-dark.json"
            ThemeRegistry.getInstance().loadTheme(
                ThemeModel(
                    IThemeSource.fromInputStream(
                        FileProviderRegistry.getInstance().tryGetInputStream(themePath), themePath, null,
                    ),
                    "esphub-dark",
                ).apply { setDark(true) },
            )
            ThemeRegistry.getInstance().setTheme("esphub-dark")
            GrammarRegistry.getInstance().loadGrammars("textmate/languages.json")
            initialized = true
        }
    }
}
