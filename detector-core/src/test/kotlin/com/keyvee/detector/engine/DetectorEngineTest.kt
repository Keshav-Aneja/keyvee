package com.keyvee.detector.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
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

    @Test
    fun `C major triad rendered together is correct and detects every note`() {
        val engine = newEngine(intArrayOf(60, 64, 67))
        val audio = chord(1.5, 60, 64, 67)
        val events = replay(engine, audio, expectedChanges = emptyList())
        val correct = events.filter { it.decision == Decision.CORRECT }
        assertTrue(correct.isNotEmpty(), "expected a CORRECT triad event, got $events")
        val event = correct.first()
        assertEquals(listOf(60, 64, 67), event.expectedMidis)
        assertEquals(60, event.expectedMidi)
        assertTrue(
            event.detectedMidis.containsAll(listOf(60, 64, 67)),
            "triad should detect all notes, got ${event.detectedMidis}"
        )
        assertTrue(event.missingMidis.isEmpty(), "complete triad should have no missing notes")
    }

    @Test
    fun `expected triad with only C played is not correct and reports missing notes`() {
        val engine = newEngine(intArrayOf(60, 64, 67))
        val audio = chord(1.5, 60)
        val events = replay(engine, audio, expectedChanges = emptyList())
        assertTrue(events.none { it.decision == Decision.CORRECT }, "partial chord advanced: $events")
        val wrong = events.firstOrNull { it.decision == Decision.WRONG }
        if (wrong != null) {
            assertTrue(wrong.missingMidis.containsAll(listOf(64, 67)), "wrong missing: ${wrong.missingMidis}")
        }
    }

    @Test
    fun `setExpected normalizes order duplicates and clamping`() {
        val engine = DetectorEngine(DetectorConfig(sampleRate = sampleRate))
        engine.setExpected(intArrayOf(67, 60, 64, 60))
        assertEquals(listOf(60, 64, 67), engine.expectedMidis)
        assertEquals(60, engine.expectedMidi)

        engine.setExpected(intArrayOf(0, 200, 60))
        assertEquals(listOf(21, 60, 108), engine.expectedMidis)
        assertEquals(21, engine.expectedMidi)

        engine.setExpected(120)
        assertEquals(listOf(108), engine.expectedMidis)
        assertEquals(108, engine.expectedMidi)
    }

    @Test
    fun `setExpected rejects empty and oversized sets`() {
        val engine = DetectorEngine(DetectorConfig(sampleRate = sampleRate))
        assertFailsWith<IllegalArgumentException> { engine.setExpected(intArrayOf()) }
        assertFailsWith<IllegalArgumentException> {
            engine.setExpected(IntArray(13) { 40 + it })
        }
    }

    @Test
    fun `low chord uses the long 4096 sample frame`() {
        val engine = newEngine(intArrayOf(36, 40, 43))
        val audio = chord(1.5, 36, 40, 43)
        val events = replay(engine, audio, expectedChanges = emptyList())
        assertTrue(events.isNotEmpty(), "expected an event from the low chord")
        assertTrue(
            events.all { it.features.frameSize == engine.config.noteFrameLow },
            "low chord frames: ${events.map { it.features.frameSize }}"
        )
        assertEquals(4096, events.first().features.frameSize)
    }

    @Test
    fun `soft fallback accepts a masked inner note without an onset`() {
        // Raise the RMS-rise guard so the inner note is genuinely masked from the
        // onset path; the initial chord from silence still triggers normally.
        val engine = DetectorEngine(
            DetectorConfig(sampleRate = sampleRate, onsetMinRmsRiseDb = 6.0)
        )
        engine.setExpected(40)
        engine.setArmed(true)

        val audio = FloatArray((2.4 * sampleRate).toInt())
        addNote(audio, 0.3, 1_800, 40, gain = 0.25)
        addNote(audio, 0.3, 1_800, 67, gain = 0.25)
        addSoftNote(audio, 1.0, 600, 56, gain = 0.5)

        val events = replay(engine, audio, expectedChanges = listOf(1.0 to 56))
        val softCorrect = events.filter {
            it.expectedMidi == 56 &&
                it.decision == Decision.CORRECT &&
                it.features.onsetFlux == 0.0
        }
        assertTrue(
            softCorrect.isNotEmpty(),
            "masked inner note should be accepted by the soft path: $events"
        )
        assertEquals(1, softCorrect.size, "soft path must not emit duplicate accepts: $events")
    }

    @Test
    fun `soft fallback does not invent a note from sustained audio`() {
        val engine = DetectorEngine(DetectorConfig(sampleRate = sampleRate))
        engine.setExpected(40)
        engine.setArmed(true)

        val audio = FloatArray((2.4 * sampleRate).toInt())
        addNote(audio, 0.3, 1_800, 40, gain = 0.25)
        addNote(audio, 0.3, 1_800, 67, gain = 0.25)

        val events = replay(engine, audio, expectedChanges = listOf(1.0 to 57))
        assertTrue(
            events.none { it.expectedMidi == 57 && it.decision == Decision.CORRECT },
            "sustained chord must not satisfy an unrelated expected note: $events"
        )
    }

    @Test
    fun `partial chord evidence accepts a ringing tone rejected by the octave guard`() {
        val engine = DetectorEngine(DetectorConfig(sampleRate = sampleRate))
        engine.setExpected(intArrayOf(35, 47, 56))

        // Moonlight ~4.45 s: B2 is ringing and passes the basic chord gates
        // (coverage 0.586, explained 0.230), but it is one octave above B1, so
        // verification's alias guard rejects it. The decision is still WRONG,
        // but the cooldown must be classified as partial.
        val ringingScores = listOf(
            NoteScore(midi = 35, harmonicDb = 144.02, coverage = 0.238, explained = 0.185, rank = 0.0),
            NoteScore(midi = 47, harmonicDb = 145.98, coverage = 0.586, explained = 0.230, rank = 0.0),
            NoteScore(midi = 56, harmonicDb = 133.11, coverage = 0.248, explained = 0.012, rank = 0.0)
        )
        assertTrue(engine.hasPartialChordEvidence(ringingScores))

        val noExpectedEvidence = listOf(
            NoteScore(midi = 35, harmonicDb = 10.0, coverage = 0.20, explained = 0.10, rank = 0.0),
            NoteScore(midi = 47, harmonicDb = 10.0, coverage = 0.30, explained = 0.10, rank = 0.0),
            NoteScore(midi = 56, harmonicDb = 10.0, coverage = 0.20, explained = 0.02, rank = 0.0)
        )
        assertFalse(engine.hasPartialChordEvidence(noExpectedEvidence))
    }

    private fun newEngine(expectedMidi: Int): DetectorEngine {
        return newEngine(intArrayOf(expectedMidi))
    }

    private fun newEngine(expectedMidis: IntArray): DetectorEngine {
        val engine = DetectorEngine(DetectorConfig(sampleRate = sampleRate))
        engine.setExpected(expectedMidis)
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

    /** All notes start together at 300 ms, leaving a half second of tail. */
    private fun chord(durationSeconds: Double, vararg midis: Int): FloatArray {
        val startSeconds = 0.3
        val totalSeconds = startSeconds + durationSeconds + 0.5
        val out = FloatArray((totalSeconds * sampleRate).toInt())
        midis.forEach { midi ->
            // Keep the summed chord below the engine's input clamp.
            addNote(out, startSeconds, (durationSeconds * 1000.0).toInt(), midi, gain = 0.3)
        }
        return out
    }

    private fun addNote(
        out: FloatArray,
        startSeconds: Double,
        durationMs: Int,
        midi: Int,
        gain: Double = 1.0
    ) {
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
                val sample = gain * amplitude * attack * exp(-t / tau) * sin(2.0 * PI * frequency * t)
                out[start + i] += sample.toFloat()
            }
        }
    }

    private fun addSoftNote(
        out: FloatArray,
        startSeconds: Double,
        durationMs: Int,
        midi: Int,
        gain: Double = 1.0
    ) {
        val start = (startSeconds * sampleRate).toInt()
        val duration = (durationMs / 1000.0 * sampleRate).toInt().coerceAtMost(out.size - start)
        val f0 = 440.0 * 2.0.pow((midi - 69) / 12.0)
        val inharmonicity = 5e-4
        val attackSeconds = 0.12
        for (h in 1..20) {
            val frequency = h * f0 * sqrt(1.0 + inharmonicity * h * h)
            if (frequency > sampleRate * 0.45) continue
            val amplitude = 0.25 / h.toDouble().pow(0.8)
            val tau = 0.8 / (1.0 + 0.2 * h)
            for (i in 0 until duration) {
                val t = i.toDouble() / sampleRate
                val attack = if (t < attackSeconds) {
                    0.5 - 0.5 * cos(PI * t / attackSeconds)
                } else {
                    1.0
                }
                val sample = gain * amplitude * attack * exp(-t / tau) *
                    sin(2.0 * PI * frequency * t)
                out[start + i] += sample.toFloat()
            }
        }
    }
}
