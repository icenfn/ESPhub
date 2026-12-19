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
 * 由一个种子色推导整套 ColorScheme。
 *
 * 必须把所有角色都填满：MaterialTheme 的默认值是紫色调方案，
 * 只要 secondaryContainer、surfaceContainer 系列还留着默认值，
 * 底部导航选中胶囊、卡片、输入框就会不受主题色影响，看起来像"只换了一半颜色"。
 * 中性色也带上少量种子色相，整屏才会跟着一起偏色。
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
    val neutral = chroma * 0.10f
    val neutralVariant = chroma * 0.17f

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
            background = tone(hue, 0.10f, neutral),
            onBackground = tone(hue, 0.94f, neutral * 0.3f),
            surface = tone(hue, 0.11f, neutral),
            onSurface = tone(hue, 0.94f, neutral * 0.3f),
            surfaceVariant = tone(hue, 0.30f, neutralVariant),
            onSurfaceVariant = tone(hue, 0.80f, neutralVariant),
            surfaceDim = tone(hue, 0.06f, neutral),
            surfaceBright = tone(hue, 0.24f, neutral),
            surfaceContainerLowest = tone(hue, 0.04f, neutral),
            surfaceContainerLow = tone(hue, 0.10f, neutral),
            surfaceContainer = tone(hue, 0.13f, neutral),
            surfaceContainerHigh = tone(hue, 0.18f, neutral),
            surfaceContainerHighest = tone(hue, 0.23f, neutral),
            outline = tone(hue, 0.62f, neutralVariant),
            outlineVariant = tone(hue, 0.32f, neutralVariant),
            inverseSurface = tone(hue, 0.94f, neutral * 0.3f),
            inverseOnSurface = tone(hue, 0.16f, neutral),
            inversePrimary = tone(hue, 0.62f, chroma * 0.80f),
            surfaceTint = primary,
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
            background = tone(hue, 0.985f, neutral * 0.5f),
            onBackground = tone(hue, 0.14f, neutral),
            surface = tone(hue, 0.99f, neutral * 0.4f),
            onSurface = tone(hue, 0.14f, neutral),
            surfaceVariant = tone(hue, 0.92f, neutralVariant),
            onSurfaceVariant = tone(hue, 0.30f, neutralVariant),
            surfaceDim = tone(hue, 0.94f, neutral * 0.6f),
            surfaceBright = tone(hue, 1.00f, neutral * 0.3f),
            surfaceContainerLowest = tone(hue, 1.00f, neutral * 0.2f),
            surfaceContainerLow = tone(hue, 0.98f, neutral * 0.5f),
            surfaceContainer = tone(hue, 0.96f, neutral * 0.6f),
            surfaceContainerHigh = tone(hue, 0.94f, neutral * 0.7f),
            surfaceContainerHighest = tone(hue, 0.92f, neutralVariant),
            outline = tone(hue, 0.52f, neutralVariant),
            outlineVariant = tone(hue, 0.86f, neutralVariant),
            inverseSurface = tone(hue, 0.16f, neutral),
            inverseOnSurface = tone(hue, 0.96f, neutral * 0.3f),
            inversePrimary = tone(hue, 0.85f, chroma * 0.60f),
            surfaceTint = primary,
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
