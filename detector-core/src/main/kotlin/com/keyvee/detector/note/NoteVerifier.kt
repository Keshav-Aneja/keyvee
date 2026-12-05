package com.keyvee.detector.note

import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectorConfig
import com.keyvee.detector.engine.NoteScore
import kotlin.math.abs

class NoteVerifier(private val config: DetectorConfig) {
    /**
     * CORRECT only when the expected note wins and passes every gate.
     * WRONG only when another note beats expected by marginDb and passes every gate.
     * Everything else is NONE (ambiguity never advances the chart).
     */
    fun verify(expectedMidi: Int, scores: List<NoteScore>, bestMidi: Int): Verification {
        val expected = scores.firstOrNull { it.midi == expectedMidi }
            ?: return Verification(Decision.NONE, null)
        val best = scores.firstOrNull { it.midi == bestMidi }
            ?: return Verification(Decision.NONE, null)

        if (best.midi == expectedMidi) {
            val correct = expected.harmonicDb >= config.noteThresholdDb &&
                expected.coverage >= config.coverageMin &&
                expected.explained >= config.explainedMin
            return if (correct) {
                Verification(Decision.CORRECT, expectedMidi)
            } else {
                Verification(Decision.NONE, null)
            }
        }

        // Expected-note prior, allowed only for overwhelming evidence. This is the
        // plan's documented fallback for near-ties: when the expected note covers
        // essentially every harmonic and explains essentially all peak energy, a
        // slightly higher-ranked octave/shared-harmonic candidate should not turn a
        // correct attempt into NONE. The coverage/explained pair is what rejects a
        // true octave error: an octave-down candidate has high explained but missing
        // odd harmonics; an octave-up candidate has high coverage but unexplained
        // lower-series energy.
        val expectedStrong = expected.harmonicDb >=
            config.noteThresholdDb + config.strongExpectedBonusDb &&
            expected.coverage >= config.strongExpectedCoverageMin &&
            expected.explained >= config.strongExpectedExplainedMin
        val nearTie = best.rank - expected.rank <= config.marginDb
        if (expectedStrong && nearTie) {
            return Verification(Decision.CORRECT, expectedMidi)
        }

        // Melody-over-accompaniment prior. A high expected note can be present
        // while a lower bass note owns the global best rank. Require strong
        // coverage and harmonic SNR; a bass-only harmonic alias has far lower
        // coverage (E2-only B4: ~0.23 vs ~0.92 when B4 is actually sounding).
        // Require at least an octave+fifth of separation. Octave-related bass
        // (A4 over A2) is a real melody-over-accompaniment case, but it is also
        // the easiest alias shape, so it needs a stronger explained share
        // (C4-on-C3 ~0.28; real A4-over-A2 ~0.53).
        val interval = expectedMidi - best.midi
        val lowerAccompaniment = interval >= config.accompanimentProbeMinSemitones
        val explainedNeeded = if (interval % 12 == 0) {
            config.octaveAccompanimentExplainedMin
        } else {
            config.strongExpectedExplainedMin
        }
        val expectedPresentOverBass = lowerAccompaniment &&
            expected.harmonicDb >= config.noteThresholdDb + config.strongExpectedBonusDb &&
            expected.coverage >= config.strongExpectedCoverageMin &&
            expected.explained >= explainedNeeded
        if (expectedPresentOverBass) {
            return Verification(Decision.CORRECT, expectedMidi)
        }

        val withinAttributionRadius = abs(best.midi - expectedMidi) <= config.candidateRadius
        val wrong = withinAttributionRadius &&
            best.harmonicDb >= config.noteThresholdDb &&
            best.coverage >= config.coverageMin &&
            best.explained >= config.explainedMin &&
            best.rank - expected.rank > config.marginDb
        return if (wrong) {
            Verification(Decision.WRONG, best.midi)
        } else {
            Verification(Decision.NONE, null)
        }
    }

    /**
     * Verify a chart chord. Every expected note must pass its own gates for
     * CORRECT; a partial chord is WRONG when any candidate note has evidence.
     * Passing notes outside the expected set are reported as extras and never
     * prevent a complete chord from being accepted.
     */
    fun verify(expectedMidis: IntArray, scores: List<NoteScore>, bestMidi: Int): Verification {
        require(expectedMidis.isNotEmpty()) { "expectedMidis must not be empty" }
        val expected = expectedMidis.sorted().distinct()

        // Keep the shipped monophonic policy, including its strong-evidence
        // near-tie fallback, bit-for-bit for a single expected note.
        if (expected.size == 1) {
            return verify(expectedMidi = expected.first(), scores = scores, bestMidi = bestMidi)
        }

        val explainedMin = config.chordExplainedMin(expected.size)
        val expectedSet = expected.toSet()
        val detected = scores
            .asSequence()
            .filter { score -> tonePresent(score, explainedMin, expectedSet) }
            .map { score -> score.midi }
            .distinct()
            .sorted()
            .toList()
        val detectedSet = detected.toSet()
        val missing = expected.filterNot { midi -> midi in detectedSet }
        val extra = detected.filterNot { midi -> midi in expectedSet }

        return when {
            missing.isEmpty() -> Verification(
                decision = Decision.CORRECT,
                detectedMidis = detected,
                missingMidis = emptyList(),
                extraMidis = extra
            )

            detected.isNotEmpty() -> Verification(
                decision = Decision.WRONG,
                detectedMidis = detected,
                missingMidis = missing,
                extraMidis = extra
            )

            else -> Verification(
                decision = Decision.NONE,
                detectedMidis = emptyList(),
                missingMidis = missing,
                extraMidis = emptyList()
            )
        }
    }

    /**
     * Conservative fallback check for a masked single-note attack that never
     * produced a normal onset. The difference spectrum already cancels sustained
     * notes, so this only asks whether the expected note is strongly present in
     * the current window. It never returns WRONG; wrong-note attribution stays on
     * the onset path.
     *
     * Polyphonic soft checks are intentionally disabled for now: the difference
     * spectrum cancels sustained chord tones, so a full expected set cannot be
     * verified this way without a separate absolute-spectrum presence check.
     */
    fun verifySoft(expectedMidis: IntArray, scores: List<NoteScore>): Verification {
        val expected = expectedMidis.sorted().distinct()
        if (expected.size != 1) return Verification.none()
        val midi = expected.first()
        val score = scores.firstOrNull { it.midi == midi } ?: return Verification.none()
        val present = score.harmonicDb >= config.noteThresholdDb + config.strongExpectedBonusDb &&
            score.coverage >= config.softCheckCoverageMin &&
            score.explained >= config.softCheckExplainedMin
        return if (present) {
            Verification(Decision.CORRECT, listOf(midi))
        } else {
            Verification.none()
        }
    }

    private fun passesGates(score: NoteScore, explainedMin: Double): Boolean =
        score.harmonicDb >= config.noteThresholdDb &&
            score.coverage >= config.coverageMin &&
            score.explained >= explainedMin

    /**
     * A chord tone can be real but explain only a small share of the total peak
     * energy because a louder bass/other voice dominates. The fallback prior
     * still needs strong harmonic SNR and real energy; coverage is the alias
     * guard.
     *
     * Coverage thresholds depend on register and octave relation:
     * - A tone one octave above an expected lower tone shares every other
     *   partial of that lower note, so a low explained share is not enough:
     *   require the full harmonic series (~0.85+, measured alias ~0.74).
     * - Two or more octaves above, the lower note only fills 1/4, 1/8, ... of
     *   the upper series. The low harmonics are the discriminator: a real upper
     *   tone has its first partials, a bass-only alias does not (measured
     *   aliases <=0.747, real tones ~1.0).
     * - High non-octave melody tones over bass keep the 0.50 floor because
     *   their upper partials are commonly attenuated or masked by the bass.
     * - Lower/inner tones need 0.60; this rejects partial-triad harmonic
     *   spillover (~0.55) without punishing real inner voices (~0.89).
     */
    private fun tonePresent(
        score: NoteScore,
        explainedMin: Double,
        expectedSet: Set<Int>
    ): Boolean {
        val octaveDistance = lowerOctaveDistance(score.midi, expectedSet)
        val octaveCoverageOk = when (octaveDistance) {
            null -> true
            1 -> score.coverage >= config.polyphonicOctaveToneCoverageMin
            else -> score.coverage >= config.polyphonicHighToneCoverageMin &&
                score.earlyCoverage >= config.polyphonicOctaveEarlyCoverageMin
        }
        if (!octaveCoverageOk) return false

        if (passesGates(score, explainedMin)) return true
        if (score.harmonicDb < config.noteThresholdDb + config.strongExpectedBonusDb) return false
        if (score.explained < config.polyphonicToneExplainedMin) return false
        if (octaveDistance != null) return true

        val coverageNeeded = if (score.midi >= config.polyphonicHighRegisterMidi) {
            config.polyphonicHighToneCoverageMin
        } else {
            config.polyphonicToneCoverageMin
        }
        return score.coverage >= coverageNeeded
    }

    /**
     * Octave distance to the nearest lower expected tone, or null if this note
     * is not octave-related to an expected lower tone.
     */
    private fun lowerOctaveDistance(midi: Int, expectedSet: Set<Int>): Int? =
        expectedSet
            .asSequence()
            .filter { lower -> lower < midi && (midi - lower) % 12 == 0 }
            .map { lower -> (midi - lower) / 12 }
            .minOrNull()
}
