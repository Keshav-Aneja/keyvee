package com.keyvee.detector.engine

enum class Decision { CORRECT, WRONG, NONE }

/** One candidate note's score. All 25 (or fewer at the MIDI range edges) are reported in lab logs. */
data class NoteScore(
    val midi: Int,
    val harmonicDb: Double,
    val coverage: Double,
    val explained: Double,
    val rank: Double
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
    val inharmonicityB: Double
)

data class DetectionEvent(
    val decision: Decision,
    val expectedMidi: Int,
    val detectedMidi: Int?,
    val scores: List<NoteScore>,
    val onsetTimeMs: Double,
    val decisionTimeMs: Double,
    val latencyMs: Double,
    val features: FrameFeatures
)
