package com.keyvee.pianocoach.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Deep indigo night palette with electric piano-note accents.
 *
 * The product uses one deliberate dark theme so the practice lane, keyboard
 * and surrounding library/import screens share the same visual language.
 */
private val PianoCoachColors = darkColorScheme(
    primary = Color(0xFF2FE0C0),
    onPrimary = Color(0xFF00201A),
    primaryContainer = Color(0xFF075247),
    onPrimaryContainer = Color(0xFFB6FFF1),
    secondary = Color(0xFFFFC531),
    onSecondary = Color(0xFF2A1D00),
    secondaryContainer = Color(0xFF5C4300),
    onSecondaryContainer = Color(0xFFFFE9B0),
    tertiary = Color(0xFF4EC3FF),
    onTertiary = Color(0xFF00263A),
    tertiaryContainer = Color(0xFF004A6B),
    onTertiaryContainer = Color(0xFFC5EDFF),
    background = Color(0xFF140A3D),
    onBackground = Color(0xFFF4F0FF),
    surface = Color(0xFF1B0F4D),
    onSurface = Color(0xFFF4F0FF),
    surfaceVariant = Color(0xFF2B1A66),
    onSurfaceVariant = Color(0xFFC9C0E8),
    outline = Color(0xFF7A69B4),
    outlineVariant = Color(0xFF3A2A75),
    error = Color(0xFFFF6B8A),
    onError = Color(0xFF3A0010),
    errorContainer = Color(0xFF5A1024),
    onErrorContainer = Color(0xFFFFD9E2),
    surfaceBright = Color(0xFF3B277E),
    surfaceDim = Color(0xFF120839),
    surfaceContainerLowest = Color(0xFF0E062E),
    surfaceContainerLow = Color(0xFF170B44),
    surfaceContainer = Color(0xFF211157),
    surfaceContainerHigh = Color(0xFF2A1766),
    surfaceContainerHighest = Color(0xFF332075)
)

@Composable
fun PianoCoachTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    // The palette is intentionally fixed: dynamic colors would break the
    // indigo/neon practice identity the product is built around.
    MaterialTheme(
        colorScheme = PianoCoachColors,
        content = content
    )
}
