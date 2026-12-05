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
    fun `simultaneous C major triad passes all expected notes and verifies CORRECT`() {
        val expectedMidis = intArrayOf(60, 64, 67)
        val analysis = analyzeChord(expectedMidis)

        assertEquals(listOf(60, 64, 67), analysis.expectedMidis)
        assertEquals(listOf(60, 64, 67), analysis.features.expectedMidis)
        for (midi in expectedMidis) {
            val score = analysis.score(midi)
            assertTrue(
                score.harmonicDb >= config.noteThresholdDb,
                "MIDI $midi harmonic dB ${score.harmonicDb}, scores ${analysis.prettyScores()}"
            )
            assertTrue(
                score.coverage >= config.coverageMin,
                "MIDI $midi coverage ${score.coverage}, scores ${analysis.prettyScores()}"
            )
            assertTrue(
                score.explained >= config.chordExplainedMin(expectedMidis.size),
                "MIDI $midi explained ${score.explained}, scores ${analysis.prettyScores()}"
            )
        }

        val verification = verifier.verify(expectedMidis, analysis.scores, analysis.bestMidi)
        assertEquals(
            Decision.CORRECT,
            verification.decision,
            "complete triad: ${analysis.prettyScores()}"
        )
        assertTrue(verification.detectedMidis.containsAll(expectedMidis.toList()))
        assertEquals(emptyList<Int>(), verification.missingMidis)
    }

    @Test
    fun `partial C major triad reports the missing G`() {
        val expectedMidis = intArrayOf(60, 64, 67)
        val analysis = analyzeChord(expectedMidis, playedMidis = intArrayOf(60, 64))

        val verification = verifier.verify(expectedMidis, analysis.scores, analysis.bestMidi)
        assertEquals(
            Decision.WRONG,
            verification.decision,
            "partial triad: ${analysis.prettyScores()}"
        )
        assertEquals(listOf(67), verification.missingMidis)
        assertTrue(verification.detectedMidis.contains(60))
        assertTrue(verification.detectedMidis.contains(64))
    }

    @Test
    fun `complete triad with an extra note stays CORRECT and reports the extra`() {
        val expectedMidis = intArrayOf(60, 64, 67)
        val analysis = analyzeChord(
            expectedMidis,
            playedMidis = intArrayOf(60, 64, 67, 48)
        )

        val verification = verifier.verify(expectedMidis, analysis.scores, analysis.bestMidi)
        assertEquals(
            Decision.CORRECT,
            verification.decision,
            "triad with extra: ${analysis.prettyScores()}"
        )
        assertEquals(emptyList<Int>(), verification.missingMidis)
        assertTrue(verification.detectedMidis.containsAll(expectedMidis.toList()))
        assertTrue(
            verification.extraMidis.contains(48),
            "extra should report C3: detected ${verification.detectedMidis}"
        )
    }

    @Test
    fun `chord normalization uses lowest frame and a sorted candidate union`() {
        val expectedMidis = intArrayOf(72, 45, 45)
        val analysis = analyzeChord(expectedMidis, playedMidis = intArrayOf(60))

        assertEquals(listOf(45, 72), analysis.expectedMidis)
        assertEquals(listOf(45, 72), analysis.features.expectedMidis)
        assertEquals(config.noteFrameSize(45), analysis.features.frameSize)

        val radius = config.candidateRadius
        val expectedCandidates = listOf(45, 72)
            .flatMap { midi -> (midi - radius..midi + radius).toList() }
            .filter { midi -> midi in config.minMidi..config.maxMidi }
            .distinct()
            .sorted()
        assertEquals(expectedCandidates, analysis.scores.map { it.midi })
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

        val clearOther = octaveBelow.copy(midi = 55, rank = 40.0)
        val clear = verifier.verify(60, listOf(strongExpected, clearOther), bestMidi = 55)
        assertEquals(Decision.WRONG, clear.decision)
        assertEquals(55, clear.detectedMidi)

        val weakCoverage = strongExpected.copy(coverage = 0.86)
        val weak = verifier.verify(60, listOf(weakCoverage, octaveBelow), bestMidi = 48)
        assertEquals(Decision.NONE, weak.decision)
    }

    @Test
    fun `E2-only B4 harmonic alias is rejected`() {
        val analysis = analyzeChord(intArrayOf(40, 71), playedMidis = intArrayOf(40))
        val b4 = requireNotNull(analysis.scoreFor(71))
        assertTrue(
            b4.coverage < config.strongExpectedCoverageMin,
            "bass-only B4 alias must not look present: $b4"
        )
        val verification = verifier.verify(intArrayOf(40, 71), analysis.scores, analysis.bestMidi)
        assertTrue(verification.decision != Decision.CORRECT)
        assertTrue(71 in verification.missingMidis)
    }

    @Test
    fun `high-coverage upper chord tone is present despite low explained share`() {
        val bass = score(
            midi = 40,
            harmonicDb = 30.0,
            coverage = 0.95,
            explained = 0.90,
            rank = 40.0
        )
        val b4 = score(
            midi = 71,
            harmonicDb = config.noteThresholdDb + 8.0,
            coverage = 0.92,
            explained = 0.06,
            rank = 20.0
        )
        val present = verifier.verify(intArrayOf(40, 71), listOf(bass, b4), bestMidi = 40)
        assertEquals(Decision.CORRECT, present.decision)
        assertEquals(listOf(40, 71), present.detectedMidis)

        val alias = b4.copy(coverage = 0.55)
        val absent = verifier.verify(intArrayOf(40, 71), listOf(bass, alias), bestMidi = 40)
        assertEquals(Decision.WRONG, absent.decision)
        assertEquals(listOf(71), absent.missingMidis)
    }

    @Test
    fun `polyphonic tone prior accepts a real inner chord tone above the non-high floor`() {
        val fSharp2 = score(
            midi = 42,
            harmonicDb = 30.0,
            coverage = 0.95,
            explained = 0.80,
            rank = 40.0
        )
        val a3 = score(
            midi = 57,
            harmonicDb = config.noteThresholdDb + 8.0,
            coverage = 0.885,
            explained = 0.042,
            rank = 20.0
        )
        val present = verifier.verify(intArrayOf(42, 57), listOf(fSharp2, a3), bestMidi = 42)
        assertEquals(Decision.CORRECT, present.decision)
        assertEquals(listOf(42, 57), present.detectedMidis)

        val alias = a3.copy(coverage = 0.55)
        val absent = verifier.verify(intArrayOf(42, 57), listOf(fSharp2, alias), bestMidi = 42)
        assertEquals(Decision.WRONG, absent.decision)
        assertEquals(listOf(57), absent.missingMidis)
    }

    @Test
    fun `octave dyad with only the lower note played is not CORRECT`() {
        val analysis = analyzeChord(intArrayOf(48, 60), playedMidis = intArrayOf(48))
        val verification = verifier.verify(intArrayOf(48, 60), analysis.scores, analysis.bestMidi)
        assertTrue(
            verification.decision != Decision.CORRECT,
            "C4 must not be inferred from C3 alone: ${analysis.prettyScores()}"
        )
    }

    @Test
    fun `complete octave dyads are accepted across registers`() {
        for (pair in listOf(
            intArrayOf(48, 60),
            intArrayOf(48, 72),
            intArrayOf(48, 84),
            intArrayOf(60, 72),
            intArrayOf(60, 84),
            intArrayOf(47, 71)
        )) {
            val analysis = analyzeChord(pair)
            assertEquals(
                Decision.CORRECT,
                verifier.verify(pair, analysis.scores, analysis.bestMidi).decision,
                "played octave pair ${pair.toList()}: ${analysis.prettyScores()}"
            )
        }
    }

    @Test
    fun `bass-only octave aliases are rejected for every octave distance`() {
        for (pair in listOf(
            intArrayOf(48, 60),
            intArrayOf(48, 72),
            intArrayOf(48, 84),
            intArrayOf(60, 72),
            intArrayOf(60, 84),
            intArrayOf(47, 71)
        )) {
            val analysis = analyzeChord(pair, playedMidis = intArrayOf(pair[0]))
            val verification = verifier.verify(pair, analysis.scores, analysis.bestMidi)
            assertTrue(
                verification.decision != Decision.CORRECT,
                "bass-only octave alias ${pair.toList()}: ${analysis.prettyScores()}"
            )
        }
    }

    @Test
    fun `one-octave upper tone requires full series coverage`() {
        val lower = score(
            midi = 60,
            harmonicDb = 30.0,
            coverage = 0.95,
            explained = 0.90,
            rank = 40.0
        )
        val upperAlias = score(
            midi = 72,
            harmonicDb = config.noteThresholdDb + 8.0,
            coverage = 0.739,
            explained = 0.06,
            rank = 20.0,
            earlyCoverage = 1.0
        )
        val alias = verifier.verify(
            intArrayOf(60, 72),
            listOf(lower, upperAlias),
            bestMidi = 60
        )
        assertEquals(Decision.WRONG, alias.decision)
        assertEquals(listOf(72), alias.missingMidis)

        val upper = upperAlias.copy(coverage = 0.90)
        val present = verifier.verify(
            intArrayOf(60, 72),
            listOf(lower, upper),
            bestMidi = 60
        )
        assertEquals(Decision.CORRECT, present.decision)
    }

    @Test
    fun `two-or-more-octave upper tone requires early harmonics`() {
        val lower = score(
            midi = 48,
            harmonicDb = 30.0,
            coverage = 0.95,
            explained = 0.90,
            rank = 40.0
        )
        val upperAlias = score(
            midi = 84,
            harmonicDb = config.noteThresholdDb + 8.0,
            coverage = 0.229,
            explained = 0.06,
            rank = 20.0,
            earlyCoverage = 0.747
        )
        val alias = verifier.verify(
            intArrayOf(48, 84),
            listOf(lower, upperAlias),
            bestMidi = 48
        )
        assertEquals(Decision.WRONG, alias.decision)
        assertEquals(listOf(84), alias.missingMidis)

        val upper = upperAlias.copy(
            coverage = 0.523,
            earlyCoverage = 1.0
        )
        val present = verifier.verify(
            intArrayOf(48, 84),
            listOf(lower, upper),
            bestMidi = 48
        )
        assertEquals(Decision.CORRECT, present.decision)
    }

    @Test
    fun `high melody over lower bass can be present but a weak alias cannot`() {
        val melody = score(
            midi = 71,
            harmonicDb = config.noteThresholdDb + 8.0,
            coverage = 0.92,
            explained = 0.06,
            rank = 20.0
        )
        val bass = score(
            midi = 40,
            harmonicDb = 30.0,
            coverage = 0.95,
            explained = 0.90,
            rank = 50.0
        )
        val present = verifier.verify(71, listOf(melody, bass), bestMidi = 40)
        assertEquals(Decision.CORRECT, present.decision)
        assertEquals(71, present.detectedMidi)

        val alias = melody.copy(coverage = 0.85)
        val absent = verifier.verify(71, listOf(alias, bass), bestMidi = 40)
        assertTrue(absent.decision != Decision.CORRECT)
    }

    @Test
    fun `two-octave bass alias does not satisfy the melody prior`() {
        val melody = score(
            midi = 71,
            harmonicDb = config.noteThresholdDb + 8.0,
            coverage = 0.92,
            explained = 0.06,
            rank = 20.0
        )
        val bass = score(
            midi = 47,
            harmonicDb = 30.0,
            coverage = 0.95,
            explained = 0.90,
            rank = 50.0
        )
        val verification = verifier.verify(71, listOf(melody, bass), bestMidi = 47)
        assertTrue(verification.decision != Decision.CORRECT)

        val strongMelody = melody.copy(explained = 0.55)
        val accepted = verifier.verify(71, listOf(strongMelody, bass), bestMidi = 47)
        assertEquals(Decision.CORRECT, accepted.decision)
    }

    @Test
    fun `accompaniment probes let a high melody be found over bass`() {
        val present = analyzeChord(intArrayOf(71), playedMidis = intArrayOf(40, 71))
        val presentScore = requireNotNull(present.scoreFor(71))
        assertTrue(
            presentScore.coverage >= config.strongExpectedCoverageMin,
            "high melody coverage too low: $presentScore"
        )
        assertEquals(
            Decision.CORRECT,
            verifier.verify(71, present.scores, present.bestMidi).decision,
            "high melody over bass should be accepted: ${present.prettyScores()}"
        )

        val bassOnly = analyzeChord(intArrayOf(71), playedMidis = intArrayOf(40))
        assertTrue(
            verifier.verify(71, bassOnly.scores, bassOnly.bestMidi).decision != Decision.CORRECT,
            "bass-only alias must not satisfy the melody prior: ${bassOnly.prettyScores()}"
        )
    }

    @Test
    fun `polyphonic verifier accepts a complete chord and reports passing extras`() {
        val scores = listOf(
            score(midi = 60, rank = 30.0),
            score(midi = 64, rank = 29.0),
            score(midi = 67, rank = 28.0),
            score(midi = 74, rank = 27.0)
        )

        val result = verifier.verify(
            expectedMidis = intArrayOf(67, 60, 64),
            scores = scores,
            bestMidi = 60
        )

        assertEquals(Decision.CORRECT, result.decision)
        assertEquals(listOf(60, 64, 67, 74), result.detectedMidis)
        assertEquals(emptyList<Int>(), result.missingMidis)
        assertEquals(listOf(74), result.extraMidis)
    }

    @Test
    fun `polyphonic verifier reports a missing chord tone as WRONG`() {
        val scores = listOf(
            score(midi = 60, rank = 30.0),
            score(midi = 64, rank = 29.0),
            score(midi = 67, coverage = 0.50, explained = 0.10, rank = 28.0)
        )

        val result = verifier.verify(
            expectedMidis = intArrayOf(60, 64, 67),
            scores = scores,
            bestMidi = 67
        )

        assertEquals(Decision.WRONG, result.decision)
        assertEquals(listOf(60, 64), result.detectedMidis)
        assertEquals(listOf(67), result.missingMidis)
        assertEquals(emptyList<Int>(), result.extraMidis)
    }

    @Test
    fun `polyphonic verifier returns NONE when no candidate passes`() {
        val scores = listOf(
            score(midi = 60, harmonicDb = 5.0, rank = 5.0),
            score(midi = 64, harmonicDb = 5.0, rank = 4.0),
            score(midi = 67, harmonicDb = 5.0, rank = 3.0)
        )

        val result = verifier.verify(
            expectedMidis = intArrayOf(60, 64, 67),
            scores = scores,
            bestMidi = 60
        )

        assertEquals(Decision.NONE, result.decision)
        assertEquals(emptyList<Int>(), result.detectedMidis)
        assertEquals(listOf(60, 64, 67), result.missingMidis)
        assertEquals(emptyList<Int>(), result.extraMidis)
    }

    @Test
    fun `soft verifier accepts a strongly present masked inner note`() {
        val scores = listOf(
            score(midi = 40, harmonicDb = 30.0, coverage = 0.95, explained = 0.90, rank = 50.0),
            score(midi = 56, harmonicDb = 30.0, coverage = 0.885, explained = 0.82, rank = 20.0),
            score(midi = 67, harmonicDb = 30.0, coverage = 0.95, explained = 0.90, rank = 40.0)
        )
        val result = verifier.verifySoft(intArrayOf(56), scores)
        assertEquals(Decision.CORRECT, result.decision)
        assertEquals(listOf(56), result.detectedMidis)
    }

    @Test
    fun `soft verifier rejects weak evidence and never returns WRONG`() {
        val lowCoverage = score(
            midi = 56,
            harmonicDb = 30.0,
            coverage = 0.79,
            explained = 0.82,
            rank = 20.0
        )
        assertEquals(
            Decision.NONE,
            verifier.verifySoft(intArrayOf(56), listOf(lowCoverage)).decision
        )

        val lowExplained = score(
            midi = 56,
            harmonicDb = 30.0,
            coverage = 0.90,
            explained = 0.39,
            rank = 20.0
        )
        assertEquals(
            Decision.NONE,
            verifier.verifySoft(intArrayOf(56), listOf(lowExplained)).decision
        )

        val wrongNote = score(
            midi = 49,
            harmonicDb = 30.0,
            coverage = 0.95,
            explained = 0.90,
            rank = 50.0
        )
        val noExpectedEvidence = verifier.verifySoft(
            intArrayOf(56),
            listOf(wrongNote, lowCoverage)
        )
        assertEquals(Decision.NONE, noExpectedEvidence.decision)
        assertEquals(emptyList<Int>(), noExpectedEvidence.detectedMidis)
    }

    @Test
    fun `soft verifier is intentionally single-note only`() {
        val scores = listOf(
            score(midi = 56, harmonicDb = 30.0, coverage = 0.95, explained = 0.90, rank = 30.0),
            score(midi = 60, harmonicDb = 30.0, coverage = 0.95, explained = 0.90, rank = 29.0)
        )
        assertEquals(
            Decision.NONE,
            verifier.verifySoft(intArrayOf(56, 60), scores).decision
        )
    }

    @Test
    fun `polyphonic explained threshold scales with chord size`() {
        val splitEnergy = listOf(
            score(midi = 60, explained = 0.20, rank = 30.0),
            score(midi = 64, explained = 0.20, rank = 29.0),
            score(midi = 67, explained = 0.20, rank = 28.0)
        )

        val monophonic = verifier.verify(
            expectedMidi = 60,
            scores = splitEnergy,
            bestMidi = 60
        )
        assertEquals(
            Decision.NONE,
            monophonic.decision,
            "0.20 explained is below the monophonic threshold"
        )

        val chord = verifier.verify(
            expectedMidis = intArrayOf(60, 64, 67),
            scores = splitEnergy,
            bestMidi = 60
        )
        assertEquals(Decision.CORRECT, chord.decision)
        assertEquals(listOf(60, 64, 67), chord.detectedMidis)
    }

    @Test
    fun `single expected array keeps the monophonic near tie rule`() {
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

        val result = verifier.verify(
            expectedMidis = intArrayOf(60),
            scores = listOf(strongExpected, octaveBelow),
            bestMidi = 48
        )

        assertEquals(Decision.CORRECT, result.decision)
        assertEquals(listOf(60), result.detectedMidis)
        assertEquals(emptyList<Int>(), result.missingMidis)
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

    private fun analyzeChord(
        expectedMidis: IntArray,
        playedMidis: IntArray = expectedMidis,
        missingFundamental: Boolean = false
    ): FrameAnalysis {
        val lowestMidi = expectedMidis.min()
        val frameSize = config.noteFrameSize(lowestMidi)
        val noise = noiseAudio(seconds = 1.0, amplitude = 0.01, seed = 2_000L + lowestMidi)
        val tracker = primedTracker(frameSize, noise)
        val note = pianoChord(
            midis = playedMidis,
            missingFundamental = missingFundamental,
            seed = 9_000L + lowestMidi
        )

        return CandidateScorer(config).analyze(
            note = note,
            noteOffset = 0,
            noteLength = frameSize,
            reference = FloatArray(frameSize),
            referenceOffset = 0,
            expectedMidis = expectedMidis,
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

    private fun pianoChord(
        midis: IntArray,
        missingFundamental: Boolean,
        seed: Long
    ): FloatArray {
        val output = FloatArray(SAMPLE_RATE)
        for ((index, midi) in midis.withIndex()) {
            val note = pianoNote(
                midi = midi,
                missingFundamental = missingFundamental,
                seed = seed + 131L * index + midi
            )
            for (sample in output.indices) {
                output[sample] += note[sample]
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
        rank: Double,
        earlyCoverage: Double = 0.0
    ) = com.keyvee.detector.engine.NoteScore(
        midi = midi,
        harmonicDb = harmonicDb,
        coverage = coverage,
        explained = explained,
        rank = rank,
        earlyCoverage = earlyCoverage
    )

    private fun FrameAnalysis.score(midi: Int) = scores.first { it.midi == midi }

    private fun FrameAnalysis.prettyScores(): String = scores.joinToString(
        prefix = "[",
        postfix = "]"
    ) { score ->
        "MIDI ${score.midi}: S=${"%.2f".format(score.harmonicDb)} " +
            "cov=${"%.3f".format(score.coverage)} " +
            "exp=${"%.3f".format(score.explained)} " +
            "early=${"%.3f".format(score.earlyCoverage)} " +
            "rank=${"%.2f".format(score.rank)}"
    }

    private companion object {
        const val SAMPLE_RATE = 48_000
    }
}
