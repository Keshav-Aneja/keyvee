package com.keyvee.pianocoach.ui.components

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

@Composable
internal fun practiceSuccessColor(): Color =
    if (isSystemInDarkTheme()) Color(0xFF83DFA0) else Color(0xFF1B6B35)

@Composable
internal fun practiceSuccessContainerColor(): Color =
    if (isSystemInDarkTheme()) Color(0xFF12351D) else Color(0xFFD7F5DF)

@Composable
internal fun practiceWarningColor(): Color =
    if (isSystemInDarkTheme()) Color(0xFFFFC857) else Color(0xFF8A4B00)

@Composable
internal fun practiceWarningContainerColor(): Color =
    if (isSystemInDarkTheme()) Color(0xFF3E2B00) else Color(0xFFFFEBC2)
