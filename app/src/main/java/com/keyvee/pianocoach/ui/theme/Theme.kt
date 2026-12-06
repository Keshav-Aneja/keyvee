package com.keyvee.pianocoach.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val LightColors = lightColorScheme(
    primary = Color(0xFF23555A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFA9DEE3),
    onPrimaryContainer = Color(0xFF002022),
    secondary = Color(0xFF7A5900),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDEA1),
    onSecondaryContainer = Color(0xFF261A00),
    surface = Color(0xFFFBF9F7),
    background = Color(0xFFFBF9F7)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8DD2D8),
    onPrimary = Color(0xFF00373B),
    primaryContainer = Color(0xFF064F54),
    onPrimaryContainer = Color(0xFFA9DEE3),
    secondary = Color(0xFFEEC148),
    onSecondary = Color(0xFF402D00),
    secondaryContainer = Color(0xFF5C4300),
    onSecondaryContainer = Color(0xFFFFDEA1),
    surface = Color(0xFF111413),
    background = Color(0xFF111413)
)

@Composable
fun PianoCoachTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
