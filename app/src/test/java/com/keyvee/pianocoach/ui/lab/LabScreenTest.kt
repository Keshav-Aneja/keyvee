package com.keyvee.pianocoach.ui.lab

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.keyvee.pianocoach.lab.LabActions
import com.keyvee.pianocoach.lab.LabAnalysisUi
import com.keyvee.pianocoach.lab.LabCalibrationCheckUi
import com.keyvee.pianocoach.lab.LabCalibrationStage
import com.keyvee.pianocoach.lab.LabCalibrationUi
import com.keyvee.pianocoach.lab.LabExportUi
import com.keyvee.pianocoach.lab.LabGuidedUi
import com.keyvee.pianocoach.lab.LabLabel
import com.keyvee.pianocoach.lab.LabMonitorStatus
import com.keyvee.pianocoach.lab.LabSequence
import com.keyvee.pianocoach.lab.LabSongSummary
import com.keyvee.pianocoach.lab.LabUiState
import com.keyvee.pianocoach.ui.theme.PianoCoachTheme
import com.keyvee.practice.PracticePhase
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1000dp-h1600dp")
class LabScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `monitor analyses labels calibration and share states are wired`() {
        var labeled: LabLabel? = null
        var shared: File? = null
        var exported = false

        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                LabScreenContent(
                    state = sampleState(),
                    actions = LabActions(
                        onLabel = { labeled = it },
                        onExport = { exported = true },
                        onShare = { shared = it }
                    ),
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("lab_warning").assertIsDisplayed()
        composeRule.onNodeWithTag("lab_monitor_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("lab_monitor_status").assertExists()
        composeRule.onNodeWithTag("lab_input_level")
            .assertTextContains("-27.3 dB", substring = true)
        composeRule.onNodeWithTag("lab_analyses").assertIsDisplayed()
        composeRule.onNodeWithText("CORRECT", substring = true).assertExists()

        composeRule.onNodeWithTag("lab_list")
            .performScrollToNode(hasTestTag("lab_label_correct"))
        composeRule.onNodeWithTag("lab_label_correct")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(LabLabel.CORRECT, labeled)

        composeRule.onNodeWithTag("lab_list")
            .performScrollToNode(hasTestTag("lab_record_audio"))
        composeRule.onNodeWithTag("lab_record_audio").assertIsOff()

        composeRule.onNodeWithTag("lab_list")
            .performScrollToNode(hasTestTag("lab_calibration_save"))
        composeRule.onNodeWithTag("lab_calibration_save")
            .assertIsEnabled()

        composeRule.onNodeWithTag("lab_list")
            .performScrollToNode(hasTestTag("lab_export"))
        composeRule.onNodeWithTag("lab_export").performClick()
        composeRule.waitForIdle()
        assertTrue(exported)

        composeRule.onNodeWithTag("lab_share").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertNotNull(shared)
    }

    @Test
    fun `permission error is visible and disables labels and export`() {
        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                LabScreenContent(
                    state = LabUiState(
                        monitorStatus = LabMonitorStatus.ERROR,
                        permissionDenied = true,
                        errorMessage = "Microphone permission is required"
                    ),
                    actions = LabActions(),
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("lab_permission_button").assertIsDisplayed()
        composeRule.onNodeWithText("Microphone permission is required").assertExists()
        composeRule.onNodeWithTag("lab_analyses_empty").assertExists()

        composeRule.onNodeWithTag("lab_list")
            .performScrollToNode(hasTestTag("lab_label_correct"))
        composeRule.onNodeWithTag("lab_label_correct").assertIsNotEnabled()

        composeRule.onNodeWithTag("lab_list")
            .performScrollToNode(hasTestTag("lab_export"))
        composeRule.onNodeWithTag("lab_export").assertIsNotEnabled()
        composeRule.onNodeWithTag("lab_share").assertIsNotEnabled()
    }

    @Test
    fun `live monitor and log show chord sets and counts`() {
        val expected = listOf(60, 64, 67)
        composeRule.setContent {
            PianoCoachTheme(dynamicColor = false) {
                LabScreenContent(
                    state = LabUiState(
                        monitorStatus = LabMonitorStatus.RUNNING,
                        sampleRate = 48_000,
                        audioSource = "UNPROCESSED",
                        expectedMidis = expected,
                        detectedMidis = listOf(60, 64, 72),
                        missingMidis = listOf(67),
                        extraMidis = listOf(72),
                        noteCount = 3,
                        chordSize = 3,
                        analyses = listOf(
                            LabAnalysisUi(
                                id = 7,
                                timestampMs = 1_234,
                                expectedMidis = expected,
                                detectedMidis = listOf(60, 64, 72),
                                bestMidi = 72,
                                decision = "WRONG",
                                expectedScoreDb = 18.0,
                                bestScoreDb = 17.0,
                                noiseFloorDb = -91.0,
                                onset = true,
                                latencyMs = 42.0,
                                missingMidis = listOf(67),
                                extraMidis = listOf(72),
                                noteCount = 3,
                                chordSize = 3
                            )
                        ),
                        lastEvent = labEventRecord(
                            expectedMidis = expected,
                            detectedMidis = listOf(60, 64, 72),
                            decision = "wrong",
                            missingMidis = listOf(67),
                            extraMidis = listOf(72)
                        ),
                        recorderActive = true,
                        sessionId = "lab-chord",
                        guided = LabGuidedUi(
                            title = "C major triad",
                            sequence = LabSequence.C_MAJOR_CHORD,
                            calibration = false,
                            phase = PracticePhase.WRONG,
                            stepIndex = 0,
                            totalSteps = 3,
                            expectedMidis = expected,
                            firstTryCorrect = 0,
                            wrongAttempts = 1,
                            completed = false,
                            heardMidis = listOf(60, 64),
                            missingMidis = listOf(67),
                            extraMidis = emptyList()
                        )
                    ),
                    actions = LabActions(),
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("lab_live_sets")
            .assertTextContains("Expected C4 / E4 / G4", substring = true)
        composeRule.onNodeWithTag("lab_live_sets")
            .assertTextContains("missing G4", substring = true)
        composeRule.onNodeWithTag("lab_live_sets")
            .assertTextContains("extra C5", substring = true)
        composeRule.onNodeWithTag("lab_live_counts")
            .assertTextContains("note count 3", substring = true)
        composeRule.onNodeWithTag("lab_live_counts")
            .assertTextContains("chord size 3", substring = true)

        composeRule.onNodeWithTag("lab_analysis_sets_7")
            .assertTextContains("Expected C4 / E4 / G4", substring = true)
        composeRule.onNodeWithTag("lab_analysis_missing_extra_7")
            .assertTextContains("missing G4", substring = true)
        composeRule.onNodeWithTag("lab_analysis_missing_extra_7")
            .assertTextContains("extra C5", substring = true)

        composeRule.onNodeWithTag("lab_list")
            .performScrollToNode(hasTestTag("lab_guided_progress"))
        composeRule.onNodeWithTag("lab_guided_progress")
            .assertTextContains("C4 / E4 / G4", substring = true)
        composeRule.onNodeWithTag("lab_guided_progress")
            .assertTextContains("chord size 3", substring = true)
        composeRule.onNodeWithTag("lab_guided_hint")
            .assertTextContains("missing G4", substring = true)
        composeRule.onNodeWithTag("lab_last_event_sets")
            .assertTextContains("note count 3", substring = true)
    }

    private fun sampleState(): LabUiState = LabUiState(
        monitorStatus = LabMonitorStatus.RUNNING,
        sampleRate = 48_000,
        audioSource = "UNPROCESSED",
        inputLevelDb = -27.3,
        noiseFloorDb = -91.2,
        expectedMidis = listOf(60),
        bestMidi = 64,
        expectedScoreDb = 17.5,
        bestScoreDb = 19.2,
        onset = true,
        analyses = listOf(
            LabAnalysisUi(
                id = 1,
                timestampMs = 1_234,
                expectedMidis = listOf(60),
                detectedMidis = listOf(60),
                bestMidi = 60,
                decision = "CORRECT",
                expectedScoreDb = 18.0,
                bestScoreDb = 18.0,
                noiseFloorDb = -91.0,
                onset = true,
                latencyMs = 42.0
            )
        ),
        lastEvent = labEventRecord(),
        eventCount = 3,
        clipCount = 1,
        recorderActive = true,
        sessionId = "lab-test",
        songs = listOf(LabSongSummary("song-1", "Test Song")),
        selectedSongId = "song-1",
        calibration = LabCalibrationUi(
            stage = LabCalibrationStage.COMPLETE,
            progress = 1f,
            silenceLevelDb = -60.2,
            noiseFloorDb = -91.0,
            checks = listOf(
                LabCalibrationCheckUi(60, "C4", 18.0),
                LabCalibrationCheckUi(64, "E4", 19.0),
                LabCalibrationCheckUi(67, "G4", 20.0),
                LabCalibrationCheckUi(72, "C5", 21.0)
            ),
            suggestedThresholdDb = 15.0f,
            message = "Calibration complete."
        ),
        currentNoteThresholdDb = 12.0f,
        export = LabExportUi(
            file = File("build/lab.zip"),
            fileName = "lab.zip",
            status = "Exported 3 events and 1 audio clip."
        )
    )
}
