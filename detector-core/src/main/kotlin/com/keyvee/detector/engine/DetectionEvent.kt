package com.keyvee.detector.engine

enum class Decision { CORRECT, WRONG, NONE }

/** One candidate note's score. All 25 (or fewer at the MIDI range edges) are reported in lab logs. */
data class NoteScore(
    val midi: Int,
    val harmonicDb: Double,
    val coverage: Double,
    val explained: Double,
    val rank: Double,
    /** Coverage of the first [DetectorConfig.earlyHarmonics] harmonics. */
    val earlyCoverage: Double = 0.0
)

/** Features attached to a decision, matching the lab-log fields in the plan (Appendix C). */
data class FrameFeatures(
    val frameSize: Int,
    val rmsDb: Double,
    val noiseFloorDb: Double,
    val onsetFlux: Double,
    val expectedScoreDb: Double,
    val bestScoreDb: Double,
    val expectedCoverage: Double,
    val bestCoverage: Double,
    val expectedExplained: Double,
    val bestExplained: Double,
    val expectedRank: Double,
    val bestRank: Double,
    val tuningCents: Double,
    val inharmonicityB: Double,
    /** Full expected set; scalars above refer to the primary (lowest) expected note. */
    val expectedMidis: List<Int> = emptyList()
)

data class DetectionEvent(
    val decision: Decision,
    val expectedMidi: Int,
    val detectedMidi: Int?,
    val scores: List<NoteScore>,
    val onsetTimeMs: Double,
    val decisionTimeMs: Double,
    val latencyMs: Double,
    val features: FrameFeatures,
    /** Full expected set. [expectedMidi] is the primary/lowest note for compatibility. */
    val expectedMidis: List<Int> = listOf(expectedMidi),
    /** Every note that passed the gates, lowest first. */
    val detectedMidis: List<Int> = detectedMidi?.let { listOf(it) } ?: emptyList(),
    /** Expected notes that did not pass the gates. */
    val missingMidis: List<Int> = emptyList(),
    /** Passing notes outside the expected set. */
    val extraMidis: List<Int> = emptyList()
) {
    val isPolyphonic: Boolean
        get() = expectedMidis.size > 1
}
