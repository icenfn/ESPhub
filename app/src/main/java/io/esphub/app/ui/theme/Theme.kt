package io.esphub.app.ui.theme

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.sp
import io.esphub.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

/** 设置页可选主题色：8 个默认色，另有"跟随壁纸"。 */
enum class Accent(val key: String, val labelRes: Int, val base: Color) {
    Green("green", R.string.accent_green, Color(0xFF22C55E)),
    Blue("blue", R.string.accent_blue, Color(0xFF3B82F6)),
    Violet("violet", R.string.accent_violet, Color(0xFF8B5CF6)),
    Pink("pink", R.string.accent_pink, Color(0xFFEC4899)),
    Red("red", R.string.accent_red, Color(0xFFEF4444)),
    Orange("orange", R.string.accent_orange, Color(0xFFF97316)),
    Amber("amber", R.string.accent_amber, Color(0xFFF59E0B)),
    Teal("teal", R.string.accent_teal, Color(0xFF14B8A6)),
    ;

    companion object {
        val Default = Green
        fun fromKey(key: String?): Accent = entries.firstOrNull { it.key == key } ?: Default
    }
}

private fun tint(hsv: FloatArray, s: Float, v: Float): Color =
    Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], s.coerceIn(0f, 1f), v.coerceIn(0f, 1f))))

/**
 * 取一个色相上的阶调。明度接近两端时自动收饱和度，
 * 否则高亮档会刺眼、暗档会糊成一团，这是整套配色观感一致的关键。
 */
private fun tone(hue: Float, lightness: Float, saturation: Float): Color {
    val curve = when {
        lightness > 0.92f -> 0.55f
        lightness > 0.80f -> 0.82f
        lightness < 0.12f -> 0.62f
        else -> 1f
    }
    return Color(
        android.graphics.Color.HSVToColor(
            floatArrayOf(hue, (saturation * curve).coerceIn(0f, 1f), lightness.coerceIn(0f, 1f)),
        ),
    )
}

/**
 * 种子色只影响强调色；页面、容器、文字和边框使用固定中性灰阶。
 * 关闭表面的强调色叠加，避免导航栏或有海拔的容器重新染上主题色。
 */
private fun schemeFor(seed: Color, dark: Boolean): ColorScheme {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(seed.toArgb(), hsv)
    val hue = hsv[0]
    // 灰色种子也要有可辨识的色相，否则整套退化成无彩
    val chroma = max(0.40f, hsv[1])
    val secondaryHue = (hue + 22f) % 360f
    val tertiaryHue = (hue + 46f) % 360f
    val errorHue = 5f

    return if (dark) {
        val primary = tone(hue, 0.90f, chroma * 0.72f)
        darkColorScheme(
            primary = primary,
            onPrimary = tone(hue, 0.16f, chroma * 0.75f),
            primaryContainer = tone(hue, 0.28f, chroma * 0.55f),
            onPrimaryContainer = tone(hue, 0.94f, chroma * 0.42f),
            primaryFixed = tone(hue, 0.90f, chroma * 0.50f),
            primaryFixedDim = tone(hue, 0.72f, chroma * 0.55f),
            onPrimaryFixed = tone(hue, 0.14f, chroma * 0.70f),
            onPrimaryFixedVariant = tone(hue, 0.28f, chroma * 0.60f),
            secondary = tone(secondaryHue, 0.80f, chroma * 0.42f),
            onSecondary = tone(secondaryHue, 0.16f, chroma * 0.45f),
            secondaryContainer = tone(secondaryHue, 0.30f, chroma * 0.38f),
            onSecondaryContainer = tone(secondaryHue, 0.92f, chroma * 0.32f),
            secondaryFixed = tone(secondaryHue, 0.88f, chroma * 0.36f),
            secondaryFixedDim = tone(secondaryHue, 0.72f, chroma * 0.40f),
            onSecondaryFixed = tone(secondaryHue, 0.14f, chroma * 0.45f),
            onSecondaryFixedVariant = tone(secondaryHue, 0.28f, chroma * 0.42f),
            tertiary = tone(tertiaryHue, 0.80f, chroma * 0.50f),
            onTertiary = tone(tertiaryHue, 0.15f, chroma * 0.55f),
            tertiaryContainer = tone(tertiaryHue, 0.28f, chroma * 0.48f),
            onTertiaryContainer = tone(tertiaryHue, 0.92f, chroma * 0.38f),
            tertiaryFixed = tone(tertiaryHue, 0.88f, chroma * 0.42f),
            tertiaryFixedDim = tone(tertiaryHue, 0.72f, chroma * 0.46f),
            onTertiaryFixed = tone(tertiaryHue, 0.14f, chroma * 0.52f),
            onTertiaryFixedVariant = tone(tertiaryHue, 0.28f, chroma * 0.50f),
            error = tone(errorHue, 0.82f, 0.85f),
            onError = tone(errorHue, 0.14f, 0.80f),
            errorContainer = tone(errorHue, 0.28f, 0.72f),
            onErrorContainer = tone(errorHue, 0.94f, 0.58f),
            background = Color(0xFF121212),
            onBackground = Color(0xFFE6E6E6),
            surface = Color(0xFF121212),
            onSurface = Color(0xFFE6E6E6),
            surfaceVariant = Color(0xFF2C2C2C),
            onSurfaceVariant = Color(0xFFBFBFBF),
            surfaceDim = Color(0xFF121212),
            surfaceBright = Color(0xFF383838),
            surfaceContainerLowest = Color(0xFF0D0D0D),
            surfaceContainerLow = Color(0xFF181818),
            surfaceContainer = Color(0xFF1E1E1E),
            surfaceContainerHigh = Color(0xFF252525),
            surfaceContainerHighest = Color(0xFF2C2C2C),
            outline = Color(0xFF8F8F8F),
            outlineVariant = Color(0xFF444444),
            inverseSurface = Color(0xFFE6E6E6),
            inverseOnSurface = Color(0xFF242424),
            inversePrimary = tone(hue, 0.62f, chroma * 0.80f),
            surfaceTint = Color.Transparent,
            scrim = Color(0xFF000000),
        )
    } else {
        val primary = tone(hue, 0.55f, chroma * 0.85f)
        lightColorScheme(
            primary = primary,
            onPrimary = tone(hue, 0.99f, chroma * 0.16f),
            primaryContainer = tone(hue, 0.94f, chroma * 0.34f),
            onPrimaryContainer = tone(hue, 0.18f, chroma * 0.70f),
            primaryFixed = tone(hue, 0.94f, chroma * 0.34f),
            primaryFixedDim = tone(hue, 0.80f, chroma * 0.42f),
            onPrimaryFixed = tone(hue, 0.14f, chroma * 0.70f),
            onPrimaryFixedVariant = tone(hue, 0.30f, chroma * 0.62f),
            secondary = tone(secondaryHue, 0.45f, chroma * 0.45f),
            onSecondary = tone(secondaryHue, 0.99f, chroma * 0.14f),
            secondaryContainer = tone(secondaryHue, 0.90f, chroma * 0.30f),
            onSecondaryContainer = tone(secondaryHue, 0.18f, chroma * 0.45f),
            secondaryFixed = tone(secondaryHue, 0.92f, chroma * 0.28f),
            secondaryFixedDim = tone(secondaryHue, 0.78f, chroma * 0.36f),
            onSecondaryFixed = tone(secondaryHue, 0.14f, chroma * 0.45f),
            onSecondaryFixedVariant = tone(secondaryHue, 0.30f, chroma * 0.40f),
            tertiary = tone(tertiaryHue, 0.45f, chroma * 0.52f),
            onTertiary = tone(tertiaryHue, 0.99f, chroma * 0.16f),
            tertiaryContainer = tone(tertiaryHue, 0.90f, chroma * 0.36f),
            onTertiaryContainer = tone(tertiaryHue, 0.18f, chroma * 0.50f),
            tertiaryFixed = tone(tertiaryHue, 0.92f, chroma * 0.34f),
            tertiaryFixedDim = tone(tertiaryHue, 0.78f, chroma * 0.42f),
            onTertiaryFixed = tone(tertiaryHue, 0.14f, chroma * 0.50f),
            onTertiaryFixedVariant = tone(tertiaryHue, 0.30f, chroma * 0.46f),
            error = tone(errorHue, 0.50f, 0.88f),
            onError = tone(errorHue, 0.99f, 0.10f),
            errorContainer = tone(errorHue, 0.92f, 0.55f),
            onErrorContainer = tone(errorHue, 0.16f, 0.80f),
            background = Color(0xFFFAFAFA),
            onBackground = Color(0xFF1C1C1C),
            surface = Color(0xFFFAFAFA),
            onSurface = Color(0xFF1C1C1C),
            surfaceVariant = Color(0xFFE8E8E8),
            onSurfaceVariant = Color(0xFF505050),
            surfaceDim = Color(0xFFE0E0E0),
            surfaceBright = Color(0xFFFAFAFA),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFF5F5F5),
            surfaceContainer = Color(0xFFF0F0F0),
            surfaceContainerHigh = Color(0xFFEBEBEB),
            surfaceContainerHighest = Color(0xFFE6E6E6),
            outline = Color(0xFF757575),
            outlineVariant = Color(0xFFCCCCCC),
            inverseSurface = Color(0xFF2C2C2C),
            inverseOnSurface = Color(0xFFF0F0F0),
            inversePrimary = tone(hue, 0.85f, chroma * 0.60f),
            surfaceTint = Color.Transparent,
            scrim = Color(0xFF000000),
        )
    }
}

/** 监视器日志用的等宽样式。 */
val MonospaceStyle: TextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 12.sp,
    lineHeight = 16.sp,
)

/** 地址、大小一类的十六进制输入。 */
val HexInputKeyboard = KeyboardOptions(keyboardType = KeyboardType.Ascii)

@Composable
private fun appTypography() = MaterialTheme.typography.copy(
    titleLarge = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
)

/** 当前生效的种子色，供设置页预览。 */
@Composable
fun currentAccentSeed(accentKey: String): Color = Accent.fromKey(accentKey).base

/**
 * themeMode: system / light / dark；配色由 accentKey 选定的种子色推导。
 */
@Composable
fun ESPhubTheme(
    themeMode: String = "system",
    accentKey: String = Accent.Default.key,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = schemeFor(Accent.fromKey(accentKey).base, dark),
        typography = appTypography(),
        content = content,
    )
}
