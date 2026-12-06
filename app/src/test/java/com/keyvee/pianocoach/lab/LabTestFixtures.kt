package com.keyvee.pianocoach.lab

import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectionEvent
import com.keyvee.detector.engine.FrameFeatures
import com.keyvee.pianocoach.audio.AudioBlock

internal val TEST_DEVICE = LabDeviceInfo(
    model = "Test Tablet",
    android = "16",
    sampleRate = 1_000,
    frameSize = 512,
    hopSize = 256,
    audioSource = "UNPROCESSED"
)

internal val TEST_SETTINGS = LabSettingsSnapshot(
    inputGain = 1.5f,
    noteThresholdDb = 12f,
    candidateRadius = 12
)

internal fun testDetectionEvent(
    decision: Decision = Decision.CORRECT,
    expectedMidis: List<Int> = listOf(60),
    detectedMidis: List<Int> = listOf(60),
    missingMidis: List<Int> = emptyList(),
    extraMidis: List<Int> = emptyList(),
    decisionTimeMs: Double = 1_234.0,
    latencyMs: Double = 42.5,
    expectedScoreDb: Double = 18.2,
    bestScoreDb: Double = 18.2,
    onsetFlux: Double = 1.5
): DetectionEvent = DetectionEvent(
    decision = decision,
    expectedMidi = expectedMidis.first(),
    detectedMidi = detectedMidis.firstOrNull(),
    scores = emptyList(),
    onsetTimeMs = decisionTimeMs - latencyMs,
    decisionTimeMs = decisionTimeMs,
    latencyMs = latencyMs,
    features = FrameFeatures(
        frameSize = 512,
        rmsDb = -20.0,
        noiseFloorDb = -55.0,
        onsetFlux = onsetFlux,
        expectedScoreDb = expectedScoreDb,
        bestScoreDb = bestScoreDb,
        expectedCoverage = 0.9,
        bestCoverage = 0.9,
        expectedExplained = 0.8,
        bestExplained = 0.8,
        expectedRank = 10.0,
        bestRank = 10.0,
        tuningCents = 0.0,
        inharmonicityB = 5e-4,
        expectedMidis = expectedMidis
    ),
    expectedMidis = expectedMidis,
    detectedMidis = detectedMidis,
    missingMidis = missingMidis,
    extraMidis = extraMidis
)

internal fun testAudioBlock(
    sampleCount: Int,
    tNanos: Long = 0L,
    sampleRate: Int = 1_000,
    value: (Int) -> Float = { 0.1f }
): AudioBlock = AudioBlock(
    samples = FloatArray(sampleCount) { index -> value(index) },
    tNanos = tNanos,
    sampleRate = sampleRate
)
