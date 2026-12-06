package com.keyvee.pianocoach.ui.practice

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import com.keyvee.chart.Chart
import com.keyvee.chart.ChartMode
import com.keyvee.chart.ChartNote
import com.keyvee.pianocoach.audio.AudioCaptureError
import com.keyvee.pianocoach.ui.components.PianoKeyboard
import com.keyvee.pianocoach.ui.components.PianoLayout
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
import org.junit.Assert.assertEquals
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
        composeRule.onNodeWithTag("practice_key_label_60").assertExists()
        composeRule.onNodeWithTag("practice_lane_label_60").assertExists()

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
        composeRule.onNodeWithText("Chord-tone recall").assertDoesNotExist()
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

    @Test
    fun `note name setting hides keyboard and lane labels`() {
        val chart = testChart(60, 62)
        val engine = UiTestEngine(chart)
        val viewModel = PracticeViewModel(chart, engine)

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                PracticeScreen(
                    viewModel = viewModel,
                    onExit = {},
                    showNoteNames = false
                )
            }
        }

        composeRule.onNodeWithTag("practice_key_label_60").assertDoesNotExist()
        composeRule.onNodeWithTag("practice_lane_label_60").assertDoesNotExist()
        composeRule.onNodeWithTag("practice_key_60")
            .assertContentDescriptionContains("C4 key, expected key")
    }

    @Test
    fun `scrub overlay exposes target controls and keyboard target`() {
        val chart = testChart(60, 62, 64, 65, 67, 69)
        val state = buildPracticeUiState(
            chart = chart,
            snapshot = PracticeSnapshot(
                phase = PracticePhase.PAUSED,
                stepIndex = 2,
                totalSteps = chart.notes.size,
                expectedMidis = listOf(64)
            )
        )
        val targets = mutableListOf<Int>()
        var committed = false
        var canceled = false

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                PracticeScreenContent(
                    state = state,
                    actions = PracticeActions(
                        onScrubTargetChange = { targets += it },
                        onScrubCommit = { committed = true },
                        onScrubCancel = { canceled = true }
                    ),
                    showDebugControls = true,
                    scrubState = PracticeScrubUiState(
                        active = true,
                        targetIndex = 2,
                        originIndex = 0
                    )
                )
            }
        }

        composeRule.onNodeWithTag("practice_scrub_lane").assertIsDisplayed()
        composeRule.onNodeWithTag("practice_scrub_target")
            .assertTextContains("Note 3 / 6")
        composeRule.onNodeWithTag("practice_key_64")
            .assertContentDescriptionContains("E4 key, expected key")

        composeRule.onNodeWithTag("practice_scrub_next").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(3), targets)
        composeRule.onNodeWithTag("practice_scrub_target")
            .assertTextContains("Note 4 / 6")

        composeRule.onNodeWithTag("practice_scrub_commit").performClick()
        composeRule.waitForIdle()
        assertTrue(committed)

        composeRule.onNodeWithTag("practice_scrub_cancel").performClick()
        composeRule.waitForIdle()
        assertTrue(canceled)
    }

    @Test
    fun `dragging the lane backward commits an earlier note`() {
        val chart = testChart(60, 62, 64, 65, 67, 69, 71, 72)
        val engine = UiTestEngine(chart)
        val viewModel = PracticeViewModel(chart, engine)

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                PracticeScreen(viewModel = viewModel, onExit = {})
            }
        }

        repeat(3) {
            composeRule.onNodeWithTag("practice_fake_correct").performClick()
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithTag("practice_progress")
            .assertTextContains("Note 4 / 8")

        composeRule.onNodeWithTag("practice_scrub_host").performTouchInput {
            swipeDown(durationMillis = 400)
        }
        composeRule.mainClock.advanceTimeBy(400)
        composeRule.waitForIdle()

        assertTrue(
            "step=${viewModel.uiState.value.snapshot.stepIndex}, " +
                "scrub=${viewModel.scrubState.value}, seeks=${engine.seekCalls}",
            viewModel.uiState.value.snapshot.stepIndex < 3
        )
        composeRule.onNodeWithTag("practice_progress")
            .assertTextContains("Note ${viewModel.uiState.value.stepNumber} / 8")
    }

    @Test
    fun `poly triad renders a bar for every chord tone and highlights all keys`() {
        val chart = testPolyChart(
            listOf(60, 64, 67),
            listOf(62, 65, 69)
        )
        val state = buildPracticeUiState(
            chart = chart,
            snapshot = PracticeSnapshot(
                phase = PracticePhase.LISTENING,
                stepIndex = 0,
                totalSteps = chart.notes.size,
                expectedMidis = chart.notes.first().expectedMidis
            )
        )

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                PracticeScreenContent(
                    state = state,
                    actions = PracticeActions()
                )
            }
        }

        composeRule.onAllNodesWithTag("practice_active_note")
            .assertCountEquals(3)
            .onFirst()
            .assertContentDescriptionContains("Active chord C4 + E4 + G4")
        composeRule.onNodeWithTag("practice_lane_label_60").assertExists()
        composeRule.onNodeWithTag("practice_lane_label_64").assertExists()
        composeRule.onNodeWithTag("practice_lane_label_67").assertExists()
        composeRule.onAllNodesWithTag("practice_upcoming_note_1")
            .assertCountEquals(3)
            .onFirst()
            .assertContentDescriptionContains("Upcoming chord D4 + F4 + A4, 1 note ahead")
        composeRule.onNodeWithTag("practice_lane_label_62").assertExists()
        composeRule.onNodeWithTag("practice_lane_label_65").assertExists()
        composeRule.onNodeWithTag("practice_lane_label_69").assertExists()
        composeRule.onNodeWithTag("practice_expected_status")
            .assertTextContains("Expected C4 + E4 + G4")
        composeRule.onNodeWithTag("practice_expected_note_count")
            .assertTextContains("3 notes")

        composeRule.onNodeWithTag("practice_key_60")
            .assertContentDescriptionContains("expected key", substring = true)
        composeRule.onNodeWithTag("practice_key_64")
            .assertContentDescriptionContains("expected key", substring = true)
        composeRule.onNodeWithTag("practice_key_67")
            .assertContentDescriptionContains("expected key", substring = true)
    }

    @Test
    fun `poly keyboard success highlight covers every chord tone`() {
        val chord = setOf(60, 64, 67)
        val window = PianoLayout.window(
            activeMidi = 64,
            chartMinMidi = 48,
            chartMaxMidi = 84,
            whiteKeyCount = 29,
            autoScroll = false
        )

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                PianoKeyboard(
                    window = window,
                    expectedMidis = chord,
                    successMidi = chord.max(),
                    successAlpha = 1f,
                    wrongFeedbackActive = false,
                    successMidis = chord,
                    modifier = Modifier.size(width = 640.dp, height = 120.dp)
                )
            }
        }

        composeRule.onNodeWithTag("practice_key_60")
            .assertContentDescriptionContains("correct", substring = true)
        composeRule.onNodeWithTag("practice_key_64")
            .assertContentDescriptionContains("correct", substring = true)
        composeRule.onNodeWithTag("practice_key_67")
            .assertContentDescriptionContains("correct", substring = true)
    }

    @Test
    fun `wide poly chord keeps every expected key in the phone window`() {
        val wideChord = listOf(36, 48, 60, 72, 84)
        val chart = testPolyChart(wideChord)
        val state = buildPracticeUiState(
            chart = chart,
            snapshot = PracticeSnapshot(
                phase = PracticePhase.LISTENING,
                stepIndex = 0,
                totalSteps = chart.notes.size,
                expectedMidis = chart.notes.first().expectedMidis
            )
        )

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                PracticeScreenContent(
                    state = state,
                    actions = PracticeActions()
                )
            }
        }

        composeRule.onAllNodesWithTag("practice_active_note")
            .assertCountEquals(wideChord.size)
        wideChord.forEach { midi ->
            composeRule.onNodeWithTag("practice_key_$midi")
                .assertContentDescriptionContains("expected key", substring = true)
        }
    }

    @Test
    fun `poly wrong partial chord reports heard missing and extra notes`() {
        val chart = testPolyChart(
            listOf(60, 64, 67),
            listOf(62, 65, 69)
        )
        val initialSnapshot = PracticeSnapshot(
            phase = PracticePhase.LISTENING,
            stepIndex = 0,
            totalSteps = chart.notes.size,
            expectedMidis = chart.notes.first().expectedMidis
        )
        val state = mutableStateOf(buildPracticeUiState(chart, initialSnapshot))

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                val uiState = remember { state }
                PracticeScreenContent(
                    state = uiState.value,
                    actions = PracticeActions(
                        onWrong = {
                            uiState.value = buildPracticeUiState(
                                chart = chart,
                                snapshot = initialSnapshot.copy(
                                    phase = PracticePhase.WRONG,
                                    heardMidis = listOf(64, 71),
                                    missingMidis = listOf(60, 67),
                                    extraMidis = listOf(71),
                                    wrongAttempts = 1
                                )
                            )
                        }
                    ),
                    showDebugControls = true
                )
            }
        }

        composeRule.onNodeWithTag("practice_fake_wrong").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("practice_feedback_wrong").assertExists()
        composeRule.onNodeWithText(
            "Heard E4, B4 \u2014 expected C4, E4, G4; " +
                "Missing C4, G4; Extra B4"
        ).assertExists()
    }

    @Test
    fun `poly completion shows chord tone recall alongside step metrics`() {
        val chart = testPolyChart(
            listOf(60, 64, 67),
            listOf(62, 65, 69)
        )
        val state = buildPracticeUiState(
            chart = chart,
            snapshot = PracticeSnapshot(
                phase = PracticePhase.COMPLETE,
                stepIndex = chart.notes.size,
                totalSteps = chart.notes.size,
                expectedMidis = emptyList(),
                firstTryCorrect = 1,
                wrongAttempts = 2,
                completed = true,
                toneCorrect = 7,
                toneTotal = 9
            )
        )

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                PracticeScreenContent(
                    state = state,
                    actions = PracticeActions()
                )
            }
        }

        composeRule.onNodeWithTag("practice_completion_overlay").assertExists()
        composeRule.onNodeWithText("First-try accuracy").assertExists()
        composeRule.onNodeWithText("50%").assertExists()
        composeRule.onNodeWithText("Wrong attempts").assertExists()
        composeRule.onNodeWithText("2").assertExists()
        composeRule.onNodeWithTag("practice_completion_chord_recall")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Chord-tone recall").assertExists()
        composeRule.onNodeWithText("78%").assertExists()
    }

    @Test
    fun `mono status and completion keep the non-chord presentation`() {
        val chart = testChart(60, 62)
        val listeningState = buildPracticeUiState(
            chart = chart,
            snapshot = PracticeSnapshot(
                phase = PracticePhase.LISTENING,
                stepIndex = 0,
                totalSteps = chart.notes.size,
                expectedMidis = chart.notes.first().expectedMidis
            )
        )

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                PracticeScreenContent(
                    state = listeningState,
                    actions = PracticeActions()
                )
            }
        }

        composeRule.onAllNodesWithTag("practice_active_note")
            .assertCountEquals(1)
        composeRule.onNodeWithTag("practice_active_note")
            .assertContentDescriptionContains("Active note C4")
        composeRule.onNodeWithTag("practice_expected_status")
            .assertTextContains("Expected C4")
        composeRule.onNodeWithTag("practice_expected_note_count").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w800dp-h400dp-land", fontScale = 2.0f)
    fun `poly phone landscape keeps practice controls visible at large font scale`() {
        val chart = testPolyChart(
            listOf(60, 64, 67),
            listOf(62, 65, 69)
        )
        val state = buildPracticeUiState(
            chart = chart,
            snapshot = PracticeSnapshot(
                phase = PracticePhase.LISTENING,
                stepIndex = 0,
                totalSteps = chart.notes.size,
                expectedMidis = chart.notes.first().expectedMidis
            )
        )

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                PracticeScreenContent(
                    state = state,
                    actions = PracticeActions(),
                    showDebugControls = true
                )
            }
        }

        composeRule.onNodeWithTag("practice_pause").assertIsDisplayed()
        composeRule.onNodeWithTag("practice_fake_correct").assertIsDisplayed()
        composeRule.onNodeWithTag("practice_keyboard").assertIsDisplayed()
        composeRule.onAllNodesWithTag("practice_active_note")
            .assertCountEquals(3)
        composeRule.onNodeWithTag("practice_expected_status").assertExists()
        composeRule.onNodeWithTag("practice_expected_note_count")
            .assertTextContains("3 notes")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w800dp-h400dp-land", fontScale = 2.0f)
    fun `poly completion controls stay reachable at large font scale`() {
        val chart = testPolyChart(
            listOf(60, 64, 67),
            listOf(62, 65, 69)
        )
        val state = buildPracticeUiState(
            chart = chart,
            snapshot = PracticeSnapshot(
                phase = PracticePhase.COMPLETE,
                stepIndex = chart.notes.size,
                totalSteps = chart.notes.size,
                expectedMidis = emptyList(),
                firstTryCorrect = 1,
                wrongAttempts = 2,
                completed = true,
                toneCorrect = 7,
                toneTotal = 9
            )
        )

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                PracticeScreenContent(
                    state = state,
                    actions = PracticeActions()
                )
            }
        }

        composeRule.onNodeWithTag("practice_completion_chord_recall")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("practice_replay")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("practice_exit")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `audio route error banner shows a retry action`() {
        val chart = testChart(60, 62)
        val state = buildPracticeUiState(
            chart = chart,
            snapshot = PracticeSnapshot(
                phase = PracticePhase.LISTENING,
                stepIndex = 0,
                totalSteps = chart.notes.size,
                expectedMidis = chart.notes.first().expectedMidis
            )
        )
        var retried = false

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                PracticeScreenContent(
                    state = state,
                    actions = PracticeActions(),
                    audioError = AudioCaptureError.RouteChanged(
                        "Audio input route changed; microphone capture stopped"
                    ),
                    onRetryAudio = { retried = true }
                )
            }
        }

        composeRule.onNodeWithTag("practice_audio_error").assertIsDisplayed()
        composeRule.onNodeWithText("Audio input changed").assertExists()
        composeRule.onNodeWithTag("practice_audio_retry").performClick()
        composeRule.waitForIdle()
        assertTrue(retried)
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

    private fun testPolyChart(vararg steps: List<Int>): Chart = Chart(
        songId = "ui-test-poly",
        title = "UI test poly chart",
        sourceFile = "ui-test-poly.mid",
        trackIndex = 0,
        trackName = null,
        mode = ChartMode.POLYPHONIC,
        notes = steps.mapIndexed { index, midis ->
            val expected = midis.distinct().sorted()
            ChartNote(
                index = index,
                midi = expected.max(),
                expectedMidis = expected,
                startMs = index * 500L,
                durationMs = 450,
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
        val seekCalls = mutableListOf<Int>()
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

        override fun seekTo(stepIndex: Int) {
            val target = stepIndex.coerceIn(0, notes.lastIndex)
            seekCalls += target
            wrongForStep = 0
            mutableState.value = mutableState.value.copy(
                phase = PracticePhase.LISTENING,
                stepIndex = target,
                expectedMidis = notes[target].expectedMidis,
                heardMidis = emptyList(),
                completed = false
            )
        }
    }
}
