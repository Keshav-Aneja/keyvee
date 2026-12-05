package com.keyvee.cli

import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectionEvent
import com.keyvee.detector.engine.FrameFeatures
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Path

class EvaluationTest {
    @Test
    fun `eval metrics use first decision, attack-relative latency and failure classes`() {
        val clean = clip("clean", "note", 60)
        val wrongClip = clip("wrong", "wrong", 61)
        val silenceClip = clip("silence", "silence", 60)

        val correct = step(clean, expected = 60, label = 60, onset = 100.0, event = event(
            decision = Decision.CORRECT,
            expected = 60,
            detected = 60,
            decisionTimeMs = 140.0
        ))
        val wrongName = step(clean, expected = 60, label = 60, onset = 100.0, event = event(
            decision = Decision.WRONG,
            expected = 60,
            detected = 61,
            decisionTimeMs = 180.0
        ))
        val wrongAttemptNamed = step(
            wrongClip,
            expected = 60,
            label = 61,
            onset = 1_100.0,
            event = event(
                decision = Decision.WRONG,
                expected = 60,
                detected = 61,
                decisionTimeMs = 1_150.0
            )
        )
        val wrongAttemptAdvanced = step(
            wrongClip,
            expected = 60,
            label = 61,
            onset = 1_500.0,
            event = event(
                decision = Decision.CORRECT,
                expected = 60,
                detected = 60,
                decisionTimeMs = 1_600.0
            )
        )
        val silenceAdvance = step(
            silenceClip,
            expected = 60,
            label = 60,
            onset = 1_200.0,
            event = event(
                decision = Decision.CORRECT,
                expected = 60,
                detected = 60,
                decisionTimeMs = 1_250.0
            )
        )
        val miss = step(clean, expected = 60, label = 60, onset = 2_000.0, event = null)
        val octave = step(clean, expected = 60, label = 60, onset = 2_400.0, event = event(
            decision = Decision.WRONG,
            expected = 60,
            detected = 72,
            decisionTimeMs = 2_450.0
        ))
        val early = step(clean, expected = 60, label = 60, onset = 3_000.0, event = event(
            decision = Decision.CORRECT,
            expected = 60,
            detected = 60,
            decisionTimeMs = 2_990.0
        ))
        val steps = listOf(
            correct,
            wrongName,
            wrongAttemptNamed,
            wrongAttemptAdvanced,
            silenceAdvance,
            miss,
            octave,
            early
        )

        val metrics = Evaluator.metricsFor(steps)

        assertEquals(8, metrics.totalSteps)
        assertEquals(5, metrics.positiveSteps)
        assertEquals(7, metrics.decisions)
        assertEquals(1, metrics.noneDecisions)
        assertEquals(2, metrics.firstTryCorrect)
        assertEquals(2.0 / 5.0, metrics.firstTryCorrectRate, 1e-12)
        assertEquals(1, metrics.wrongAttribution)
        assertEquals(3, metrics.wrongDecisions)
        assertEquals(2, metrics.falseAdvance)
        assertEquals(3, metrics.falseAdvanceEligible)
        assertEquals(2.0 / 3.0, metrics.falseAdvanceRate, 1e-12)
        assertEquals(1, metrics.octaveErrors)
        assertEquals(6, metrics.acceptedNoteDecisions)
        assertEquals(40.0, correct.latencyMs)
        assertEquals(50.0, wrongAttemptNamed.latencyMs)
        assertNull(early.latencyMs)
        assertEquals(50.0, metrics.latencyP50Ms)
        assertEquals(95.0, metrics.latencyP95Ms)
        assertTrue(wrongAttemptAdvanced.falseAdvance)
        assertTrue(silenceAdvance.falseAdvance)
        assertTrue(wrongAttemptNamed.wrongAttribution)
        assertTrue(octave.octaveError)
        assertFalse(correct.falseAdvance)
    }

    private fun clip(condition: String, kind: String, label: Int): ManifestClip =
        ManifestClip(
            id = "clip-$kind-$label",
            path = "audio/$kind.wav",
            condition = condition,
            dynamics = "mf",
            kind = kind,
            steps = listOf(ManifestStep(60, label, 100.0))
        )

    private fun step(
        clip: ManifestClip,
        expected: Int,
        label: Int,
        onset: Double,
        event: DetectionEvent?
    ): StepEvaluation =
        StepEvaluation(
            clip = clip,
            clipPath = Path.of(clip.path),
            stepIndex = 0,
            step = ManifestStep(expected, label, onset),
            event = event
        )

    private fun event(
        decision: Decision,
        expected: Int,
        detected: Int?,
        decisionTimeMs: Double
    ): DetectionEvent =
        DetectionEvent(
            decision = decision,
            expectedMidi = expected,
            detectedMidi = detected,
            scores = emptyList(),
            onsetTimeMs = decisionTimeMs - 10.0,
            decisionTimeMs = decisionTimeMs,
            latencyMs = 999.0,
            features = FrameFeatures(
                frameSize = 2048,
                rmsDb = -20.0,
                noiseFloorDb = -60.0,
                onsetFlux = 0.1,
                expectedScoreDb = 10.0,
                bestScoreDb = 11.0,
                expectedCoverage = 0.8,
                bestCoverage = 0.9,
                expectedExplained = 0.8,
                bestExplained = 0.9,
                expectedRank = 10.0,
                bestRank = 11.0,
                tuningCents = 0.0,
                inharmonicityB = 5e-4
            )
        )
}
