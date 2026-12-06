package com.keyvee.pianocoach.ui.library

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.keyvee.pianocoach.data.BuiltInSongCatalog
import com.keyvee.pianocoach.ui.theme.PianoCoachTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h1600dp")
class LibraryScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `library groups built-ins by difficulty and opens a song`() {
        var openedSong: String? = null
        var imported = false

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                LibraryContent(
                    builtInSongs = BuiltInSongCatalog.songs,
                    userSongs = emptyList(),
                    onImport = { imported = true },
                    onOpenSong = { openedSong = it },
                    onDeleteSong = {}
                )
            }
        }

        composeRule.onNodeWithTag("library_import").performClick()
        composeRule.waitForIdle()
        assertTrue(imported)

        composeRule.onNodeWithTag("library_difficulty_easy").assertIsDisplayed()
        composeRule.onNodeWithTag("library_builtin_ode-to-joy")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals("builtin-ode-to-joy", openedSong)

        composeRule.onNodeWithTag("library_list")
            .performScrollToNode(hasTestTag("library_builtin_fur-elise"))
        composeRule.onNodeWithTag("library_builtin_fur-elise").assertIsDisplayed()

        composeRule.onNodeWithTag("library_list")
            .performScrollToNode(hasTestTag("library_builtin_moonlight-sonata"))
        composeRule.onNodeWithTag("library_builtin_moonlight-sonata").assertIsDisplayed()

        composeRule.onNodeWithTag("library_list")
            .performScrollToNode(hasTestTag("library_builtin_nocturne-op9-no2"))
        composeRule.onNodeWithTag("library_builtin_nocturne-op9-no2").assertIsDisplayed()

        composeRule.onNodeWithTag("library_list")
            .performScrollToNode(hasTestTag("library_user_songs_empty"))
        composeRule.onNodeWithText("Your imports will appear here").assertIsDisplayed()
    }
}
