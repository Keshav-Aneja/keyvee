package com.keyvee.pianocoach.ui.practice

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.keyvee.chart.Chart
import com.keyvee.chart.ChartNote
import com.keyvee.practice.DetectionInput
import com.keyvee.practice.NoteDecision
import com.keyvee.practice.PracticeEngine
import com.keyvee.practice.PracticePhase
import com.keyvee.practice.PracticeSnapshot
import com.keyvee.pianocoach.ui.theme.PianoCoachTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h400dp-land")
class PracticeScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `fake input loop advances, stays on wrong, pauses and completes`() {
        val chart = testChart(60, 62, 64)
        val engine = UiTestEngine(chart)
        val viewModel = PracticeViewModel(chart, engine)
        var exited = false

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                PracticeScreen(
                    viewModel = viewModel,
                    onExit = { exited = true }
                )
            }
        }

        composeRule.onNodeWithTag("practice_progress")
            .assertTextContains("Note 1 / 3")
        composeRule.onNodeWithTag("practice_fake_correct").assertIsDisplayed()
        composeRule.onNodeWithTag("practice_fake_wrong").assertIsDisplayed()
        composeRule.onNodeWithTag("practice_fake_none").assertIsDisplayed()
        composeRule.onNodeWithTag("practice_pause").assertIsDisplayed()
        composeRule.onNodeWithTag("practice_active_note")
            .assertContentDescriptionContains("Active note C4")
        composeRule.onNodeWithTag("practice_key_60")
            .assertContentDescriptionContains("C4 key, expected key")

        composeRule.onNodeWithTag("practice_fake_correct").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("practice_progress")
            .assertTextContains("Note 2 / 3")

        composeRule.onNodeWithTag("practice_fake_wrong").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("practice_progress")
            .assertTextContains("Note 2 / 3")
        composeRule.onNodeWithText("Heard D#4 — expected D4").assertExists()

        composeRule.onNodeWithTag("practice_pause").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("practice_pause_overlay").assertExists()
        composeRule.onNodeWithTag("practice_pause_title").assertExists()

        composeRule.onNodeWithTag("practice_resume").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("practice_pause_overlay").assertDoesNotExist()

        composeRule.onNodeWithTag("practice_fake_correct").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("practice_fake_correct").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("practice_completion_overlay").assertExists()
        composeRule.onNodeWithText("Song complete").assertExists()
        composeRule.onNodeWithText("67%").assertExists()
        composeRule.onNodeWithTag("practice_replay").assertIsDisplayed()
        composeRule.onNodeWithTag("practice_exit").assertIsDisplayed()

        composeRule.onNodeWithTag("practice_replay").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("practice_progress")
            .assertTextContains("Note 1 / 3")

        composeRule.onNodeWithTag("practice_close").performClick()
        composeRule.waitForIdle()
        assertTrue(exited)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land")
    fun `tablet layout keeps controls visible and shows more upcoming notes`() {
        val chart = testChart(60, 62, 64, 65, 67, 69)
        val engine = UiTestEngine(chart)
        val viewModel = PracticeViewModel(chart, engine)

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                PracticeScreen(
                    viewModel = viewModel,
                    onExit = {}
                )
            }
        }

        composeRule.onNodeWithTag("practice_keyboard").assertIsDisplayed()
        composeRule.onNodeWithTag("practice_fake_correct").assertIsDisplayed()
        composeRule.onNodeWithTag("practice_pause").assertIsDisplayed()
        composeRule.onNodeWithTag("practice_upcoming_note_4").assertExists()
    }

    private fun testChart(vararg midis: Int): Chart = Chart(
        songId = "ui-test",
        title = "UI test chart",
        sourceFile = "ui-test.mid",
        trackIndex = 0,
        trackName = "Melody",
        notes = midis.mapIndexed { index, midi ->
            ChartNote(
                index = index,
                midi = midi,
                expectedMidis = listOf(midi),
                startMs = index * 500L,
                durationMs = 350,
                velocity = 90
            )
        }
    )

    private class UiTestEngine(chart: Chart) : PracticeEngine {
        private val notes = chart.notes
        private val mutableState = MutableStateFlow(
            PracticeSnapshot(
                phase = PracticePhase.LISTENING,
                stepIndex = 0,
                totalSteps = notes.size,
                expectedMidis = notes.first().expectedMidis
            )
        )
        override val state: StateFlow<PracticeSnapshot> = mutableState
        private var wrongForStep = 0

        override fun start() = Unit

        override fun onDetection(input: DetectionInput) {
            val current = mutableState.value
            when (input.decision) {
                NoteDecision.CORRECT -> {
                    val nextStep = current.stepIndex + 1
                    val firstTry = current.firstTryCorrect + if (wrongForStep == 0) 1 else 0
                    wrongForStep = 0
                    mutableState.value = if (nextStep >= notes.size) {
                        PracticeSnapshot(
                            phase = PracticePhase.COMPLETE,
                            stepIndex = notes.size,
                            totalSteps = notes.size,
                            expectedMidis = emptyList(),
                            firstTryCorrect = firstTry,
                            wrongAttempts = current.wrongAttempts,
                            completed = true
                        )
                    } else {
                        PracticeSnapshot(
                            phase = PracticePhase.LISTENING,
                            stepIndex = nextStep,
                            totalSteps = notes.size,
                            expectedMidis = notes[nextStep].expectedMidis,
                            firstTryCorrect = firstTry,
                            wrongAttempts = current.wrongAttempts,
                            completed = false
                        )
                    }
                }
                NoteDecision.WRONG -> {
                    wrongForStep++
                    mutableState.value = current.copy(
                        phase = PracticePhase.WRONG,
                        heardMidis = input.detectedMidis,
                        wrongAttempts = current.wrongAttempts + 1
                    )
                }
                NoteDecision.NONE -> {
                    mutableState.value = current.copy(heardMidis = emptyList())
                }
            }
        }

        override fun pause() {
            mutableState.value = mutableState.value.copy(phase = PracticePhase.PAUSED)
        }

        override fun resume() {
            mutableState.value = mutableState.value.copy(phase = PracticePhase.LISTENING)
        }

        override fun restart() {
            wrongForStep = 0
            mutableState.value = PracticeSnapshot(
                phase = PracticePhase.LISTENING,
                stepIndex = 0,
                totalSteps = notes.size,
                expectedMidis = notes.first().expectedMidis
            )
        }

        override fun skip() {
            val nextStep = (mutableState.value.stepIndex + 1).coerceAtMost(notes.size)
            mutableState.value = if (nextStep >= notes.size) {
                mutableState.value.copy(
                    phase = PracticePhase.COMPLETE,
                    stepIndex = notes.size,
                    expectedMidis = emptyList(),
                    completed = true
                )
            } else {
                mutableState.value.copy(
                    phase = PracticePhase.LISTENING,
                    stepIndex = nextStep,
                    expectedMidis = notes[nextStep].expectedMidis
                )
            }
        }
    }
}
