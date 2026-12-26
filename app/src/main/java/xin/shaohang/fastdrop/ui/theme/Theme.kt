package xin.shaohang.fastdrop.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Brand teal / amber — matches launcher icon; avoid dynamic colors so branding stays consistent. */
private val BrandTeal = Color(0xFF0E7490)
private val BrandTealDeep = Color(0xFF0B3D4A)
private val BrandCyan = Color(0xFF67E8F9)
private val BrandAmber = Color(0xFFF59E0B)

private val LightColors = lightColorScheme(
    primary = BrandTeal,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFFAFE),
    onPrimaryContainer = Color(0xFF083344),
    secondary = BrandAmber,
    onSecondary = Color(0xFF422006),
    secondaryContainer = Color(0xFFFEF3C7),
    onSecondaryContainer = Color(0xFF78350F),
    tertiary = Color(0xFF0F766E),
    background = Color(0xFFF0FAFB),
    onBackground = Color(0xFF082027),
    surface = Color(0xFFF7FCFD),
    onSurface = Color(0xFF082027),
    surfaceVariant = Color(0xFFD9F1F4),
    onSurfaceVariant = Color(0xFF3F5B63),
    outline = Color(0xFF8AABB3),
    error = Color(0xFFB42318),
)

private val DarkColors = darkColorScheme(
    primary = BrandCyan,
    onPrimary = Color(0xFF083344),
    primaryContainer = Color(0xFF155E75),
    onPrimaryContainer = Color(0xFFCFFAFE),
    secondary = Color(0xFFFBBF24),
    onSecondary = Color(0xFF422006),
    secondaryContainer = Color(0xFF92400E),
    onSecondaryContainer = Color(0xFFFEF3C7),
    background = BrandTealDeep,
    onBackground = Color(0xFFE0F2FE),
    surface = Color(0xFF0A2E36),
    onSurface = Color(0xFFE0F2FE),
    surfaceVariant = Color(0xFF134E5A),
    onSurfaceVariant = Color(0xFFB6D4DB),
    outline = Color(0xFF6B9099),
    error = Color(0xFFF97066),
)

@Composable
fun FastDropTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
