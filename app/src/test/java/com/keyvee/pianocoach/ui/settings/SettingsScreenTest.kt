package com.keyvee.pianocoach.ui.settings

import android.annotation.SuppressLint
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.keyvee.pianocoach.BuildConfig
import com.keyvee.pianocoach.data.InMemoryPreferencesDataStore
import com.keyvee.pianocoach.data.SettingsRepository
import com.keyvee.pianocoach.ui.theme.PianoCoachTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h900dp")
@SuppressLint("ViewModelConstructorInComposable")
class SettingsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `settings render persisted controls and lab toggle writes through`() {
        val repository = SettingsRepository(InMemoryPreferencesDataStore())
        var backedOut = false

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                SettingsScreen(
                    viewModel = SettingsViewModel(repository),
                    onBack = { backedOut = true }
                )
            }
        }

        composeRule.onNodeWithTag("settings_input_gain").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_fall_speed").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_show_note_names").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_note_threshold").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("settings_lab_mode"))
        composeRule.onNodeWithTag("settings_lab_mode").assertIsDisplayed()

        composeRule.onNodeWithTag("settings_lab_mode").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_lab_mode").assertIsOn()
        assertTrue(runBlocking { repository.settings.first().labModeEnabled })

        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("settings_about"))
        composeRule.onNodeWithText("Piano Coach ${BuildConfig.VERSION_NAME}")
            .assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitForIdle()
        assertTrue(backedOut)
    }

    @Test
    fun `release hides lab until seven taps on about`() {
        val repository = SettingsRepository(InMemoryPreferencesDataStore())

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                SettingsScreen(
                    viewModel = SettingsViewModel(repository),
                    onBack = {},
                    isDebugBuild = false
                )
            }
        }

        composeRule.onNodeWithTag("settings_lab_mode").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("settings_about"))
        repeat(7) {
            composeRule.onNodeWithTag("settings_about").performClick()
            composeRule.waitForIdle()
        }

        composeRule.waitUntil(5_000) {
            runBlocking { repository.settings.first().labModeEnabled }
        }
        assertTrue(runBlocking { repository.settings.first().labModeEnabled })
        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("settings_lab_mode"))
        composeRule.onNodeWithTag("settings_lab_mode").assertIsDisplayed().assertIsOn()
    }
}
