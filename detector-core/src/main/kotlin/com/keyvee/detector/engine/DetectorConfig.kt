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
    // 4096 samples below C4. The plan used below-C3 for monophonic notes, but
    // real mixes showed that C3-B3 single notes need the longer window once
    // accompaniment is present (Für Elise poly chart: 86.1% -> 90.3%).
    val lowNoteBoundaryMidi: Int = 60, // C4
    val polyphonicLowChordBoundaryMidi: Int = 60, // C4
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
    // Coverage, not explained energy, is the primary alias guard. A real B4 over
    // an E2 bass has coverage ~0.92 with explained ~0.10 (the bass owns most of
    // the peak energy), while the E2-only harmonic alias at B4 has coverage
    // ~0.23. The 0.90 coverage guard also rejects octave-down answers (C4 on C3:
    // coverage ~0.74). Explained only needs to prove the tone has real energy.
    val strongExpectedExplainedMin: Double = 0.05,
    val strongExpectedBonusDb: Double = 6.0,
    val polyphonicExplainedFloor: Double = 0.15,
    /** Non-high, non-octave polyphonic tone coverage floor. */
    val polyphonicToneCoverageMin: Double = 0.60,
    /** Polyphonic tones at/above this MIDI note use the high-register floor. */
    val polyphonicHighRegisterMidi: Int = 72,
    val polyphonicHighToneCoverageMin: Double = 0.50,
    /** A one-octave-related tone over a lower expected note needs stronger evidence. */
    val polyphonicOctaveToneCoverageMin: Double = 0.85,
    /**
     * Early-harmonic coverage for a tone two or more octaves above an expected
     * lower note. A real tone covers its first partials (~1.0); a bass-only
     * alias covers only the octave-related partials (~0.747) and is rejected.
     */
    val polyphonicOctaveEarlyCoverageMin: Double = 0.80,
    val earlyHarmonics: Int = 3,
    val polyphonicToneExplainedMin: Double = 0.02,
    /**
     * Fallback for single-note steps whose attack is masked and never produces a
     * normal onset. The soft path analyzes a sliding post-onset window with a
     * pre-window reference; it requires strong evidence in consecutive checks
     * and can only accept (never attribute a wrong note).
     */
    val softCheckEnabled: Boolean = true,
    val softCheckStartDelayMs: Double = 40.0,
    val softCheckPeriodMs: Double = 50.0,
    val softCheckConfirmations: Int = 2,
    val softCheckCoverageMin: Double = 0.80,
    val softCheckExplainedMin: Double = 0.40,
    val maxExpectedNotes: Int = 12,
    val accompanimentProbeMinSemitones: Int = 19,
    val accompanimentProbeMaxSemitones: Int = 36,
    val octaveAccompanimentExplainedMin: Double = 0.50,
    val clarityMin: Double = 0.65,
    val tuningCents: Double = 0.0,
    val inputGain: Double = 1.0,
    val rmsGateDb: Double = -50.0,
    // Timing
    val onsetRefractoryMs: Double = 80.0,
    val cooldownCorrectMs: Double = 150.0,
    val cooldownWrongMs: Double = 800.0,
    val cooldownPartialChordMs: Double = 150.0,
    val settleMs: Double = 150.0,
    // Start the note window at the detected attack. The old 10 ms lookback
    // dragged the previous arpeggio note into the difference window on Moonlight
    // (78.3% -> 91.3%), while Für Elise/synthetic results stayed unchanged.
    val windowLookbackMs: Double = 0.0,
    val referenceGapMs: Double = 25.0,
    val referenceWindowMs: Double = 0.0, // 0 = same length as the note window
    // Onset detector tuning
    val onsetMedianFactor: Double = 1.8,
    // Absolute flux floor. Raised from the plan's 0.02 after real Salamander
    // piano samples showed held-note beating at flux ~0.03-0.24, while soft
    // attacks remain ~4-6 on the same scale. 0.7 was selected after the
    // Pathétique opening sweep: it suppressed a spurious onset that stole the
    // analysis window, while every existing corpus stayed unchanged.
    val onsetDelta: Double = 0.7,
    val onsetMinRmsRiseDb: Double = 0.8,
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
        require(cooldownPartialChordMs >= 0.0)
        require(polyphonicExplainedFloor in 0.0..1.0)
        require(polyphonicToneCoverageMin in 0.0..1.0)
        require(polyphonicToneExplainedMin in 0.0..1.0)
        require(polyphonicHighRegisterMidi in minMidi..maxMidi)
        require(polyphonicHighToneCoverageMin in 0.0..1.0)
        require(polyphonicOctaveToneCoverageMin in 0.0..1.0)
        require(polyphonicOctaveEarlyCoverageMin in 0.0..1.0)
        require(earlyHarmonics >= 1)
        require(softCheckStartDelayMs >= 0.0)
        require(softCheckPeriodMs > 0.0)
        require(softCheckConfirmations >= 1)
        require(softCheckCoverageMin in 0.0..1.0)
        require(softCheckExplainedMin in 0.0..1.0)
        require(maxExpectedNotes >= 1)
        require(accompanimentProbeMinSemitones >= 1)
        require(accompanimentProbeMaxSemitones >= accompanimentProbeMinSemitones)
        require(octaveAccompanimentExplainedMin in 0.0..1.0)
    }

    fun noteFrameSize(expectedMidi: Int): Int =
        if (expectedMidi < lowNoteBoundaryMidi) noteFrameLow else noteFrameHigh

    /**
     * Chord notes below C4 are too close in frequency for the 2048-sample window
     * to separate their partials reliably. The adaptive monophonic path keeps its
     * existing latency; polyphonic chords below C4 use the 4096 window.
     */
    fun noteFrameSize(expectedMidis: IntArray): Int {
        if (expectedMidis.isEmpty()) return noteFrameSize(60)
        val lowest = expectedMidis.min()
        return if (expectedMidis.size > 1 && lowest < polyphonicLowChordBoundaryMidi) {
            noteFrameLow
        } else {
            noteFrameSize(lowest)
        }
    }

    fun harmonicsFor(expectedMidi: Int): Int =
        if (expectedMidi < lowNoteBoundaryMidi) lowNoteHarmonics else harmonics

    /**
     * Per-note explained threshold for a chord. A chord splits the peak energy
     * across its notes, so the monophonic threshold is divided by the chord size,
     * with a floor to keep very quiet inner voices from passing on noise alone.
     */
    fun chordExplainedMin(expectedCount: Int): Double =
        maxOf(polyphonicExplainedFloor, explainedMin / expectedCount.coerceAtLeast(1))

    fun msToSamples(ms: Double): Int = Math.round(ms * sampleRate / 1000.0).toInt()
}
