package com.keyvee.detector.engine

/**
 * All tunable parameters for the detection pipeline.
 *
 * Defaults come from NOTE_DETECTION_PLAN.md Appendix A. They are starting points:
 * choose final values from corpus ROC/PR curves, not from a single clip.
 */
data class DetectorConfig(
    val sampleRate: Int = 48_000,
    // Onset stream
    val onsetFrame: Int = 1024,
    val onsetHop: Int = 512,
    // Note stream
    val noteFrameHigh: Int = 2048,
    val noteFrameLow: Int = 4096,
    val lowNoteBoundaryMidi: Int = 48, // C3
    val harmonics: Int = 8,
    val lowNoteHarmonics: Int = 10,
    val candidateRadius: Int = 12,
    val minMidi: Int = 21,
    val maxMidi: Int = 108,
    val inharmonicityB: Double = 5e-4,
    // Decision gates
    val noteThresholdDb: Double = 12.0,
    val coverageMin: Double = 0.50,
    val explainedMin: Double = 0.55,
    val marginDb: Double = 4.0,
    val confidentMarginDb: Double = 6.0,
    val strongExpectedCoverageMin: Double = 0.90,
    val strongExpectedExplainedMin: Double = 0.90,
    val strongExpectedBonusDb: Double = 6.0,
    val clarityMin: Double = 0.65,
    val tuningCents: Double = 0.0,
    val inputGain: Double = 1.0,
    val rmsGateDb: Double = -50.0,
    // Timing
    val onsetRefractoryMs: Double = 80.0,
    val cooldownCorrectMs: Double = 150.0,
    val cooldownWrongMs: Double = 800.0,
    val settleMs: Double = 150.0,
    val windowLookbackMs: Double = 10.0,
    val referenceGapMs: Double = 25.0,
    val referenceWindowMs: Double = 0.0, // 0 = same length as the note window
    // Onset detector tuning
    val onsetMedianFactor: Double = 1.8,
    // Absolute flux floor. Raised from the plan's 0.02 after real Salamander
    // piano samples showed held-note beating at flux ~0.03-0.24, while soft
    // attacks remain ~4-6 on the same scale.
    val onsetDelta: Double = 0.5,
    val onsetMinRmsRiseDb: Double = 1.0,
    val onsetBandsPerOctave: Int = 12,
    val onsetMinHz: Double = 110.0,
    val onsetMaxHz: Double = 12_000.0,
    val onsetDiffFrames: Int = 2,
    val onsetMedianFrames: Int = 94,
    // Peak / assignment tuning
    val peakFloorDb: Double = 3.0,
    val maxPeaks: Int = 40,
    val rankSnrWeight: Double = 0.25,
    val rankCoverageWeight: Double = 6.0,
    // Noise-floor tracker
    val noiseFallAlpha: Double = 0.5,
    val noiseRiseAlpha: Double = 0.02,
    val noiseBiasDb: Double = 0.0
) {
    init {
        require(sampleRate > 0)
        require(onsetFrame > 1 && onsetFrame and (onsetFrame - 1) == 0) { "onsetFrame must be a power of two" }
        require(noteFrameHigh > 1 && noteFrameHigh and (noteFrameHigh - 1) == 0) { "noteFrameHigh must be a power of two" }
        require(noteFrameLow > 1 && noteFrameLow and (noteFrameLow - 1) == 0) { "noteFrameLow must be a power of two" }
        require(onsetHop in 1..onsetFrame)
        require(harmonics >= 1 && lowNoteHarmonics >= 1)
        require(candidateRadius >= 0)
        require(onsetRefractoryMs >= 0.0)
    }

    fun noteFrameSize(expectedMidi: Int): Int =
        if (expectedMidi < lowNoteBoundaryMidi) noteFrameLow else noteFrameHigh

    fun harmonicsFor(expectedMidi: Int): Int =
        if (expectedMidi < lowNoteBoundaryMidi) lowNoteHarmonics else harmonics

    fun msToSamples(ms: Double): Int = Math.round(ms * sampleRate / 1000.0).toInt()
}
