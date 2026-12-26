package xin.shaohang.fastdrop.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Brand orange and amber, matching the launcher icon; dynamic color is deliberately off. */
private val Light = lightColorScheme(
    primary = Color(0xFFC43E1C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBD0),
    onPrimaryContainer = Color(0xFF3A0B00),
    secondaryContainer = Color(0xFFFFE8A8),
    onSecondaryContainer = Color(0xFF4A3500),
    background = Color(0xFFFFF8F6),
    surface = Color(0xFFFFF8F6),
    surfaceVariant = Color(0xFFF8E3DC),
    onSurfaceVariant = Color(0xFF5D443D),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFF1ED),
    surfaceContainer = Color(0xFFFCEBE6),
    surfaceContainerHigh = Color(0xFFF8E5DF),
    surfaceContainerHighest = Color(0xFFF3DFD9),
    outline = Color(0xFF8A7069),
    outlineVariant = Color(0xFFDDC0B8),
    error = Color(0xFFB00045),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFFFB59E),
    onPrimary = Color(0xFF5E1600),
    primaryContainer = Color(0xFF862300),
    onPrimaryContainer = Color(0xFFFFDBD0),
    secondaryContainer = Color(0xFF5C4300),
    onSecondaryContainer = Color(0xFFFFE8A8),
    background = Color(0xFF1B110E),
    surface = Color(0xFF1B110E),
    surfaceVariant = Color(0xFF42302B),
    onSurfaceVariant = Color(0xFFE0C3BA),
    surfaceContainerLowest = Color(0xFF150C09),
    surfaceContainerLow = Color(0xFF231915),
    surfaceContainer = Color(0xFF271D19),
    surfaceContainerHigh = Color(0xFF322723),
    surfaceContainerHighest = Color(0xFF3D322E),
    outline = Color(0xFFA88C83),
    outlineVariant = Color(0xFF54433D),
    error = Color(0xFFFFB2BF),
    onError = Color(0xFF670025),
)

@Composable
fun FastDropTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
