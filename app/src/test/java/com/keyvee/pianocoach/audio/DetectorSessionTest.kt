package com.keyvee.pianocoach.audio

import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectionEvent
import com.keyvee.detector.engine.DetectorConfig
import com.keyvee.detector.engine.FrameFeatures
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectorSessionTest {
    @Test
    fun `passes expected notes and arming through to the engine`() {
        val engine = FakeDetectorEngine(sampleRate = 44_100)
        val session = DefaultDetectorSession(engine, sampleRate = 44_100)

        session.setArmed(true)
        assertTrue(engine.armedState)

        session.setExpected(listOf(64, 60, 67))
        assertArrayEquals(intArrayOf(64, 60, 67), engine.expectedNotes)
        assertTrue(engine.armedState)

        session.setExpected(emptyList())
        assertFalse(engine.armedState)

        session.reset()
        assertEquals(1, engine.resetCalls)
    }

    @Test
    fun `full chord set survives repeated sets arming and reset`() {
        val engine = FakeDetectorEngine(sampleRate = 48_000)
        val session = DefaultDetectorSession(engine, sampleRate = 48_000)
        val chord = listOf(60, 64, 67)

        session.setArmed(true)
        session.setExpected(chord)
        assertArrayEquals(chord.toIntArray(), engine.expectedNotes)
        assertTrue(engine.armedState)

        // Repeating the same set or arming request must not disturb the engine.
        session.setExpected(chord)
        session.setArmed(true)
        assertArrayEquals(chord.toIntArray(), engine.expectedNotes)
        assertTrue(engine.armedState)

        session.setArmed(false)
        session.setExpected(chord)
        assertFalse(engine.armedState)

        session.reset()
        assertEquals(1, engine.resetCalls)
        assertArrayEquals(chord.toIntArray(), engine.expectedNotes)
        assertFalse(engine.armedState)

        session.setArmed(true)
        assertTrue(engine.armedState)

        // An empty expected set disarms, and a later non-empty set re-arms
        // because the host still wants the detector listening.
        session.setExpected(emptyList())
        assertFalse(engine.armedState)
        session.setArmed(true)
        assertFalse(engine.armedState)

        session.setExpected(listOf(65, 69, 72))
        assertArrayEquals(intArrayOf(65, 69, 72), engine.expectedNotes)
        assertTrue(engine.armedState)
    }

    @Test
    fun `reset with no expected set leaves the detector disarmed`() {
        val engine = FakeDetectorEngine(sampleRate = 44_100)
        val session = DefaultDetectorSession(engine, sampleRate = 44_100)

        session.setArmed(true)
        session.setExpected(emptyList())
        session.reset()

        assertEquals(1, engine.resetCalls)
        assertFalse(engine.armedState)
        session.setArmed(true)
        assertFalse(engine.armedState)
    }

    @Test
    fun `returns detector events with their decision and detected set intact`() {
        val engine = FakeDetectorEngine(sampleRate = 48_000)
        val session = DefaultDetectorSession(engine, sampleRate = 48_000)
        val correct = event(
            decision = Decision.CORRECT,
            expected = listOf(60),
            detected = listOf(60)
        )
        val wrong = event(
            decision = Decision.WRONG,
            expected = listOf(62),
            detected = listOf(65)
        )
        engine.events = listOf(correct, wrong)
        session.setExpected(listOf(60))
        session.setArmed(true)

        val result = session.process(
            AudioBlock(
                samples = FloatArray(512),
                tNanos = 7_000_000_000L,
                sampleRate = 48_000
            )
        )

        assertEquals(listOf(correct, wrong), result)
        assertEquals(Decision.CORRECT, result[0].decision)
        assertEquals(listOf(65), result[1].detectedMidis)
        assertEquals(512, engine.lastLength)
        assertEquals(7_000_000_000L, engine.lastTimestampNanos)
    }

    @Test
    fun `factory applies actual rate input gain and threshold without mutating base config`() {
        val base = DetectorConfig()
        val factory = DefaultDetectorSessionFactory(
            baseConfig = base,
            settingsProvider = {
                DetectorSessionSettings(inputGain = 2.5, noteThresholdDb = 9.5)
            }
        )

        val config = factory.configFor(44_100)
        val session = factory.create(44_100)

        assertEquals(44_100, config.sampleRate)
        assertEquals(2.5, config.inputGain, 0.0)
        assertEquals(9.5, config.noteThresholdDb, 0.0)
        assertEquals(44_100, session.sampleRate)
        assertEquals(1.0, base.inputGain, 0.0)
        assertEquals(12.0, base.noteThresholdDb, 0.0)
        assertEquals(48_000, base.sampleRate)
    }

    private fun event(
        decision: Decision,
        expected: List<Int>,
        detected: List<Int>
    ): DetectionEvent = DetectionEvent(
        decision = decision,
        expectedMidi = expected.first(),
        detectedMidi = detected.firstOrNull(),
        scores = emptyList(),
        onsetTimeMs = 10.0,
        decisionTimeMs = 20.0,
        latencyMs = 10.0,
        features = FrameFeatures(
            frameSize = 2_048,
            rmsDb = -30.0,
            noiseFloorDb = -70.0,
            onsetFlux = 1.0,
            expectedScoreDb = 20.0,
            bestScoreDb = 20.0,
            expectedCoverage = 1.0,
            bestCoverage = 1.0,
            expectedExplained = 1.0,
            bestExplained = 1.0,
            expectedRank = 20.0,
            bestRank = 20.0,
            tuningCents = 0.0,
            inharmonicityB = 0.0005,
            expectedMidis = expected
        ),
        expectedMidis = expected,
        detectedMidis = detected
    )

    private class FakeDetectorEngine(
        override val sampleRate: Int
    ) : DetectorEngineAdapter {
        var expectedNotes: IntArray = intArrayOf()
        var armedState = false
        var events: List<DetectionEvent> = emptyList()
        var resetCalls = 0
        var lastLength = -1
        var lastTimestampNanos = -1L

        override fun setExpected(midis: IntArray) {
            expectedNotes = midis
        }

        override fun setArmed(armed: Boolean) {
            armedState = armed
        }

        override fun process(
            samples: FloatArray,
            offset: Int,
            length: Int,
            tNanos: Long
        ): List<DetectionEvent> {
            lastLength = length
            lastTimestampNanos = tNanos
            return events
        }

        override fun reset() {
            resetCalls++
        }
    }
}
