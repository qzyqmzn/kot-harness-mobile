package agent.android.ui

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import agent.android.data.SettingsStore

/**
 * App palette: deep indigo accent with soft violet-tinted surfaces, light and
 * dark schemes tuned by hand (no wallpaper dynamic color) so the chat chrome,
 * cards and code blocks stay consistent across devices.
 */
private val LightColors = lightColorScheme(
    primary = Color(0xFF4F46E5),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE0E7FF),
    onPrimaryContainer = Color(0xFF1E1B4B),
    secondary = Color(0xFF0F766E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCCFBF1),
    onSecondaryContainer = Color(0xFF042F2E),
    tertiary = Color(0xFFB45309),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFEF3C7),
    onTertiaryContainer = Color(0xFF451A03),
    background = Color(0xFFF7F6FB),
    onBackground = Color(0xFF1B1B22),
    surface = Color(0xFFFDFCFF),
    onSurface = Color(0xFF1B1B22),
    surfaceVariant = Color(0xFFECEAF4),
    onSurfaceVariant = Color(0xFF5D5E73),
    outline = Color(0xFFD6D4E1),
    outlineVariant = Color(0xFFE7E5EF),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF5F4FA),
    surfaceContainer = Color(0xFFF0EFF6),
    surfaceContainerHigh = Color(0xFFEAE9F1),
    surfaceContainerHighest = Color(0xFFE4E3EC),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB4BCFF),
    onPrimary = Color(0xFF1E1B6E),
    primaryContainer = Color(0xFF3634A6),
    onPrimaryContainer = Color(0xFFE0E2FF),
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF003B36),
    secondaryContainer = Color(0xFF0E4F4A),
    onSecondaryContainer = Color(0xFFB8F5EC),
    tertiary = Color(0xFFFCD34D),
    onTertiary = Color(0xFF422C00),
    tertiaryContainer = Color(0xFF5C4000),
    onTertiaryContainer = Color(0xFFFFE8B0),
    background = Color(0xFF101015),
    onBackground = Color(0xFFE7E5F0),
    surface = Color(0xFF14141A),
    onSurface = Color(0xFFE7E5F0),
    surfaceVariant = Color(0xFF262633),
    onSurfaceVariant = Color(0xFFA9A7BC),
    outline = Color(0xFF3C3B4E),
    outlineVariant = Color(0xFF2C2B3A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceContainerLowest = Color(0xFF0B0B10),
    surfaceContainerLow = Color(0xFF17171F),
    surfaceContainer = Color(0xFF1B1B24),
    surfaceContainerHigh = Color(0xFF252531),
    surfaceContainerHighest = Color(0xFF30303D),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

/** Reactive appearance preferences (persisted in SettingsStore). */
object UiConfig {
    var colorKey by mutableStateOf("indigo")
    var fontScale by mutableStateOf(1f)

    fun init(context: Context) {
        val s = SettingsStore(context)
        colorKey = s.themeColor
        fontScale = s.fontScale
    }

    fun setColor(context: Context, key: String) {
        colorKey = key
        SettingsStore(context).themeColor = key
    }

    fun setFontScale(context: Context, scale: Float) {
        fontScale = scale
        SettingsStore(context).fontScale = scale
    }
}

private fun accent(base: androidx.compose.material3.ColorScheme, dark: Boolean, key: String): androidx.compose.material3.ColorScheme {
    return when (key) {
        "blue" -> if (dark) base.copy(
            primary = Color(0xFF9FCBFF), onPrimary = Color(0xFF003258),
            primaryContainer = Color(0xFF1E4E79), onPrimaryContainer = Color(0xFFD5E8FF),
        ) else base.copy(
            primary = Color(0xFF1565C0), onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFD6E7FF), onPrimaryContainer = Color(0xFF001D36),
        )
        "green" -> if (dark) base.copy(
            primary = Color(0xFF8FDBA0), onPrimary = Color(0xFF00391A),
            primaryContainer = Color(0xFF1B5233), onPrimaryContainer = Color(0xFFB4F3C2),
        ) else base.copy(
            primary = Color(0xFF2E7D32), onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFC8E6C9), onPrimaryContainer = Color(0xFF05230A),
        )
        "orange" -> if (dark) base.copy(
            primary = Color(0xFFFFB68F), onPrimary = Color(0xFF522300),
            primaryContainer = Color(0xFF7A3D12), onPrimaryContainer = Color(0xFFFFDCC9),
        ) else base.copy(
            primary = Color(0xFFC2570A), onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFFFE0CC), onPrimaryContainer = Color(0xFF3B1500),
        )
        else -> base
    }
}

@Composable
fun AgentTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val base = if (darkTheme) DarkColors else LightColors
    val scheme = accent(base, darkTheme, UiConfig.colorKey)
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * UiConfig.fontScale)) {
        MaterialTheme(
            colorScheme = scheme,
            shapes = AppShapes,
            content = content,
        )
    }
}
