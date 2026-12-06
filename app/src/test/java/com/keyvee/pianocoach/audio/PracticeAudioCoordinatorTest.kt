package com.keyvee.pianocoach.audio

import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectionEvent
import com.keyvee.detector.engine.FrameFeatures
import com.keyvee.pianocoach.data.AppSettings
import com.keyvee.practice.DetectionInput
import com.keyvee.practice.NoteDecision
import com.keyvee.practice.PracticeEngine
import com.keyvee.practice.PracticePhase
import com.keyvee.practice.PracticeSnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PracticeAudioCoordinatorTest {
    @Test
    fun `correct is forwarded once and the next step re-arms`() = runTest {
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = listOf(60))
        )
        val capture = FakeCapture(FORMAT_48K)
        val detector = FakeDetectorSession(48_000)
        val factory = FakeDetectorSessionFactory(detector)
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = factory,
            scope = backgroundScope
        )

        coordinator.start()
        assertEquals(listOf(48_000), factory.requestedRates)
        assertEquals(listOf(listOf(60)), detector.expectedUpdates)
        assertTrue(detector.armedState)

        detector.processor = {
            listOf(event(Decision.CORRECT, expected = listOf(60), detected = listOf(60)))
        }
        capture.emit(block(48_000))

        assertEquals(1, engine.detections.size)
        assertEquals(NoteDecision.CORRECT, engine.detections.single().decision)
        assertEquals(listOf(60), engine.detections.single().detectedMidis)
        assertFalse(detector.armedState)

        // A second correct event for the same step must not double-advance.
        capture.emit(block(48_000))
        assertEquals(1, engine.detections.size)

        engine.updateSnapshot(
            snapshot(PracticePhase.FALLING, step = 1, expected = listOf(62))
        )
        runCurrent()
        assertFalse(detector.armedState)
        assertEquals(
            listOf(listOf(60), listOf(62)),
            detector.expectedUpdates
        )

        engine.updateSnapshot(
            snapshot(PracticePhase.LISTENING, step = 1, expected = listOf(62))
        )
        runCurrent()
        assertTrue(detector.armedState)

        detector.processor = {
            listOf(event(Decision.CORRECT, expected = listOf(62), detected = listOf(62)))
        }
        capture.emit(block(48_000))

        assertEquals(2, engine.detections.size)
        assertEquals(listOf(62), engine.detections.last().expectedMidis)

        coordinator.close()
        assertEquals(1, capture.closeCalls)
    }

    @Test
    fun `wrong and none events map to practice decisions`() = runTest {
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = listOf(60))
        )
        val capture = FakeCapture(FORMAT_48K)
        val detector = FakeDetectorSession(48_000)
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = FakeDetectorSessionFactory(detector),
            scope = backgroundScope
        )
        coordinator.start()

        detector.processor = {
            listOf(event(Decision.WRONG, expected = listOf(60), detected = listOf(61)))
        }
        capture.emit(block(48_000))

        detector.processor = { listOf(event(Decision.NONE, expected = listOf(60))) }
        capture.emit(block(48_000))

        assertEquals(
            listOf(
                DetectionInput(
                    expectedMidis = listOf(60),
                    detectedMidis = listOf(61),
                    decision = NoteDecision.WRONG
                ),
                DetectionInput(
                    expectedMidis = listOf(60),
                    detectedMidis = emptyList(),
                    decision = NoteDecision.NONE
                )
            ),
            engine.detections
        )
        coordinator.close()
    }

    @Test
    fun `events are ignored outside listening and wrong phases`() = runTest {
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.FALLING, step = 0, expected = listOf(60))
        )
        val capture = FakeCapture(FORMAT_48K)
        val detector = FakeDetectorSession(48_000)
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = FakeDetectorSessionFactory(detector),
            scope = backgroundScope
        )
        coordinator.start()
        detector.processor = {
            listOf(event(Decision.CORRECT, expected = listOf(60), detected = listOf(60)))
        }

        capture.emit(block(48_000))
        engine.updateSnapshot(
            snapshot(PracticePhase.PAUSED, step = 0, expected = listOf(60))
        )
        runCurrent()
        capture.emit(block(48_000))
        engine.updateSnapshot(
            snapshot(PracticePhase.COMPLETE, step = 4, expected = emptyList(), completed = true)
        )
        runCurrent()
        capture.emit(block(48_000))

        assertTrue(engine.detections.isEmpty())
        assertFalse(detector.armedState)

        engine.updateSnapshot(
            snapshot(PracticePhase.LISTENING, step = 0, expected = listOf(60))
        )
        runCurrent()
        assertTrue(detector.armedState)
        capture.emit(block(48_000))
        assertEquals(1, engine.detections.size)
        coordinator.close()
    }

    @Test
    fun `stale events from an earlier step are dropped`() = runTest {
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = listOf(60))
        )
        val capture = FakeCapture(FORMAT_48K)
        val detector = FakeDetectorSession(48_000)
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = FakeDetectorSessionFactory(detector),
            scope = backgroundScope
        )
        coordinator.start()

        // The step changes while the block is being analyzed.
        detector.processor = {
            engine.updateSnapshot(
                snapshot(PracticePhase.LISTENING, step = 1, expected = listOf(62))
            )
            listOf(event(Decision.CORRECT, expected = listOf(60), detected = listOf(60)))
        }
        capture.emit(block(48_000))
        assertTrue(engine.detections.isEmpty())

        // Same step, but the event was computed for a different expected set.
        engine.updateSnapshot(
            snapshot(PracticePhase.LISTENING, step = 1, expected = listOf(62))
        )
        detector.processor = {
            listOf(event(Decision.CORRECT, expected = listOf(64), detected = listOf(64)))
        }
        capture.emit(block(48_000))
        assertTrue(engine.detections.isEmpty())
        coordinator.close()
    }

    @Test
    fun `complete chord correct forwards all sets and advances once`() = runTest {
        val chord = listOf(60, 64, 67)
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = chord),
            advanceOnCorrect = true
        )
        val capture = FakeCapture(FORMAT_48K)
        val detector = FakeDetectorSession(48_000)
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = FakeDetectorSessionFactory(detector),
            scope = backgroundScope
        )
        coordinator.start()

        detector.processor = {
            // Two decisions in one block must still advance only one step.
            val correct = event(
                decision = Decision.CORRECT,
                expected = chord,
                detected = chord + 72,
                extra = listOf(72)
            )
            listOf(correct, correct)
        }
        capture.emit(block(48_000))

        val delivered = engine.detections.single()
        assertEquals(chord, delivered.expectedMidis)
        assertEquals(chord + 72, delivered.detectedMidis)
        assertEquals(emptyList<Int>(), delivered.missingMidis)
        assertEquals(listOf(72), delivered.extraMidis)
        assertEquals(NoteDecision.CORRECT, delivered.decision)
        assertEquals(1, engine.stepIndex)
        assertFalse(detector.armedState)
        coordinator.close()
    }

    @Test
    fun `partial chord wrong forwards missing and extra without advancing`() = runTest {
        val chord = listOf(60, 64, 67)
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = chord),
            advanceOnCorrect = true
        )
        val capture = FakeCapture(FORMAT_48K)
        val detector = FakeDetectorSession(48_000)
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = FakeDetectorSessionFactory(detector),
            scope = backgroundScope
        )
        coordinator.start()

        detector.processor = {
            listOf(
                event(
                    decision = Decision.WRONG,
                    expected = chord,
                    detected = listOf(60, 64, 72),
                    missing = listOf(67),
                    extra = listOf(72)
                )
            )
        }
        capture.emit(block(48_000))

        val wrong = engine.detections.single()
        assertEquals(chord, wrong.expectedMidis)
        assertEquals(listOf(60, 64, 72), wrong.detectedMidis)
        assertEquals(listOf(67), wrong.missingMidis)
        assertEquals(listOf(72), wrong.extraMidis)
        assertEquals(NoteDecision.WRONG, wrong.decision)
        assertEquals(0, engine.stepIndex)
        assertTrue(detector.armedState)

        // A wrong attempt must not prevent the next complete chord from advancing.
        detector.processor = {
            listOf(
                event(
                    decision = Decision.CORRECT,
                    expected = chord,
                    detected = chord
                )
            )
        }
        capture.emit(block(48_000))

        assertEquals(2, engine.detections.size)
        assertEquals(NoteDecision.CORRECT, engine.detections.last().decision)
        assertEquals(1, engine.stepIndex)
        coordinator.close()
    }

    @Test
    fun `stale expected-set event is suppressed when the set changes in place`() = runTest {
        val chord = listOf(60, 64, 67)
        val extended = listOf(60, 64, 67, 71)
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = chord)
        )
        val capture = FakeCapture(FORMAT_48K)
        val detector = FakeDetectorSession(48_000)
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = FakeDetectorSessionFactory(detector),
            scope = backgroundScope
        )
        coordinator.start()

        detector.processor = {
            // The expected set changes while the old set is being analyzed.
            // The legacy event omits its expected list, so the coordinator must
            // reject it based on the attempt, not on the event's own set.
            engine.updateSnapshot(
                snapshot(PracticePhase.LISTENING, step = 0, expected = extended)
            )
            listOf(
                event(
                    decision = Decision.CORRECT,
                    expected = chord,
                    detected = chord,
                    eventExpected = emptyList()
                )
            )
        }
        capture.emit(block(48_000))

        assertTrue(engine.detections.isEmpty())
        assertEquals(listOf(chord, extended), detector.expectedUpdates)

        detector.processor = {
            listOf(event(Decision.CORRECT, expected = extended, detected = extended))
        }
        capture.emit(block(48_000))

        assertEquals(1, engine.detections.size)
        assertEquals(extended, engine.detections.single().expectedMidis)
        coordinator.close()
    }

    @Test
    fun `stale event is suppressed when the same expected set moves to a new step`() = runTest {
        val chord = listOf(60, 64, 67)
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = chord)
        )
        val capture = FakeCapture(FORMAT_48K)
        val detector = FakeDetectorSession(48_000)
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = FakeDetectorSessionFactory(detector),
            scope = backgroundScope
        )
        coordinator.start()

        detector.processor = {
            engine.updateSnapshot(
                snapshot(PracticePhase.LISTENING, step = 1, expected = chord)
            )
            listOf(event(Decision.CORRECT, expected = chord, detected = chord))
        }
        capture.emit(block(48_000))

        assertTrue(engine.detections.isEmpty())
        assertEquals(listOf(chord, chord), detector.expectedUpdates)

        detector.processor = {
            listOf(event(Decision.CORRECT, expected = chord, detected = chord))
        }
        capture.emit(block(48_000))

        assertEquals(1, engine.detections.size)
        coordinator.close()
    }

    @Test
    fun `restart on the same step re-arms a detector solved by a chord`() = runTest {
        val chord = listOf(60, 64, 67)
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = chord)
        )
        val capture = FakeCapture(FORMAT_48K)
        val detector = FakeDetectorSession(48_000)
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = FakeDetectorSessionFactory(detector),
            scope = backgroundScope
        )
        coordinator.start()

        detector.processor = {
            listOf(event(Decision.CORRECT, expected = chord, detected = chord))
        }
        capture.emit(block(48_000))
        assertEquals(1, engine.detections.size)
        assertFalse(detector.armedState)

        // Restarting a one-step chart keeps the same step index and set.
        engine.updateSnapshot(
            snapshot(PracticePhase.FALLING, step = 0, expected = chord)
        )
        runCurrent()
        assertFalse(detector.armedState)

        engine.updateSnapshot(
            snapshot(PracticePhase.LISTENING, step = 0, expected = chord)
        )
        runCurrent()
        assertTrue(detector.armedState)

        capture.emit(block(48_000))
        assertEquals(2, engine.detections.size)
        coordinator.close()
    }

    @Test
    fun `pause and resume with a chord disarms and re-arms safely`() = runTest {
        val chord = listOf(60, 64, 67)
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = chord)
        )
        val capture = FakeCapture(FORMAT_48K)
        val detector = FakeDetectorSession(48_000)
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = FakeDetectorSessionFactory(detector),
            scope = backgroundScope
        )
        coordinator.start()
        assertTrue(detector.armedState)

        engine.updateSnapshot(
            snapshot(PracticePhase.PAUSED, step = 0, expected = chord)
        )
        runCurrent()
        assertFalse(detector.armedState)

        detector.processor = {
            listOf(event(Decision.CORRECT, expected = chord, detected = chord))
        }
        capture.emit(block(48_000))
        assertTrue(engine.detections.isEmpty())

        engine.updateSnapshot(
            snapshot(PracticePhase.LISTENING, step = 0, expected = chord)
        )
        runCurrent()
        assertTrue(detector.armedState)

        capture.emit(block(48_000))

        assertEquals(1, engine.detections.size)
        assertEquals(chord, engine.detections.single().expectedMidis)
        coordinator.close()
    }

    @Test
    fun `permission failure with a chord disarms and never delivers events`() = runTest {
        val chord = listOf(60, 64, 67)
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = chord)
        )
        val capture = FakeCapture(
            format = FORMAT_48K,
            startFailure = AudioCaptureError.PermissionDenied("chord permission denied")
        )
        val detector = FakeDetectorSession(48_000)
        val errors = mutableListOf<AudioCaptureError>()
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = FakeDetectorSessionFactory(detector),
            scope = backgroundScope,
            onError = { errors += it }
        )
        coordinator.start()

        assertFalse(coordinator.isRunning.value)
        assertFalse(detector.armedState)
        assertTrue(errors.single() is AudioCaptureError.PermissionDenied)

        detector.processor = {
            listOf(event(Decision.CORRECT, expected = chord, detected = chord))
        }
        capture.emit(block(48_000))
        assertTrue(engine.detections.isEmpty())
        coordinator.close()
    }

    @Test
    fun `route change with a chord disarms and stops capture`() = runTest {
        val chord = listOf(60, 64, 67)
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = chord)
        )
        val capture = FakeCapture(FORMAT_48K)
        val detector = FakeDetectorSession(48_000)
        val errors = mutableListOf<AudioCaptureError>()
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = FakeDetectorSessionFactory(detector),
            scope = backgroundScope,
            onError = { errors += it }
        )
        coordinator.start()
        assertTrue(detector.armedState)

        capture.emitError(AudioCaptureError.RouteChanged("chord route changed"))

        assertFalse(coordinator.isRunning.value)
        assertFalse(detector.armedState)
        assertTrue(errors.single() is AudioCaptureError.RouteChanged)
        assertEquals(1, capture.stopCalls)

        detector.processor = {
            listOf(event(Decision.CORRECT, expected = chord, detected = chord))
        }
        capture.emit(block(48_000))
        assertTrue(engine.detections.isEmpty())
        coordinator.close()
    }

    @Test
    fun `detector failure with a chord is reported as ReadFailed without crashing`() = runTest {
        val chord = listOf(60, 64, 67)
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = chord)
        )
        val capture = FakeCapture(FORMAT_48K)
        val detector = FakeDetectorSession(48_000)
        val errors = mutableListOf<AudioCaptureError>()
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = FakeDetectorSessionFactory(detector),
            scope = backgroundScope,
            onError = { errors += it }
        )
        coordinator.start()

        detector.processor = { throw IllegalStateException("detector boom") }
        capture.emit(block(48_000))

        val failure = errors.single() as AudioCaptureError.ReadFailed
        assertTrue(failure.message.contains("detector boom"))
        assertFalse(coordinator.isRunning.value)
        assertFalse(detector.armedState)
        assertEquals(1, capture.stopCalls)
        assertTrue(engine.detections.isEmpty())

        // The failed callback must leave the capture in a safe, inert state.
        capture.emit(block(48_000))
        assertEquals(1, errors.size)
        coordinator.close()
    }

    @Test
    fun `stop and restart reuse the capture but create a fresh detector session`() = runTest {
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = listOf(60))
        )
        val capture = FakeCapture(FORMAT_44K)
        val first = FakeDetectorSession(44_100)
        val second = FakeDetectorSession(44_100)
        val factory = QueueDetectorSessionFactory(mutableListOf(first, second))
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = factory,
            scope = backgroundScope
        )

        coordinator.start()
        assertEquals(1, capture.startCalls)
        assertTrue(first.armedState)

        coordinator.stop()
        assertEquals(1, capture.stopCalls)
        assertFalse(first.armedState)

        coordinator.start()
        assertEquals(2, capture.startCalls)
        assertEquals(listOf(44_100, 44_100), factory.requestedRates)
        assertTrue(second.armedState)
        assertEquals(0, capture.closeCalls)

        coordinator.close()
        assertEquals(1, capture.closeCalls)
    }

    @Test
    fun `capture errors are surfaced once and stop the coordinator`() = runTest {
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = listOf(60))
        )
        val capture = FakeCapture(
            format = FORMAT_48K,
            startFailure = AudioCaptureError.PermissionDenied("microphone denied")
        )
        val errors = mutableListOf<AudioCaptureError>()
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = FakeDetectorSessionFactory(FakeDetectorSession(48_000)),
            scope = backgroundScope,
            onError = { errors += it }
        )

        coordinator.start()
        assertFalse(coordinator.isRunning.value)
        assertEquals(1, errors.size)
        assertTrue(errors.single() is AudioCaptureError.PermissionDenied)

        capture.emitError(AudioCaptureError.ReadFailed("second"))
        assertEquals(1, errors.size)
        coordinator.close()
    }

    @Test
    fun `route change error is reported and stops capture`() = runTest {
        val engine = FakePracticeEngine(
            snapshot(PracticePhase.LISTENING, step = 0, expected = listOf(60))
        )
        val capture = FakeCapture(FORMAT_48K)
        val errors = mutableListOf<AudioCaptureError>()
        val coordinator = PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = FakeDetectorSessionFactory(FakeDetectorSession(48_000)),
            scope = backgroundScope,
            onError = { errors += it }
        )
        coordinator.start()
        assertTrue(coordinator.isRunning.value)

        capture.emitError(
            AudioCaptureError.RouteChanged("Audio input route changed")
        )

        assertFalse(coordinator.isRunning.value)
        assertTrue(errors.single() is AudioCaptureError.RouteChanged)
        assertEquals(1, capture.stopCalls)
        coordinator.close()
    }

    @Test
    fun `settings-aware detector factory applies gain and threshold`() {
        var settings = AppSettings(inputGain = 2.5f, noteThresholdDb = 15f)
        val factory = practiceDetectorSessionFactory { settings } as DefaultDetectorSessionFactory

        val config = factory.configFor(48_000)

        assertEquals(48_000, config.sampleRate)
        assertEquals(2.5, config.inputGain, 1e-9)
        assertEquals(15.0, config.noteThresholdDb, 1e-9)

        // The provider is read for each new session, so a settings change
        // applies on the next capture start.
        settings = AppSettings(inputGain = 3.5f, noteThresholdDb = 18f)
        val updated = factory.configFor(44_100)
        assertEquals(44_100, updated.sampleRate)
        assertEquals(3.5, updated.inputGain, 1e-9)
        assertEquals(18.0, updated.noteThresholdDb, 1e-9)
    }

    private fun snapshot(
        phase: PracticePhase,
        step: Int,
        expected: List<Int>,
        completed: Boolean = false
    ) = PracticeSnapshot(
        phase = phase,
        stepIndex = step,
        totalSteps = 5,
        expectedMidis = expected,
        completed = completed
    )

    private fun block(sampleRate: Int): AudioBlock = AudioBlock(
        samples = FloatArray(512),
        tNanos = 1_000_000_000L,
        sampleRate = sampleRate
    )

    private fun event(
        decision: Decision,
        expected: List<Int>,
        detected: List<Int> = emptyList(),
        missing: List<Int> = emptyList(),
        extra: List<Int> = emptyList(),
        eventExpected: List<Int> = expected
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
        expectedMidis = eventExpected,
        detectedMidis = detected,
        missingMidis = missing,
        extraMidis = extra
    )

    private class FakePracticeEngine(
        initial: PracticeSnapshot,
        private val advanceOnCorrect: Boolean = false
    ) : PracticeEngine {
        private val mutableState = MutableStateFlow(initial)
        override val state: StateFlow<PracticeSnapshot> = mutableState
        val detections = mutableListOf<DetectionInput>()
        var stepIndex: Int = initial.stepIndex
            private set

        override fun start() = Unit

        override fun onDetection(input: DetectionInput) {
            detections += input
            if (advanceOnCorrect && input.decision == NoteDecision.CORRECT) {
                stepIndex++
            }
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
            stepIndex
        }

        fun updateSnapshot(snapshot: PracticeSnapshot) {
            mutableState.value = snapshot
        }
    }

    private class FakeCapture(
        override val format: AudioFormatInfo,
        private val startFailure: AudioCaptureError? = null
    ) : AudioCapture {
        private var blockListener: ((AudioBlock) -> Unit)? = null
        private var errorListener: ((AudioCaptureError) -> Unit)? = null
        var startCalls = 0
        var stopCalls = 0
        var closeCalls = 0

        override fun start() {
            startCalls++
            startFailure?.let { errorListener?.invoke(it) }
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

        fun emitError(error: AudioCaptureError) {
            errorListener?.invoke(error)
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

    private class FakeDetectorSessionFactory(
        private val session: FakeDetectorSession
    ) : DetectorSessionFactory {
        val requestedRates = mutableListOf<Int>()

        override fun create(sampleRate: Int): DetectorSession {
            requestedRates += sampleRate
            return session
        }
    }

    private class QueueDetectorSessionFactory(
        private val sessions: MutableList<FakeDetectorSession>
    ) : DetectorSessionFactory {
        val requestedRates = mutableListOf<Int>()

        override fun create(sampleRate: Int): DetectorSession {
            requestedRates += sampleRate
            return sessions.removeAt(0)
        }
    }

    private companion object {
        val FORMAT_48K = AudioFormatInfo(
            sampleRate = 48_000,
            channels = 1,
            encodingBits = 16,
            sourceName = "UNPROCESSED"
        )
        val FORMAT_44K = AudioFormatInfo(
            sampleRate = 44_100,
            channels = 1,
            encodingBits = 16,
            sourceName = "MIC"
        )
    }
}
