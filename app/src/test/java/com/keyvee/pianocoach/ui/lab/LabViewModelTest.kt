package com.keyvee.pianocoach.ui.lab

import com.keyvee.chart.Chart
import com.keyvee.chart.ChartMode
import com.keyvee.chart.ChartNote
import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectorConfig
import com.keyvee.pianocoach.audio.AudioBlock
import com.keyvee.pianocoach.audio.AudioCaptureError
import com.keyvee.pianocoach.audio.AudioFormatInfo
import com.keyvee.pianocoach.data.InMemoryPreferencesDataStore
import com.keyvee.pianocoach.data.SettingsRepository
import com.keyvee.pianocoach.lab.LabCalibrationStage
import com.keyvee.pianocoach.lab.LabLabel
import com.keyvee.pianocoach.lab.LabMonitorStatus
import com.keyvee.pianocoach.lab.LabSequence
import com.keyvee.pianocoach.lab.LabViewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LabViewModelTest {
    @Test
    fun `monitor detects an event and labels it`() = runTest {
        withTestMain {
            val h = harness()
            h.viewModel.startMonitoring()
            runCurrent()

            assertEquals(LabMonitorStatus.RUNNING, h.viewModel.state.value.monitorStatus)
            assertEquals(48_000, h.detector.sampleRate)

            h.detector.queueEvent(labDetectionEvent())
            h.capture.emitBlock(silenceBlock(tNanos = 0L))

            val state = h.viewModel.state.value
            assertEquals(1, state.eventCount)
            assertEquals(1, state.analyses.size)
            assertEquals("CORRECT", state.analyses.first().decision)
            assertEquals(listOf(60), state.expectedMidis)
            assertTrue(state.onset)
            assertTrue(h.recorder.events.isNotEmpty())
            assertTrue(state.canLabel)

            h.viewModel.labelLast(LabLabel.FALSE_POSITIVE)

            assertEquals(listOf(LabLabel.FALSE_POSITIVE), h.recorder.labels)
            assertEquals(LabLabel.FALSE_POSITIVE, h.viewModel.state.value.lastLabel)
        }
    }

    @Test
    fun `guided sequence advances only for the current expected set`() = runTest {
        withTestMain {
            val h = harness()
            h.viewModel.startGuidedSequence(LabSequence.C_MAJOR)
            runCurrent()
            advanceTimeBy(10)
            runCurrent()

            assertEquals(listOf(60), h.detector.currentExpected)
            assertTrue(h.detector.armed)
            assertNotNull(h.viewModel.state.value.guided)

            h.detector.queueEvent(
                labDetectionEvent(
                    decision = Decision.WRONG,
                    expectedMidis = listOf(60),
                    detectedMidis = listOf(61)
                )
            )
            h.capture.emitBlock(silenceBlock(tNanos = 20_000_000L))
            runCurrent()
            assertEquals(1, h.viewModel.state.value.guided?.wrongAttempts)
            assertEquals(0, h.viewModel.state.value.guided?.stepIndex)

            h.detector.queueEvent(
                labDetectionEvent(
                    decision = Decision.CORRECT,
                    expectedMidis = listOf(65),
                    detectedMidis = listOf(65)
                )
            )
            h.capture.emitBlock(silenceBlock(tNanos = 40_000_000L))
            runCurrent()
            assertEquals(0, h.viewModel.state.value.guided?.stepIndex)

            h.detector.queueEvent(
                labDetectionEvent(
                    decision = Decision.CORRECT,
                    expectedMidis = listOf(60),
                    detectedMidis = listOf(60)
                )
            )
            h.capture.emitBlock(silenceBlock(tNanos = 60_000_000L))
            runCurrent()
            advanceTimeBy(150)
            runCurrent()

            assertEquals(1, h.viewModel.state.value.guided?.stepIndex)
            assertEquals(listOf(62), h.detector.currentExpected)
        }
    }

    @Test
    fun `guided chord sequence uses every expected note and advances on a chord`() = runTest {
        withTestMain {
            val h = harness()
            h.viewModel.startGuidedSequence(LabSequence.C_MAJOR_CHORD)
            runCurrent()
            advanceTimeBy(10)
            runCurrent()

            assertEquals(listOf(60, 64, 67), h.detector.currentExpected)
            assertEquals(listOf(60, 64, 67), h.viewModel.state.value.guided?.expectedMidis)

            h.detector.queueEvent(
                labDetectionEvent(
                    decision = Decision.CORRECT,
                    expectedMidis = listOf(60, 64, 67),
                    detectedMidis = listOf(60, 64, 67)
                )
            )
            h.capture.emitBlock(silenceBlock(tNanos = 0L))
            runCurrent()
            advanceTimeBy(150)
            runCurrent()

            val guided = h.viewModel.state.value.guided
            assertEquals(1, guided?.stepIndex)
            assertEquals(1, guided?.firstTryCorrect)
            assertEquals(listOf(64, 67, 72), h.detector.currentExpected)
        }
    }

    @Test
    fun `partial chord is wrong and label updates the chord event`() = runTest {
        withTestMain {
            val h = harness()
            h.viewModel.startMonitoring()
            runCurrent()

            h.detector.queueEvent(
                labDetectionEvent(
                    decision = Decision.WRONG,
                    expectedMidis = listOf(67, 60, 64),
                    detectedMidis = listOf(60, 64),
                    missingMidis = listOf(67)
                )
            )
            h.capture.emitBlock(silenceBlock(tNanos = 0L))
            runCurrent()

            var state = h.viewModel.state.value
            assertEquals(listOf(60, 64, 67), state.expectedMidis)
            assertEquals(listOf(60, 64), state.detectedMidis)
            assertEquals(listOf(67), state.missingMidis)
            assertEquals(emptyList<Int>(), state.extraMidis)
            assertEquals(2, state.noteCount)
            assertEquals(3, state.chordSize)
            val last = state.lastEvent
            assertNotNull(last)
            assertEquals(listOf(60, 64, 67), last?.expectedMidis)
            assertEquals(listOf(60, 64), last?.detectedMidis)
            assertEquals(listOf(67), last?.missingMidis)
            assertEquals(2, last?.noteCount)
            assertEquals(3, last?.chordSize)

            h.viewModel.labelLast(LabLabel.FALSE_NEGATIVE)

            state = h.viewModel.state.value
            assertEquals(LabLabel.FALSE_NEGATIVE, state.lastEvent?.label)
            assertEquals(listOf(LabLabel.FALSE_NEGATIVE), h.recorder.labels)
        }
    }

    @Test
    fun `stale repeated-note event cannot advance the next identical step`() = runTest {
        withTestMain {
            val h = harness()
            h.viewModel.startGuidedSequence(LabSequence.REPEATED_NOTES)
            runCurrent()
            advanceTimeBy(10)
            runCurrent()

            h.detector.queueEvent(
                labDetectionEvent(
                    decision = Decision.CORRECT,
                    expectedMidis = listOf(60),
                    detectedMidis = listOf(60)
                )
            )
            h.capture.emitBlock(silenceBlock(tNanos = 0L))
            runCurrent()
            assertEquals(0, h.viewModel.state.value.guided?.stepIndex)
            assertEquals(1, h.viewModel.state.value.guided?.firstTryCorrect)

            // While the next block is being analyzed, the engineered 120 ms
            // advance moves to the next step, whose expected note is still C4.
            // The event captured for step 0 must not advance that step.
            h.detector.onProcess = {
                advanceTimeBy(150)
                runCurrent()
            }
            h.detector.queueEvent(
                labDetectionEvent(
                    decision = Decision.CORRECT,
                    expectedMidis = listOf(60),
                    detectedMidis = listOf(60)
                )
            )
            h.capture.emitBlock(silenceBlock(tNanos = 20_000_000L))
            h.detector.onProcess = null
            runCurrent()

            val guided = h.viewModel.state.value.guided
            assertEquals(1, guided?.stepIndex)
            assertEquals(1, guided?.firstTryCorrect)
            assertEquals(0, guided?.wrongAttempts)
        }
    }

    @Test
    fun `first 20 of song loads the selected song and truncates the chart`() = runTest {
        withTestMain {
            val songChart = Chart(
                songId = "song-1",
                title = "Long Test Song",
                sourceFile = "long.mid",
                trackIndex = 0,
                trackName = "Melody",
                notes = (0 until 30).map { index ->
                    ChartNote(
                        index = index,
                        midi = 60 + index % 12,
                        expectedMidis = listOf(60 + index % 12),
                        startMs = index * 500L,
                        durationMs = 300L,
                        velocity = 90
                    )
                }
            )
            val songSource = FakeLabSongSource().apply { chart = songChart }
            val h = harness(songSource = songSource)
            runCurrent()

            h.viewModel.startGuidedSequence(LabSequence.FIRST_20_OF_SONG)
            runCurrent()
            advanceTimeBy(10)
            runCurrent()

            val guided = h.viewModel.state.value.guided
            assertNotNull(guided)
            assertEquals(20, guided?.totalSteps)
            assertEquals("First 20 \u00b7 Long Test Song", guided?.title)
        }
    }

    @Test
    fun `first 20 of a polyphonic song keeps chord expected sets`() = runTest {
        withTestMain {
            val polyNotes = (0 until 30).map { index ->
                val root = 48 + index % 12
                val expected = listOf(root, root + 4, root + 7)
                    .distinct()
                    .sorted()
                ChartNote(
                    index = index,
                    midi = expected.max(),
                    expectedMidis = expected,
                    startMs = index * 500L,
                    durationMs = 300L,
                    velocity = 90
                )
            }
            val polyChart = Chart(
                songId = "poly-song",
                title = "Two Hand Poly",
                sourceFile = "poly.mid",
                trackIndex = 0,
                trackIndices = listOf(0, 1),
                trackName = "Piano",
                mode = ChartMode.POLYPHONIC,
                notes = polyNotes
            )
            val songSource = FakeLabSongSource().apply { chart = polyChart }
            val h = harness(songSource = songSource)
            runCurrent()

            h.viewModel.startGuidedSequence(LabSequence.FIRST_20_OF_SONG)
            runCurrent()
            advanceTimeBy(10)
            runCurrent()

            val guided = h.viewModel.state.value.guided
            assertNotNull(guided)
            assertEquals(20, guided?.totalSteps)
            assertEquals(polyNotes.first().expectedMidis, guided?.expectedMidis)
            assertEquals(polyNotes.first().expectedMidis, h.detector.currentExpected)
        }
    }

    @Test
    fun `calibration measures silence records checks and saves threshold`() = runTest {
        withTestMain {
            val settings = SettingsRepository(InMemoryPreferencesDataStore())
            val h = harness(settingsRepository = settings)
            h.viewModel.startMonitoring()
            runCurrent()
            h.viewModel.startCalibration()

            var tNanos = 0L
            repeat(190) {
                h.capture.emitBlock(silenceBlock(tNanos))
                tNanos += 512L * 1_000_000_000L / 48_000L
            }
            runCurrent()

            var state = h.viewModel.state.value
            assertEquals(LabCalibrationStage.CHECKS, state.calibration.stage)
            assertNotNull(state.calibration.silenceLevelDb)
            assertNotNull(state.calibration.noiseFloorDb)
            advanceTimeBy(10)
            runCurrent()

            val midis = listOf(60, 64, 67, 72)
            midis.forEachIndexed { index, midi ->
                advanceTimeBy(200)
                runCurrent()
                assertEquals(listOf(midi), h.detector.currentExpected)
                h.detector.queueEvent(
                    labDetectionEvent(
                        expectedMidis = listOf(midi),
                        detectedMidis = listOf(midi),
                        expectedScoreDb = 18.0 + index,
                        bestScoreDb = 18.0 + index
                    )
                )
                h.capture.emitBlock(silenceBlock(tNanos))
                tNanos += 512L * 1_000_000_000L / 48_000L
                runCurrent()
                advanceTimeBy(150)
                runCurrent()
            }

            state = h.viewModel.state.value
            assertEquals(LabCalibrationStage.COMPLETE, state.calibration.stage)
            assertEquals(4, state.calibration.checks.count { it.scoreDb != null })
            assertEquals(15.0f, state.calibration.suggestedThresholdDb)

            h.viewModel.saveCalibrationThreshold()
            runCurrent()

            assertEquals(15.0f, settings.settings.first().noteThresholdDb)
            assertEquals(15.0f, h.viewModel.state.value.calibration.savedThresholdDb)
        }
    }

    @Test
    fun `export stops capture and recorder then clear deletes lab state`() = runTest {
        withTestMain {
            val h = harness()
            h.viewModel.startMonitoring()
            runCurrent()
            h.detector.queueEvent(labDetectionEvent())
            h.capture.emitBlock(silenceBlock(tNanos = 0L))
            h.recorder.audioFileList += File("0001.wav")

            h.viewModel.exportZip()
            runCurrent()

            assertEquals(1, h.exporter.exportCalls)
            assertEquals(1, h.exporter.lastAudioFiles.size)
            assertEquals(1, h.exporter.lastLog?.events?.size)
            assertTrue(h.recorder.stopped)
            assertFalse(h.viewModel.state.value.isMonitoring)
            assertNotNull(h.viewModel.state.value.export.file)
            assertEquals(1, h.viewModel.state.value.clipCount)

            h.viewModel.clearLabData()
            runCurrent()

            assertEquals(1, h.exporter.clearCalls)
            val cleared = h.viewModel.state.value
            assertEquals(0, cleared.eventCount)
            assertEquals(0, cleared.clipCount)
            assertNull(cleared.export.file)
            assertNull(cleared.sessionId)
            assertTrue(cleared.analyses.isEmpty())
            assertNull(cleared.lastEvent)
        }
    }

    @Test
    fun `permission and route errors are surfaced without crashing`() = runTest {
        withTestMain {
            val h = harness(
                captureFormat = AudioFormatInfo(
                    sampleRate = 0,
                    channels = 1,
                    encodingBits = 16,
                    sourceName = "unavailable"
                ),
                errorOnStart = AudioCaptureError.PermissionDenied("mic denied")
            )
            h.viewModel.startMonitoring()

            var state = h.viewModel.state.value
            assertEquals(LabMonitorStatus.ERROR, state.monitorStatus)
            assertTrue(state.permissionDenied)
            assertEquals("mic denied", state.errorMessage)

            h.captureFactory.format = AudioFormatInfo(
                sampleRate = 48_000,
                channels = 1,
                encodingBits = 16,
                sourceName = "UNPROCESSED"
            )
            h.captureFactory.errorOnStart = null
            h.viewModel.onMicrophonePermissionResult(true)
            runCurrent()

            state = h.viewModel.state.value
            assertTrue(state.isMonitoring)
            assertFalse(state.permissionDenied)

            h.capture.emitError(
                AudioCaptureError.RouteChanged("headset connected")
            )
            state = h.viewModel.state.value
            assertEquals(LabMonitorStatus.ERROR, state.monitorStatus)
            assertEquals("headset connected", state.routeMessage)
            assertFalse(state.isMonitoring)
        }
    }

    @Test
    fun `recorder snapshots live settings`() = runTest {
        withTestMain {
            val settings = SettingsRepository(InMemoryPreferencesDataStore())
            settings.setInputGain(2.5f)
            settings.setNoteThresholdDb(9.5f)
            val h = harness(settingsRepository = settings)
            runCurrent()

            h.viewModel.startMonitoring()
            runCurrent()

            val config = h.recorderFactory.configs.single()
            assertEquals(2.5f, config.settings.inputGain)
            assertEquals(9.5f, config.settings.noteThresholdDb)
            assertEquals(48_000, config.deviceInfo.sampleRate)
            assertEquals("Test Tablet", config.deviceInfo.model)
            assertEquals("16", config.deviceInfo.android)
            assertEquals("UNPROCESSED", config.deviceInfo.audioSource)
        }
    }

    @Test
    fun `record audio toggle forwards to the active recorder`() = runTest {
        withTestMain {
            val h = harness()
            h.viewModel.setAudioRecordingEnabled(true)
            assertTrue(h.viewModel.state.value.audioRecordingEnabled)

            h.viewModel.startMonitoring()
            runCurrent()

            assertTrue(h.recorder.audioEnabled)
            h.viewModel.setAudioRecordingEnabled(false)
            assertFalse(h.recorder.audioEnabled)
        }
    }

    @Test
    fun `lifecycle stop releases capture and lifecycle start opens a fresh one`() = runTest {
        withTestMain {
            val h = harness()
            h.viewModel.startMonitoring()
            runCurrent()
            val firstCapture = h.capture
            assertTrue(firstCapture.startCalls > 0)

            h.viewModel.onLifecycleStop()
            assertFalse(h.viewModel.state.value.isMonitoring)
            assertTrue(firstCapture.stopCalls > 0)

            h.viewModel.onLifecycleStart()
            runCurrent()

            assertTrue(h.viewModel.state.value.isMonitoring)
            assertEquals(2, h.captureFactory.captures.size)
            assertTrue(h.detector.armed)
            assertEquals(listOf(60), h.detector.currentExpected)
        }
    }

    private fun silenceBlock(tNanos: Long): AudioBlock = AudioBlock(
        samples = FloatArray(512) { 0.0005f },
        tNanos = tNanos,
        sampleRate = 48_000
    )

    private fun TestScope.harness(
        captureFormat: AudioFormatInfo = AudioFormatInfo(
            sampleRate = 48_000,
            channels = 1,
            encodingBits = 16,
            sourceName = "UNPROCESSED"
        ),
        errorOnStart: AudioCaptureError? = null,
        settingsRepository: SettingsRepository = SettingsRepository(
            InMemoryPreferencesDataStore()
        ),
        songSource: FakeLabSongSource = FakeLabSongSource()
    ): Harness {
        val captureFactory = FakeLabCaptureFactory(captureFormat).apply {
            this.errorOnStart = errorOnStart
        }
        val detectorFactory = FakeLabDetectorSessionFactory()
        val recorderFactory = FakeLabRecorderSessionFactory()
        val exporter = FakeLabExporter()
        val viewModel = LabViewModel(
            audioCaptureFactory = captureFactory,
            detectorSessionFactory = detectorFactory,
            settingsRepository = settingsRepository,
            songSource = songSource,
            recorderSessionFactory = recorderFactory,
            exporter = exporter,
            deviceModel = "Test Tablet",
            androidVersion = "16",
            detectorConfig = DetectorConfig(),
            analysisDispatcher = StandardTestDispatcher(testScheduler),
            ioDispatcher = StandardTestDispatcher(testScheduler),
            sessionIdGenerator = { "lab-test" }
        )
        viewModel.onLifecycleStart()
        runCurrent()
        return Harness(
            viewModel = viewModel,
            captureFactory = captureFactory,
            detectorFactory = detectorFactory,
            recorderFactory = recorderFactory,
            exporter = exporter
        )
    }

    private suspend fun TestScope.withTestMain(block: suspend TestScope.() -> Unit) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            block()
        } finally {
            Dispatchers.resetMain()
        }
    }

    private class Harness(
        val viewModel: LabViewModel,
        val captureFactory: FakeLabCaptureFactory,
        val detectorFactory: FakeLabDetectorSessionFactory,
        val recorderFactory: FakeLabRecorderSessionFactory,
        val exporter: FakeLabExporter
    ) {
        val capture: FakeLabAudioCapture
            get() = captureFactory.latest

        val detector: FakeLabDetectorSession
            get() = detectorFactory.latest

        val recorder: FakeLabRecorderSession
            get() = recorderFactory.latest
    }
}
