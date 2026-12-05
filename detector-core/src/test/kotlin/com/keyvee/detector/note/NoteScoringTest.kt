package com.keyvee.detector.note

import com.keyvee.detector.dsp.Db
import com.keyvee.detector.dsp.Fft
import com.keyvee.detector.dsp.Spectrum
import com.keyvee.detector.dsp.Window
import com.keyvee.detector.dsp.WindowType
import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectorConfig
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NoteScoringTest {
    private val config = DetectorConfig(sampleRate = SAMPLE_RATE)
    private val verifier = NoteVerifier(config)

    @Test
    fun `clean C3 C4 C5 notes rank expected first and pass gates`() {
        for (midi in intArrayOf(48, 60, 72)) {
            val analysis = analyzeNote(midi)
            val expected = analysis.score(midi)

            assertEquals(midi, analysis.bestMidi, "best MIDI for clean note $midi")
            assertTrue(
                expected.harmonicDb >= config.noteThresholdDb + 3.0,
                "MIDI $midi harmonic dB ${expected.harmonicDb}, scores ${analysis.prettyScores()}"
            )
            assertTrue(
                expected.coverage >= config.coverageMin + 0.1,
                "MIDI $midi coverage ${expected.coverage}, scores ${analysis.prettyScores()}"
            )
            assertTrue(
                expected.explained >= config.explainedMin + 0.1,
                "MIDI $midi explained ${expected.explained}, scores ${analysis.prettyScores()}"
            )
            assertEquals(
                Decision.CORRECT,
                verifier.verify(midi, analysis.scores, analysis.bestMidi).decision,
                "clean MIDI $midi should be accepted"
            )
        }
    }

    @Test
    fun `octave pair ranks the played note above its octave`() {
        val c3Analysis = analyzeNote(48)
        assertEquals(48, c3Analysis.bestMidi, c3Analysis.prettyScores())
        assertTrue(
            c3Analysis.score(48).rank > c3Analysis.score(60).rank,
            "C3 should beat C4 on C3 audio: ${c3Analysis.prettyScores()}"
        )

        val c4Analysis = analyzeNote(60)
        assertEquals(60, c4Analysis.bestMidi, c4Analysis.prettyScores())
        assertTrue(
            c4Analysis.score(60).rank > c4Analysis.score(48).rank,
            "C4 should beat C3 on C4 audio: ${c4Analysis.prettyScores()}"
        )
    }

    @Test
    fun `fifth and semitone alternatives rank below the played note`() {
        val c4Analysis = analyzeNote(60)
        assertEquals(60, c4Analysis.bestMidi, c4Analysis.prettyScores())
        assertTrue(
            c4Analysis.score(60).rank > c4Analysis.score(67).rank,
            "C4 should beat G4: ${c4Analysis.prettyScores()}"
        )
        assertTrue(
            c4Analysis.score(60).rank > c4Analysis.score(61).rank,
            "C4 should beat C#4: ${c4Analysis.prettyScores()}"
        )

        val g4Analysis = analyzeNote(67)
        assertEquals(67, g4Analysis.bestMidi, g4Analysis.prettyScores())
        assertTrue(
            g4Analysis.score(67).rank > g4Analysis.score(60).rank,
            "G4 should beat C4 on G4 audio: ${g4Analysis.prettyScores()}"
        )

        val cSharp4Analysis = analyzeNote(61)
        assertEquals(61, cSharp4Analysis.bestMidi, cSharp4Analysis.prettyScores())
        assertTrue(
            cSharp4Analysis.score(61).rank > cSharp4Analysis.score(60).rank,
            "C#4 should beat C4 on C#4 audio: ${cSharp4Analysis.prettyScores()}"
        )
    }

    @Test
    fun `missing fundamental C4 is still detected`() {
        val analysis = analyzeNote(60, missingFundamental = true)
        val expected = analysis.score(60)

        assertEquals(60, analysis.bestMidi, analysis.prettyScores())
        assertTrue(
            expected.harmonicDb >= config.noteThresholdDb,
            "missing-fundamental harmonic dB ${expected.harmonicDb}"
        )
        assertTrue(
            expected.coverage >= config.coverageMin,
            "missing-fundamental coverage ${expected.coverage}"
        )
        assertTrue(
            expected.explained >= config.explainedMin,
            "missing-fundamental explained ${expected.explained}"
        )
        assertEquals(
            Decision.CORRECT,
            verifier.verify(60, analysis.scores, analysis.bestMidi).decision
        )
    }

    @Test
    fun `noise-only window produces NONE`() {
        val frameSize = config.noteFrameSize(60)
        val noise = noiseAudio(seconds = 1.0, amplitude = 0.01, seed = 991)
        val tracker = primedTracker(frameSize, noise)
        val offset = 20_000
        val analysis = CandidateScorer(config).analyze(
            note = noise,
            noteOffset = offset,
            noteLength = frameSize,
            reference = FloatArray(frameSize),
            referenceOffset = 0,
            expectedMidi = 60,
            noiseTracker = tracker,
            rmsDb = windowRmsDb(noise, offset, frameSize),
            onsetFlux = 0.2,
            freezeNoise = true
        )

        val verification = verifier.verify(60, analysis.scores, analysis.bestMidi)
        assertEquals(
            Decision.NONE,
            verification.decision,
            "noise must not advance: ${analysis.prettyScores()}"
        )
        assertEquals(null, verification.detectedMidi)
    }

    @Test
    fun `non-zero reference primes a fresh noise tracker before the note`() {
        val frameSize = config.noteFrameSize(60)
        val reference = noiseAudio(seconds = 1.0, amplitude = 0.01, seed = 992)
            .copyOfRange(4_000, 4_000 + frameSize)
        val note = pianoNote(60, missingFundamental = false, seed = 8_000L)
        val tracker = NoiseFloorTracker(config, frameSize)

        val analysis = CandidateScorer(config).analyze(
            note = note,
            noteOffset = 0,
            noteLength = frameSize,
            reference = reference,
            referenceOffset = 0,
            expectedMidi = 60,
            noiseTracker = tracker,
            rmsDb = windowRmsDb(note, 0, frameSize),
            onsetFlux = 0.5,
            freezeNoise = true
        )

        val referenceMeanPower = windowPower(reference, 0, frameSize).average()
        val noteMeanPower = windowPower(note, 0, frameSize).average()
        assertEquals(referenceMeanPower, tracker.floor.average(), 1e-12)
        assertTrue(
            tracker.floor.average() < noteMeanPower * 0.1,
            "tracker initialized from the note instead of the reference"
        )
        assertEquals(
            10.0 * kotlin.math.log10(referenceMeanPower + Db.EPS),
            analysis.features.noiseFloorDb,
            1e-9
        )
    }

    @Test
    fun `verifier requires expected evidence and a wrong-note margin`() {
        val nearTie = listOf(
            score(midi = 60, rank = 30.0),
            score(midi = 61, rank = 32.0)
        )
        assertEquals(
            Decision.NONE,
            verifier.verify(expectedMidi = 60, scores = nearTie, bestMidi = 61).decision,
            "a different note inside marginDb must not be WRONG"
        )

        val expectedWins = listOf(
            score(midi = 60, rank = 30.0),
            score(midi = 61, rank = 28.0)
        )
        val correct = verifier.verify(expectedMidi = 60, scores = expectedWins, bestMidi = 60)
        assertEquals(Decision.CORRECT, correct.decision)
        assertEquals(60, correct.detectedMidi)

        val otherWins = listOf(
            score(midi = 60, rank = 30.0),
            score(midi = 61, rank = 35.0)
        )
        val wrong = verifier.verify(expectedMidi = 60, scores = otherWins, bestMidi = 61)
        assertEquals(Decision.WRONG, wrong.decision)
        assertEquals(61, wrong.detectedMidi)
    }

    @Test
    fun `overwhelming expected evidence wins only a near tie`() {
        val strongExpected = score(
            midi = 60,
            harmonicDb = config.noteThresholdDb + 10.0,
            coverage = 0.95,
            explained = 0.95,
            rank = 30.0
        )
        val octaveBelow = score(
            midi = 48,
            harmonicDb = config.noteThresholdDb + 9.0,
            coverage = 0.85,
            explained = 0.95,
            rank = 32.0
        )

        val nearTie = verifier.verify(60, listOf(strongExpected, octaveBelow), bestMidi = 48)
        assertEquals(Decision.CORRECT, nearTie.decision)
        assertEquals(60, nearTie.detectedMidi)

        val clearOther = octaveBelow.copy(rank = 40.0)
        val clear = verifier.verify(60, listOf(strongExpected, clearOther), bestMidi = 48)
        assertEquals(Decision.WRONG, clear.decision)
        assertEquals(48, clear.detectedMidi)

        val weakCoverage = strongExpected.copy(coverage = 0.60)
        val weak = verifier.verify(60, listOf(weakCoverage, octaveBelow), bestMidi = 48)
        assertEquals(Decision.NONE, weak.decision)
    }

    private fun analyzeNote(midi: Int, missingFundamental: Boolean = false): FrameAnalysis {
        val frameSize = config.noteFrameSize(midi)
        val noise = noiseAudio(seconds = 1.0, amplitude = 0.01, seed = 1_000L + midi)
        val tracker = primedTracker(frameSize, noise)
        val note = pianoNote(midi, missingFundamental, seed = 7_000L + midi)

        return CandidateScorer(config).analyze(
            note = note,
            noteOffset = 0,
            noteLength = frameSize,
            reference = FloatArray(frameSize),
            referenceOffset = 0,
            expectedMidi = midi,
            noiseTracker = tracker,
            rmsDb = windowRmsDb(note, 0, frameSize),
            onsetFlux = 0.5,
            freezeNoise = true
        )
    }

    private fun pianoNote(midi: Int, missingFundamental: Boolean, seed: Long): FloatArray {
        val random = Random(seed)
        val length = SAMPLE_RATE
        val output = FloatArray(length)
        val f0 = Db.midiToHz(midi, config.tuningCents)
        val phases = DoubleArray(13) { random.nextDouble() * 2.0 * PI }
        val firstHarmonic = if (missingFundamental) 2 else 1

        for (harmonic in firstHarmonic..12) {
            val frequency = harmonic * f0 *
                sqrt(1.0 + config.inharmonicityB * harmonic * harmonic)
            if (frequency > 0.45 * SAMPLE_RATE) continue

            val amplitude = 1.0 / harmonic.toDouble().pow(0.8)
            val decayPerSecond = 1.2 + 0.18 * harmonic
            for (index in 0 until length) {
                val time = index.toDouble() / SAMPLE_RATE
                val attack = if (time < 0.005) {
                    0.5 - 0.5 * cos(PI * time / 0.005)
                } else {
                    1.0
                }
                val envelope = attack * exp(-decayPerSecond * time)
                output[index] += (
                    amplitude * envelope *
                        sin(2.0 * PI * frequency * time + phases[harmonic])
                    ).toFloat()
            }
        }

        var peak = 0.0
        for (sample in output) peak = maxOf(peak, kotlin.math.abs(sample.toDouble()))
        if (peak > 0.0) {
            val scale = (0.5 / peak).toFloat()
            for (index in output.indices) output[index] *= scale
        }
        return output
    }

    private fun noiseAudio(seconds: Double, amplitude: Double, seed: Long): FloatArray {
        val random = Random(seed)
        return FloatArray((seconds * SAMPLE_RATE).toInt()) {
            ((random.nextDouble() * 2.0 - 1.0) * amplitude).toFloat()
        }
    }

    private fun primedTracker(frameSize: Int, noise: FloatArray): NoiseFloorTracker {
        val tracker = NoiseFloorTracker(config, frameSize)
        val fft = Fft(frameSize)
        val window = Window.create(WindowType.HANN, frameSize)
        val real = DoubleArray(frameSize)
        val imag = DoubleArray(frameSize)
        val power = DoubleArray(frameSize / 2 + 1)
        val hop = frameSize / 2

        repeat(8) { frame ->
            val offset = frame * hop
            imag.fill(0.0)
            Window.apply(noise, offset, frameSize, window, real)
            fft.forward(real, imag)
            Spectrum.power(real, imag, power)
            tracker.update(power, windowRmsDb(noise, offset, frameSize), frozen = false)
        }
        return tracker
    }

    private fun windowRmsDb(samples: FloatArray, offset: Int, length: Int): Double {
        var sum = 0.0
        for (index in offset until offset + length) {
            val sample = samples[index].toDouble()
            sum += sample * sample
        }
        return Db.powerToDb(sum / length)
    }

    private fun windowPower(samples: FloatArray, offset: Int, frameSize: Int): DoubleArray {
        val fft = Fft(frameSize)
        val window = Window.create(WindowType.HANN, frameSize)
        val real = DoubleArray(frameSize)
        val imag = DoubleArray(frameSize)
        val power = DoubleArray(frameSize / 2 + 1)
        Window.apply(samples, offset, frameSize, window, real)
        fft.forward(real, imag)
        Spectrum.power(real, imag, power)
        return power
    }

    private fun score(
        midi: Int,
        harmonicDb: Double = 20.0,
        coverage: Double = 0.8,
        explained: Double = 0.8,
        rank: Double
    ) = com.keyvee.detector.engine.NoteScore(
        midi = midi,
        harmonicDb = harmonicDb,
        coverage = coverage,
        explained = explained,
        rank = rank
    )

    private fun FrameAnalysis.score(midi: Int) = scores.first { it.midi == midi }

    private fun FrameAnalysis.prettyScores(): String = scores.joinToString(
        prefix = "[",
        postfix = "]"
    ) { score ->
        "MIDI ${score.midi}: S=${"%.2f".format(score.harmonicDb)} " +
            "cov=${"%.3f".format(score.coverage)} " +
            "exp=${"%.3f".format(score.explained)} " +
            "rank=${"%.2f".format(score.rank)}"
    }

    private companion object {
        const val SAMPLE_RATE = 48_000
    }
}
