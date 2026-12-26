package xin.shaohang.fastdrop.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Brand teal and amber, matching the launcher icon; dynamic color is deliberately off. */
private val Light = lightColorScheme(
    primary = Color(0xFF0E7490),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFFAFE),
    onPrimaryContainer = Color(0xFF083344),
    secondaryContainer = Color(0xFFFEF3C7),
    onSecondaryContainer = Color(0xFF78350F),
    background = Color(0xFFF5FBFC),
    surface = Color(0xFFF5FBFC),
    surfaceVariant = Color(0xFFDFF2F5),
    onSurfaceVariant = Color(0xFF3F5B63),
    error = Color(0xFFB42318),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF67E8F9),
    onPrimary = Color(0xFF083344),
    primaryContainer = Color(0xFF155E75),
    onPrimaryContainer = Color(0xFFCFFAFE),
    secondaryContainer = Color(0xFF92400E),
    onSecondaryContainer = Color(0xFFFEF3C7),
    background = Color(0xFF07252D),
    surface = Color(0xFF07252D),
    surfaceVariant = Color(0xFF12424D),
    onSurfaceVariant = Color(0xFFB6D4DB),
    error = Color(0xFFF97066),
)

@Composable
fun FastDropTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
