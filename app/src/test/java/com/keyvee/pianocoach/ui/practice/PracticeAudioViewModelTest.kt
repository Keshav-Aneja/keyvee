package com.keyvee.pianocoach.ui.practice

import androidx.lifecycle.viewModelScope
import com.keyvee.chart.Chart
import com.keyvee.chart.ChartNote
import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectionEvent
import com.keyvee.detector.engine.FrameFeatures
import com.keyvee.pianocoach.audio.AudioBlock
import com.keyvee.pianocoach.audio.AudioCapture
import com.keyvee.pianocoach.audio.AudioCaptureError
import com.keyvee.pianocoach.audio.AudioCaptureFactory
import com.keyvee.pianocoach.audio.AudioFormatInfo
import com.keyvee.pianocoach.audio.DetectorSession
import com.keyvee.pianocoach.audio.DetectorSessionFactory
import com.keyvee.pianocoach.data.AppSettings
import com.keyvee.practice.DetectionInput
import com.keyvee.practice.NoteDecision
import com.keyvee.practice.PracticeConfig
import com.keyvee.practice.PracticeEngine
import com.keyvee.practice.PracticePhase
import com.keyvee.practice.PracticeSnapshot
import com.keyvee.practice.WaitModePracticeEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PracticeAudioViewModelTest {
    @Test
    fun `capture is created once and reused after pause and resume`() = runTest {
        withTestMain {
            val chart = testChart(60, 62)
            val engine = AudioTestPracticeEngine(
                PracticeSnapshot(
                    phase = PracticePhase.LISTENING,
                    stepIndex = 0,
                    totalSteps = 2,
                    expectedMidis = listOf(60)
                )
            )
            val captureFactory = FakeCaptureFactory()
            val detectorFactory = FakeDetectorSessionFactory()
            val viewModel = PracticeViewModel(
                chart = chart,
                initialEngine = engine,
                audioCaptureFactory = captureFactory,
                detectorSessionFactory = detectorFactory,
                settingsProvider = {
                    AppSettings(inputGain = 2.5f, noteThresholdDb = 15f)
                }
            )
            runCurrent()

            viewModel.startAudio()
            runCurrent()
            assertEquals(1, captureFactory.createCalls)
            val capture = captureFactory.captures.single()
            assertEquals(1, capture.startCalls)
            assertEquals(listOf(48_000), detectorFactory.requestedRates)
            assertTrue(detectorFactory.sessions.single().armedState)
            assertEquals(listOf(listOf(60)), detectorFactory.sessions.single().expectedUpdates)

            // Repeated lifecycle events must not open another capture.
            viewModel.startAudio()
            runCurrent()
            assertEquals(1, captureFactory.createCalls)
            assertEquals(1, capture.startCalls)

            viewModel.pause()
            runCurrent()
            assertEquals(PracticePhase.PAUSED, viewModel.uiState.value.phase)
            assertEquals(1, capture.stopCalls)
            assertFalse(detectorFactory.sessions.single().armedState)

            viewModel.resume()
            runCurrent()
            assertEquals(1, captureFactory.createCalls)
            assertEquals(2, capture.startCalls)
            assertEquals(2, detectorFactory.sessions.size)
            assertTrue(detectorFactory.sessions.last().armedState)

            viewModel.stopAudio()
            viewModel.viewModelScope.cancel()
            runCurrent()
        }
    }

    @Test
    fun `real engine ignores none and wrong and advances on a detector correct`() = runTest {
        withTestMain {
            val chart = testChart(60, 62)
            val engine = WaitModePracticeEngine(
                chart = chart,
                config = PracticeConfig(fallDurationMs = 5, advanceDelayMs = 5),
                scope = this
            )
            val captureFactory = FakeCaptureFactory()
            val detectorFactory = FakeDetectorSessionFactory()
            val viewModel = PracticeViewModel(
                chart = chart,
                initialEngine = engine,
                audioCaptureFactory = captureFactory,
                detectorSessionFactory = detectorFactory
            )
            runCurrent()
            advanceTimeBy(20)
            runCurrent()
            assertEquals(PracticePhase.LISTENING, viewModel.uiState.value.phase)

            viewModel.startAudio()
            runCurrent()
            val capture = captureFactory.captures.single()
            val detector = detectorFactory.sessions.single()

            detector.processor = {
                listOf(event(Decision.NONE, expected = listOf(60)))
            }
            capture.emit(block())
            runCurrent()
            assertEquals(0, viewModel.uiState.value.snapshot.stepIndex)
            assertEquals(0, viewModel.uiState.value.wrongAttempts)

            detector.processor = {
                listOf(event(Decision.WRONG, expected = listOf(60), detected = listOf(61)))
            }
            capture.emit(block())
            runCurrent()
            assertEquals(0, viewModel.uiState.value.snapshot.stepIndex)
            assertEquals(1, viewModel.uiState.value.wrongAttempts)
            assertEquals(PracticePhase.WRONG, viewModel.uiState.value.phase)

            advanceTimeBy(1_600)
            runCurrent()
            assertEquals(PracticePhase.LISTENING, viewModel.uiState.value.phase)

            detector.processor = {
                listOf(event(Decision.CORRECT, expected = listOf(60), detected = listOf(60)))
            }
            capture.emit(block())
            runCurrent()
            advanceTimeBy(20)
            runCurrent()

            assertEquals(1, viewModel.uiState.value.snapshot.stepIndex)
            // The earlier wrong attempt means this step is not first-try correct.
            assertEquals(0, viewModel.uiState.value.snapshot.firstTryCorrect)

            viewModel.stopAudio()
            viewModel.viewModelScope.cancel()
            runCurrent()
        }
    }

    @Test
    fun `capture errors block auto restart and retry opens a fresh capture`() = runTest {
        withTestMain {
            val chart = testChart(60)
            val engine = AudioTestPracticeEngine(
                PracticeSnapshot(
                    phase = PracticePhase.LISTENING,
                    stepIndex = 0,
                    totalSteps = 1,
                    expectedMidis = listOf(60)
                )
            )
            val captureFactory = FakeCaptureFactory()
            captureFactory.nextStartError =
                AudioCaptureError.PermissionDenied("microphone permission denied")
            val detectorFactory = FakeDetectorSessionFactory()
            val viewModel = PracticeViewModel(
                chart = chart,
                initialEngine = engine,
                audioCaptureFactory = captureFactory,
                detectorSessionFactory = detectorFactory
            )
            runCurrent()

            viewModel.startAudio()
            runCurrent()
            assertTrue(
                viewModel.audioError.value is AudioCaptureError.PermissionDenied
            )
            assertEquals(1, captureFactory.createCalls)
            val failedCapture = captureFactory.captures.single()

            // A lifecycle resume after an error must not loop on capture creation.
            viewModel.startAudio()
            runCurrent()
            assertEquals(1, captureFactory.createCalls)

            captureFactory.nextStartError = null
            viewModel.retryAudio()
            runCurrent()

            assertNull(viewModel.audioError.value)
            assertEquals(2, captureFactory.createCalls)
            assertEquals(1, failedCapture.closeCalls)
            val retried = captureFactory.captures.last()
            assertEquals(1, retried.startCalls)
            assertEquals(2, detectorFactory.sessions.size)

            viewModel.stopAudio()
            viewModel.viewModelScope.cancel()
            runCurrent()
        }
    }

    @Test
    fun `audio calls are inert when no capture factory is supplied`() = runTest {
        withTestMain {
            val viewModel = PracticeViewModel(testChart(60))
            runCurrent()

            viewModel.startAudio()
            viewModel.stopAudio()
            viewModel.retryAudio()
            runCurrent()

            assertNull(viewModel.audioError.value)
            viewModel.viewModelScope.cancel()
            runCurrent()
        }
    }

    @Test
    fun `scrub stops capture commits the target and opens a fresh detector`() = runTest {
        withTestMain {
            val chart = testChart(60, 62, 64, 65)
            val engine = WaitModePracticeEngine(
                chart = chart,
                config = PracticeConfig(fallDurationMs = 5, advanceDelayMs = 5),
                scope = this
            )
            val captureFactory = FakeCaptureFactory()
            val detectorFactory = FakeDetectorSessionFactory()
            val viewModel = PracticeViewModel(
                chart = chart,
                initialEngine = engine,
                audioCaptureFactory = captureFactory,
                detectorSessionFactory = detectorFactory
            )
            runCurrent()
            advanceTimeBy(20)
            runCurrent()
            viewModel.startAudio()
            runCurrent()

            engine.onDetection(
                DetectionInput(
                    expectedMidis = listOf(60),
                    detectedMidis = listOf(60),
                    decision = NoteDecision.CORRECT
                )
            )
            advanceTimeBy(20)
            runCurrent()
            assertEquals(1, viewModel.uiState.value.snapshot.stepIndex)

            viewModel.beginScrub()
            runCurrent()
            assertEquals(PracticePhase.PAUSED, viewModel.uiState.value.phase)
            assertTrue(viewModel.scrubState.value.active)
            assertEquals(1, viewModel.scrubState.value.originIndex)
            assertEquals(1, captureFactory.captures.single().stopCalls)

            viewModel.updateScrubTarget(3)
            viewModel.commitScrub()
            runCurrent()

            val state = viewModel.uiState.value
            assertEquals(PracticePhase.LISTENING, state.phase)
            assertEquals(3, state.snapshot.stepIndex)
            assertEquals(listOf(65), state.expectedMidis)
            assertFalse(viewModel.scrubState.value.active)
            assertEquals(2, captureFactory.captures.single().startCalls)
            assertEquals(2, detectorFactory.sessions.size)

            viewModel.stopAudio()
            viewModel.viewModelScope.cancel()
            runCurrent()
        }
    }

    @Test
    fun `canceling scrub restores the origin and backgrounding exits scrub mode`() = runTest {
        withTestMain {
            val chart = testChart(60, 62, 64)
            val engine = WaitModePracticeEngine(
                chart = chart,
                config = PracticeConfig(fallDurationMs = 5, advanceDelayMs = 5),
                scope = this
            )
            val captureFactory = FakeCaptureFactory()
            val detectorFactory = FakeDetectorSessionFactory()
            val viewModel = PracticeViewModel(
                chart = chart,
                initialEngine = engine,
                audioCaptureFactory = captureFactory,
                detectorSessionFactory = detectorFactory
            )
            runCurrent()
            advanceTimeBy(20)
            runCurrent()
            viewModel.startAudio()
            runCurrent()

            viewModel.beginScrub()
            viewModel.updateScrubTarget(2)
            viewModel.cancelScrub()
            runCurrent()

            assertEquals(0, viewModel.uiState.value.snapshot.stepIndex)
            assertEquals(PracticePhase.LISTENING, viewModel.uiState.value.phase)
            assertFalse(viewModel.scrubState.value.active)

            viewModel.beginScrub()
            viewModel.updateScrubTarget(1)
            viewModel.onHostBackgrounded()
            runCurrent()

            assertFalse(viewModel.scrubState.value.active)
            assertEquals(PracticePhase.PAUSED, viewModel.uiState.value.phase)

            viewModel.viewModelScope.cancel()
            runCurrent()
        }
    }

    private fun TestScope.withTestMain(block: TestScope.() -> Unit) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            block()
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun testChart(vararg midis: Int): Chart = Chart(
        songId = "audio-test",
        title = "Audio test chart",
        sourceFile = "audio-test.mid",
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

    private fun block(): AudioBlock = AudioBlock(
        samples = FloatArray(512),
        tNanos = 1_000_000_000L,
        sampleRate = 48_000
    )

    private fun event(
        decision: Decision,
        expected: List<Int>,
        detected: List<Int> = emptyList()
    ): DetectionEvent = DetectionEvent(
        decision = decision,
        expectedMidi = expected.firstOrNull() ?: 60,
        detectedMidi = detected.firstOrNull(),
        scores = emptyList(),
        onsetTimeMs = 0.0,
        decisionTimeMs = 0.0,
        latencyMs = 0.0,
        features = FrameFeatures(
            frameSize = 1024,
            rmsDb = -30.0,
            noiseFloorDb = -80.0,
            onsetFlux = 1.0,
            expectedScoreDb = 0.0,
            bestScoreDb = 0.0,
            expectedCoverage = 1.0,
            bestCoverage = 1.0,
            expectedExplained = 1.0,
            bestExplained = 1.0,
            expectedRank = 0.0,
            bestRank = 0.0,
            tuningCents = 0.0,
            inharmonicityB = 0.0,
            expectedMidis = expected
        ),
        expectedMidis = expected,
        detectedMidis = detected
    )

    private class AudioTestPracticeEngine(initial: PracticeSnapshot) : PracticeEngine {
        private val mutableState = MutableStateFlow(initial)
        override val state: StateFlow<PracticeSnapshot> = mutableState
        val detections = mutableListOf<DetectionInput>()

        override fun start() = Unit

        override fun onDetection(input: DetectionInput) {
            detections += input
        }

        override fun pause() {
            mutableState.value = mutableState.value.copy(phase = PracticePhase.PAUSED)
        }

        override fun resume() {
            mutableState.value = mutableState.value.copy(phase = PracticePhase.LISTENING)
        }

        override fun restart() = Unit

        override fun skip() = Unit

        override fun seekTo(stepIndex: Int) {
            mutableState.value = mutableState.value.copy(
                phase = PracticePhase.LISTENING,
                stepIndex = stepIndex
            )
        }
    }

    private class FakeCaptureFactory : AudioCaptureFactory {
        var nextStartError: AudioCaptureError? = null
        var createCalls = 0
        val captures = mutableListOf<FakeCapture>()

        override fun create(sampleRatePreference: List<Int>): AudioCapture {
            createCalls++
            return FakeCapture(nextStartError).also { captures += it }
        }
    }

    private class FakeCapture(
        private val startError: AudioCaptureError?
    ) : AudioCapture {
        override val format = AudioFormatInfo(
            sampleRate = 48_000,
            channels = 1,
            encodingBits = 16,
            sourceName = "UNPROCESSED"
        )
        private var blockListener: ((AudioBlock) -> Unit)? = null
        private var errorListener: ((AudioCaptureError) -> Unit)? = null
        var startCalls = 0
        var stopCalls = 0
        var closeCalls = 0

        override fun start() {
            startCalls++
            startError?.let { errorListener?.invoke(it) }
        }

        override fun stop() {
            stopCalls++
        }

        override fun close() {
            closeCalls++
        }

        override fun setOnBlock(listener: (AudioBlock) -> Unit) {
            blockListener = listener
        }

        override fun setOnError(listener: (AudioCaptureError) -> Unit) {
            errorListener = listener
        }

        fun emit(block: AudioBlock) {
            blockListener?.invoke(block)
        }
    }

    private class FakeDetectorSessionFactory : DetectorSessionFactory {
        val sessions = mutableListOf<FakeDetectorSession>()
        val requestedRates = mutableListOf<Int>()

        override fun create(sampleRate: Int): DetectorSession {
            requestedRates += sampleRate
            return FakeDetectorSession(sampleRate).also { sessions += it }
        }
    }

    private class FakeDetectorSession(
        override val sampleRate: Int
    ) : DetectorSession {
        var armedState = false
        var processor: ((AudioBlock) -> List<DetectionEvent>)? = null
        val expectedUpdates = mutableListOf<List<Int>>()

        override fun setExpected(midis: List<Int>) {
            expectedUpdates += midis
        }

        override fun setArmed(armed: Boolean) {
            armedState = armed
        }

        override fun process(block: AudioBlock): List<DetectionEvent> =
            processor?.invoke(block).orEmpty()

        override fun reset() = Unit
    }
}
