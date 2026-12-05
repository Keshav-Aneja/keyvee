package com.keyvee.detector.note

import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectorConfig
import com.keyvee.detector.engine.NoteScore

data class Verification(
    val decision: Decision,
    val detectedMidi: Int?
)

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

        val wrong = best.harmonicDb >= config.noteThresholdDb &&
            best.coverage >= config.coverageMin &&
            best.explained >= config.explainedMin &&
            best.rank - expected.rank > config.marginDb
        return if (wrong) {
            Verification(Decision.WRONG, best.midi)
        } else {
            Verification(Decision.NONE, null)
        }
    }
}
