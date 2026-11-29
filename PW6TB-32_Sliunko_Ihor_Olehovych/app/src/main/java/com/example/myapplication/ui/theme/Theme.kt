package com.example.myapplication.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/** ПЗ 26: режим теми, який обирає користувач. */
enum class ThemeMode(val label: String) {
    SYSTEM("Як у системі"),
    LIGHT("Світла"),
    DARK("Темна"),
}

/** ПЗ 26: набір кольорів інтерфейсу. */
enum class ThemePalette(val label: String) {
    ENERGY("Енергетична"),
    DYNAMIC("Material You"),
    CONTRAST("Висока контрастність"),
}

/** Налаштування вигляду, що зберігаються в DataStore і застосовуються до всього застосунку одразу. */
data class AppearanceSettings(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val palette: ThemePalette = ThemePalette.ENERGY,
    val fontScale: Float = 1f,
)

private val EnergyLight = lightColorScheme(
    primary = EnergyBlue40,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD5E3FF),
    onPrimaryContainer = Color(0xFF001B3D),
    secondary = Amber40,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDDB8),
    onSecondaryContainer = Color(0xFF2C1700),
    tertiary = Teal40,
    background = Color(0xFFF9F9FF),
    surface = Color(0xFFF9F9FF),
)

private val EnergyDark = darkColorScheme(
    primary = EnergyBlue80,
    onPrimary = Color(0xFF003063),
    primaryContainer = Color(0xFF00468B),
    onPrimaryContainer = Color(0xFFD5E3FF),
    secondary = Amber80,
    onSecondary = Color(0xFF482900),
    secondaryContainer = Color(0xFF673D00),
    onSecondaryContainer = Color(0xFFFFDDB8),
    tertiary = Teal80,
    background = Color(0xFF111318),
    surface = Color(0xFF111318),
)

private val ContrastLight = lightColorScheme(
    primary = Color(0xFF00296B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF00296B),
    onPrimaryContainer = Color.White,
    secondary = Color(0xFF6B3A00),
    onSecondary = Color.White,
    tertiary = Color(0xFF004D40),
    background = Color.White,
    surface = Color.White,
    onSurface = Color.Black,
    onSurfaceVariant = Color(0xFF1A1A1A),
    outline = Color.Black,
    outlineVariant = Color(0xFF444444),
    surfaceContainerLow = Color(0xFFF2F2F2),
)

private val ContrastDark = darkColorScheme(
    primary = Color(0xFFFFE082),
    onPrimary = Color.Black,
    primaryContainer = Color(0xFFFFE082),
    onPrimaryContainer = Color.Black,
    secondary = Color(0xFF80D8FF),
    onSecondary = Color.Black,
    tertiary = Color(0xFFA5D6A7),
    background = Color.Black,
    surface = Color.Black,
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFE6E6E6),
    outline = Color.White,
    outlineVariant = Color(0xFFBBBBBB),
    surfaceContainerLow = Color(0xFF121212),
)

/** Колірна схема для режиму та палітри; Material You доступна з Android 12, інакше — енергетична палітра. */
@Composable
fun colorSchemeFor(palette: ThemePalette, dark: Boolean): ColorScheme = when {
    palette == ThemePalette.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
        val context = LocalContext.current
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    palette == ThemePalette.CONTRAST -> if (dark) ContrastDark else ContrastLight
    else -> if (dark) EnergyDark else EnergyLight
}

@Composable
fun AppearanceSettings.isDark(): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun MyApplicationTheme(
    settings: AppearanceSettings = AppearanceSettings(),
    content: @Composable () -> Unit
) {
    val dark = settings.isDark()
    val density = LocalDensity.current
    // Масштаб шрифту застосунку множиться на системний — налаштування доступності не втрачаються
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * settings.fontScale)) {
        MaterialTheme(
            colorScheme = colorSchemeFor(settings.palette, dark),
            typography = Typography,
            content = content
        )
    }
}
