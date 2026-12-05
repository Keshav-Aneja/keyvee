package com.keyvee.cli

import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectionEvent
import com.keyvee.detector.engine.DetectorConfig
import com.keyvee.detector.engine.FrameFeatures
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class EvaluationTest {
    @TempDir
    lateinit var tempDir: Path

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

    @Test
    fun `poly metrics use set equality, chord tone recall and set errors`() {
        val clean = clip("clean", "chords", 60)
        val wrongClip = clip("wrong", "wrong", 61)
        val triad = listOf(60, 64, 67)

        val complete = step(
            clean,
            expected = 60,
            label = 60,
            onset = 100.0,
            expectedMidis = triad,
            labelMidis = triad,
            event = event(
                decision = Decision.CORRECT,
                expected = 60,
                detected = 60,
                decisionTimeMs = 150.0,
                expectedMidis = triad,
                detectedMidis = triad
            )
        )
        val completeWithExtra = step(
            clean,
            expected = 60,
            label = 60,
            onset = 600.0,
            expectedMidis = triad,
            labelMidis = triad,
            event = event(
                decision = Decision.CORRECT,
                expected = 60,
                detected = 60,
                decisionTimeMs = 650.0,
                expectedMidis = triad,
                detectedMidis = triad + 72,
                extraMidis = listOf(72)
            )
        )
        val partial = step(
            clean,
            expected = 60,
            label = 60,
            onset = 1_100.0,
            expectedMidis = triad,
            labelMidis = triad,
            event = event(
                decision = Decision.WRONG,
                expected = 60,
                detected = 60,
                decisionTimeMs = 1_150.0,
                expectedMidis = triad,
                detectedMidis = listOf(60),
                missingMidis = listOf(64, 67)
            )
        )
        val octave = step(
            clean,
            expected = 60,
            label = 60,
            onset = 1_600.0,
            expectedMidis = listOf(60, 64),
            labelMidis = listOf(60, 64),
            event = event(
                decision = Decision.WRONG,
                expected = 60,
                detected = 60,
                decisionTimeMs = 1_650.0,
                expectedMidis = listOf(60, 64),
                detectedMidis = listOf(60, 76),
                missingMidis = listOf(64)
            )
        )
        val miss = step(
            clean,
            expected = 60,
            label = 60,
            onset = 2_100.0,
            expectedMidis = triad,
            labelMidis = triad,
            event = null
        )
        val wrongAttribution = step(
            wrongClip,
            expected = 60,
            label = 61,
            onset = 2_600.0,
            expectedMidis = listOf(60, 64),
            labelMidis = listOf(61, 65),
            event = event(
                decision = Decision.WRONG,
                expected = 60,
                detected = 61,
                decisionTimeMs = 2_650.0,
                expectedMidis = listOf(60, 64),
                detectedMidis = listOf(61, 65)
            )
        )
        val falseAdvance = step(
            wrongClip,
            expected = 60,
            label = 61,
            onset = 3_100.0,
            expectedMidis = listOf(60, 64),
            labelMidis = listOf(61, 65),
            event = event(
                decision = Decision.CORRECT,
                expected = 60,
                detected = 60,
                decisionTimeMs = 3_150.0,
                expectedMidis = listOf(60, 64),
                detectedMidis = listOf(60, 64)
            )
        )
        val steps = listOf(
            complete,
            completeWithExtra,
            partial,
            octave,
            miss,
            wrongAttribution,
            falseAdvance
        )

        val metrics = Evaluator.metricsFor(steps)

        assertEquals(7, metrics.totalSteps)
        assertEquals(5, metrics.positiveSteps)
        assertEquals(2, metrics.firstTryCorrect)
        assertEquals(2.0 / 5.0, metrics.firstTryCorrectRate, 1e-12)
        assertEquals(14, metrics.expectedToneTotal)
        assertEquals(8, metrics.expectedToneDetected)
        assertEquals(8.0 / 14.0, metrics.toneRecall, 1e-12)
        assertEquals(1, metrics.octaveErrors)
        assertEquals(1, metrics.wrongAttribution)
        assertEquals(1, metrics.falseAdvance)
        assertTrue(complete.firstTryCorrect)
        assertTrue(completeWithExtra.firstTryCorrect)
        assertEquals(listOf(72), completeWithExtra.extraNotes)
        assertFalse(partial.firstTryCorrect)
        assertEquals(listOf(64, 67), partial.missingNotes)
        assertEquals("missing chord tone(s)", partial.failureReason)
        assertTrue(octave.octaveError)
        assertTrue(wrongAttribution.wrongAttribution)
        assertTrue(falseAdvance.falseAdvance)
        assertEquals(3, complete.expectedCount)
        assertEquals(3, complete.chordSize)
        assertEquals(0, miss.detectedCount)
    }

    @Test
    fun `poly octave errors consider any detected octave of a missing label`() {
        val clean = clip("clean", "chords", 60)
        val octaveLabel = step(
            clean,
            expected = 60,
            label = 60,
            onset = 100.0,
            expectedMidis = listOf(60, 72),
            labelMidis = listOf(60, 72),
            event = event(
                decision = Decision.WRONG,
                expected = 60,
                detected = 72,
                decisionTimeMs = 150.0,
                expectedMidis = listOf(60, 72),
                detectedMidis = listOf(72),
                missingMidis = listOf(60)
            )
        )

        assertEquals(listOf(60), octaveLabel.missingNotes)
        assertTrue(octaveLabel.octaveError)
    }

    @Test
    fun `poly report and csv include note sets, tone recall and chord size`() {
        val clean = clip("clean", "chords", 60)
        val triad = listOf(60, 64, 67)
        val steps = listOf(
            step(
                clean,
                expected = 60,
                label = 60,
                onset = 100.0,
                expectedMidis = triad,
                labelMidis = triad,
                event = event(
                    decision = Decision.WRONG,
                    expected = 60,
                    detected = 60,
                    decisionTimeMs = 150.0,
                    expectedMidis = triad,
                    detectedMidis = listOf(60),
                    missingMidis = listOf(64, 67)
                )
            ),
            step(
                clean,
                expected = 60,
                label = 60,
                onset = 600.0,
                expectedMidis = triad,
                labelMidis = triad,
                event = event(
                    decision = Decision.CORRECT,
                    expected = 60,
                    detected = 60,
                    decisionTimeMs = 650.0,
                    expectedMidis = triad,
                    detectedMidis = triad + 72,
                    extraMidis = listOf(72)
                )
            )
        )
        val metrics = Evaluator.metricsFor(steps)
        val report = EvalReport(
            manifestPath = Path.of("manifest.json"),
            manifest = ManifestFile(clips = listOf(clean)),
            config = DetectorConfig(),
            steps = steps,
            metrics = metrics,
            breakdown = listOf(BreakdownRow("chord_size", "3-4", metrics))
        )

        val markdown = Evaluator.renderMarkdown(report)
        assertTrue(markdown.contains("Chord-tone recall"))
        assertTrue(markdown.contains("### By Chord size"))
        assertTrue(markdown.contains("Positive attempts with extra notes"))
        assertTrue(markdown.contains("| 3-4 |"))
        assertTrue(markdown.contains("[60, 64, 67]"))
        assertTrue(markdown.contains("[64, 67]"))
        assertTrue(markdown.contains("[72]"))

        val csvPath = tempDir.resolve("eval.csv")
        Evaluator.writeCsv(csvPath, report)
        val csv = Files.readString(csvPath)
        assertTrue(csv.contains("expected_count"))
        assertTrue(csv.contains("detected_count"))
        assertTrue(csv.contains("expected_midis"))
        assertTrue(csv.contains("\"[60, 64, 67]\""))
        assertTrue(csv.contains("\"[64, 67]\""))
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
        event: DetectionEvent?,
        expectedMidis: List<Int> = emptyList(),
        labelMidis: List<Int> = emptyList()
    ): StepEvaluation =
        StepEvaluation(
            clip = clip,
            clipPath = Path.of(clip.path),
            stepIndex = 0,
            step = ManifestStep(expected, label, onset, expectedMidis, labelMidis),
            event = event
        )

    private fun event(
        decision: Decision,
        expected: Int,
        detected: Int?,
        decisionTimeMs: Double,
        expectedMidis: List<Int> = listOf(expected),
        detectedMidis: List<Int> = detected?.let(::listOf) ?: emptyList(),
        missingMidis: List<Int> = emptyList(),
        extraMidis: List<Int> = emptyList()
    ): DetectionEvent =
        DetectionEvent(
            decision = decision,
            expectedMidi = expected,
            detectedMidi = detected,
            scores = emptyList(),
            onsetTimeMs = decisionTimeMs - 10.0,
            decisionTimeMs = decisionTimeMs,
            latencyMs = 999.0,
            expectedMidis = expectedMidis,
            detectedMidis = detectedMidis,
            missingMidis = missingMidis,
            extraMidis = extraMidis,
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
