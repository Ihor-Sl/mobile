package ua.kpi.tv32.reservecontrol.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import ua.kpi.tv32.reservecontrol.domain.model.Appearance
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.model.ThemeMode
import ua.kpi.tv32.reservecontrol.domain.model.ThemePalette

// Енергетична палітра: синій — мережа, бурштиновий — ДГУ, бірюзовий — АКБ
private val EnergyLight = lightColorScheme(
    primary = Color(0xFF1F5FA8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD5E3FF),
    onPrimaryContainer = Color(0xFF001B3D),
    secondary = Color(0xFF8A5100),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDDB8),
    onSecondaryContainer = Color(0xFF2C1700),
    tertiary = Color(0xFF006A60),
    background = Color(0xFFF9F9FF),
    surface = Color(0xFFF9F9FF),
)

private val EnergyDark = darkColorScheme(
    primary = Color(0xFFA7C8FF),
    onPrimary = Color(0xFF003063),
    primaryContainer = Color(0xFF00468B),
    onPrimaryContainer = Color(0xFFD5E3FF),
    secondary = Color(0xFFFFB95C),
    onSecondary = Color(0xFF482900),
    secondaryContainer = Color(0xFF673D00),
    onSecondaryContainer = Color(0xFFFFDDB8),
    tertiary = Color(0xFF6FD8C8),
    background = Color(0xFF111318),
    surface = Color(0xFF111318),
)

private val ContrastLight = lightColorScheme(
    primary = Color(0xFF00296B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF00296B),
    onPrimaryContainer = Color.White,
    secondary = Color(0xFF6B3A00),
    tertiary = Color(0xFF004D40),
    background = Color.White,
    surface = Color.White,
    onSurface = Color.Black,
    onSurfaceVariant = Color(0xFF1A1A1A),
    outline = Color.Black,
    outlineVariant = Color(0xFF444444),
)

private val ContrastDark = darkColorScheme(
    primary = Color(0xFFFFE082),
    onPrimary = Color.Black,
    primaryContainer = Color(0xFFFFE082),
    onPrimaryContainer = Color.Black,
    secondary = Color(0xFF80D8FF),
    tertiary = Color(0xFFA5D6A7),
    background = Color.Black,
    surface = Color.Black,
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFE6E6E6),
    outline = Color.White,
    outlineVariant = Color(0xFFBBBBBB),
)

/** Кольори джерел живлення, спільні для мнемосхеми, графіків і мапи. */
fun SupplySource.color(): Color = when (this) {
    SupplySource.GRID -> Color(0xFF1E88E5)
    SupplySource.GENSET -> Color(0xFFFB8C00)
    SupplySource.UPS -> Color(0xFF43A047)
    SupplySource.NONE -> Color(0xFF8D6E63)
}

val LocalDarkTheme = staticCompositionLocalOf { false }

@Composable
private fun schemeFor(palette: ThemePalette, dark: Boolean): ColorScheme = when {
    // Material You доступна з Android 12, на старіших версіях — енергетична палітра
    palette == ThemePalette.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
        val context = LocalContext.current
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    palette == ThemePalette.CONTRAST -> if (dark) ContrastDark else ContrastLight
    else -> if (dark) EnergyDark else EnergyLight
}

@Composable
fun Appearance.isDark(): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

private val AppTypography = Typography().let { base ->
    base.copy(
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun ReserveTheme(appearance: Appearance = Appearance(), content: @Composable () -> Unit) {
    val dark = appearance.isDark()
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDarkTheme provides dark,
        // Масштаб застосунку множиться на системний, тому налаштування доступності зберігаються
        LocalDensity provides Density(density.density, density.fontScale * appearance.fontScale),
    ) {
        MaterialTheme(colorScheme = schemeFor(appearance.palette, dark), typography = AppTypography, content = content)
    }
}
