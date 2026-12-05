package com.keyvee.detector.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DetectorEngineTest {
    private val sampleRate = 48_000

    @Test
    fun `silence never advances`() {
        val engine = newEngine(expectedMidi = 60)
        val events = replay(engine, FloatArray(sampleRate), expectedChanges = emptyList())
        assertTrue(events.none { it.decision == Decision.CORRECT || it.decision == Decision.WRONG })
    }

    @Test
    fun `clean C4 is accepted with low latency`() {
        val engine = newEngine(expectedMidi = 60)
        val audio = noteSequence(1.5 to 60)
        val events = replay(engine, audio, expectedChanges = emptyList())
        val correct = events.filter { it.decision == Decision.CORRECT }
        assertTrue(correct.isNotEmpty(), "expected a CORRECT event, got $events")
        assertEquals(60, correct.first().expectedMidi)
        assertEquals(60, correct.first().detectedMidi)
        assertTrue(correct.first().decisionTimeMs - 300.0 < 200.0, "latency too high: ${correct.first()}")
    }

    @Test
    fun `wrong semitone is never called correct`() {
        val engine = newEngine(expectedMidi = 60)
        val audio = noteSequence(1.5 to 61)
        val events = replay(engine, audio, expectedChanges = emptyList())
        assertTrue(events.none { it.decision == Decision.CORRECT })
        val wrong = events.firstOrNull { it.decision == Decision.WRONG }
        if (wrong != null) assertEquals(61, wrong.detectedMidi)
    }

    @Test
    fun `repeated same note requires and detects a new attack`() {
        val engine = newEngine(expectedMidi = 60)
        val audio = noteSequence(1.5 to 60, 1.2 to 60)
        val events = replay(engine, audio, expectedChanges = emptyList())
        val correct = events.filter { it.decision == Decision.CORRECT }
        assertTrue(correct.size >= 2, "expected two separate attacks, got $events")
    }

    @Test
    fun `expected note can change between attacks`() {
        val engine = newEngine(expectedMidi = 60)
        val audio = noteSequence(1.5 to 60, 1.2 to 64)
        val events = replay(
            engine,
            audio,
            expectedChanges = listOf(0.6 to 64)
        )
        val correct = events.filter { it.decision == Decision.CORRECT }
        assertTrue(correct.any { it.expectedMidi == 60 }, "first note should be accepted: $events")
        assertTrue(correct.any { it.expectedMidi == 64 }, "second note should be accepted: $events")
    }

    @Test
    fun `disarmed engine ignores audio`() {
        val engine = DetectorEngine(DetectorConfig())
        engine.setExpected(60)
        val audio = noteSequence(1.5 to 60)
        val events = replay(engine, audio, expectedChanges = emptyList())
        assertTrue(events.isEmpty())
    }

    private fun newEngine(expectedMidi: Int): DetectorEngine {
        val engine = DetectorEngine(DetectorConfig(sampleRate = sampleRate))
        engine.setExpected(expectedMidi)
        engine.setArmed(true)
        return engine
    }

    private fun replay(
        engine: DetectorEngine,
        audio: FloatArray,
        expectedChanges: List<Pair<Double, Int>>
    ): List<DetectionEvent> {
        val events = mutableListOf<DetectionEvent>()
        val block = 512
        var position = 0
        var nextChange = 0
        while (position < audio.size) {
            val timeSeconds = position.toDouble() / sampleRate
            while (nextChange < expectedChanges.size && timeSeconds >= expectedChanges[nextChange].first) {
                engine.setExpected(expectedChanges[nextChange].second)
                nextChange++
            }
            val length = minOf(block, audio.size - position)
            val chunk = FloatArray(length) { audio[position + it] }
            val tNanos = position.toLong() * 1_000_000_000L / sampleRate
            events += engine.process(chunk, 0, length, tNanos)
            position += length
        }
        return events
    }

    /**
     * Total length is derived from the last note plus one second of tail.
     * Notes start at 300 ms and each subsequent note 700 ms after the previous.
     */
    /** Each pair is (durationSeconds, midi); notes start at 300 ms then 700 ms after the previous start. */
    private fun noteSequence(vararg notes: Pair<Double, Int>): FloatArray {
        val starts = DoubleArray(notes.size)
        starts[0] = 0.3
        for (i in 1 until notes.size) starts[i] = maxOf(starts[i - 1] + 0.7, starts[i - 1] + notes[i - 1].first)
        val totalSeconds = starts.last() + notes.last().first + 0.5
        val out = FloatArray((totalSeconds * sampleRate).toInt())
        notes.forEachIndexed { index, (durationSeconds, midi) ->
            addNote(out, starts[index], (durationSeconds * 1000.0).toInt(), midi)
        }
        return out
    }

    private fun addNote(out: FloatArray, startSeconds: Double, durationMs: Int, midi: Int) {
        val start = (startSeconds * sampleRate).toInt()
        val duration = (durationMs / 1000.0 * sampleRate).toInt().coerceAtMost(out.size - start)
        val f0 = 440.0 * 2.0.pow((midi - 69) / 12.0)
        val inharmonicity = 5e-4
        for (h in 1..20) {
            val frequency = h * f0 * sqrt(1.0 + inharmonicity * h * h)
            if (frequency > sampleRate * 0.45) continue
            val amplitude = 0.25 / h.toDouble().pow(0.8)
            val tau = 0.8 / (1.0 + 0.2 * h)
            for (i in 0 until duration) {
                val t = i.toDouble() / sampleRate
                val attack = if (t < 0.005) 0.5 - 0.5 * cos(PI * t / 0.005) else 1.0
                val sample = amplitude * attack * exp(-t / tau) * sin(2.0 * PI * frequency * t)
                out[start + i] += sample.toFloat()
            }
        }
    }
}
