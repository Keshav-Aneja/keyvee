package com.keyvee.pianocoach.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Core practice palette: a deep indigo stage with electric note colors.
internal val PracticeGold = Color(0xFFFFC531)
internal val PracticeTeal = Color(0xFF1FD8B2)
internal val PracticeCyan = Color(0xFF3BC7FF)
internal val PracticeBackgroundTop = Color(0xFF25106E)
internal val PracticeBackgroundBottom = Color(0xFF0D052E)
internal val PracticeKeyboardWhite = Color(0xFFF5F2FF)
internal val PracticeKeyboardWhiteEdge = Color(0xFFD8D0F4)
internal val PracticeKeyboardBlack = Color.Black
internal val PracticeHitLineColor = Color(0xFFF6D36B)
internal val PracticeOnNote = Color(0xFF120A2E)

internal fun practiceNoteColor(index: Int): Color = when (index.mod(3)) {
    0 -> PracticeGold
    1 -> PracticeTeal
    else -> PracticeCyan
}

@Composable
internal fun practiceSuccessColor(): Color = PracticeTeal

@Composable
internal fun practiceSuccessContainerColor(): Color = Color(0xFF063A32)

@Composable
internal fun practiceWarningColor(): Color = Color(0xFFFF7A9B)

@Composable
internal fun practiceWarningContainerColor(): Color = Color(0xFF3A1020)
