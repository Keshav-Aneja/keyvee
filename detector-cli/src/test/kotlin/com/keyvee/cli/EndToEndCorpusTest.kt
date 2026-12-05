package com.keyvee.cli

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * D5 golden regression: the streaming engine must pass the synthetic corpus
 * through the same replay/evaluation path the CLI uses.
 */
class EndToEndCorpusTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `synthetic corpus meets the v1 decision gates`() {
        val cases = setOf(
            "scale",
            "repeats",
            "octaves",
            "fifths",
            "thirds",
            "chords",
            "wrong",
            "silence",
            "noise"
        )
        SyntheticCorpus.generate(tempDir, cases)
        val report = Evaluator.evaluate(tempDir.resolve("manifest.json"))
        val metrics = report.metrics

        assertTrue(metrics.positiveSteps > 0, "corpus must contain positive attempts")
        assertTrue(
            metrics.firstTryCorrectRate >= 0.95,
            "first-try correct ${metrics.firstTryCorrect}/${metrics.positiveSteps} " +
                "is below 95%: ${report.failures.map { it.clip.id }}"
        )
        assertEquals(0, metrics.falseAdvance, "false advances: ${report.steps.filter { it.falseAdvance }}")
        assertEquals(0, metrics.octaveErrors)
        assertTrue(
            (metrics.latencyP95Ms ?: Double.MAX_VALUE) <= 150.0,
            "p95 latency ${metrics.latencyP95Ms} ms exceeds 150 ms"
        )

        // The monophonic corpus keeps its original gates on its own subset.
        val monophonic = Evaluator.metricsFor(report.steps.filter { it.clip.kind != "chords" })
        assertTrue(monophonic.positiveSteps > 0, "monophonic corpus must contain positive attempts")
        assertTrue(
            monophonic.firstTryCorrectRate >= 0.95,
            "monophonic first-try correct ${monophonic.firstTryCorrect}/${monophonic.positiveSteps} " +
                "is below 95%"
        )
        assertEquals(
            0,
            monophonic.falseAdvance,
            "monophonic false advances: ${report.steps.filter { it.clip.kind != "chords" && it.falseAdvance }}"
        )
        assertEquals(monophonic.wrongDecisions, monophonic.wrongAttribution)
        assertEquals(0, monophonic.octaveErrors)
        assertTrue(
            (monophonic.latencyP95Ms ?: Double.MAX_VALUE) <= 150.0,
            "monophonic p95 latency ${monophonic.latencyP95Ms} ms exceeds 150 ms"
        )

        val chordClips = report.manifest.clips.filter { it.kind == "chords" }
        assertTrue(chordClips.isNotEmpty(), "corpus must contain chord clips")
        assertTrue(chordClips.size >= 10, "expected at least 10 chord clips, got ${chordClips.size}")
        assertTrue(
            chordClips.all { clip -> clip.steps.all { it.expectedMidis.size >= 2 } },
            "every chord clip must carry a polyphonic expected set"
        )

        val chordSteps = report.steps.filter { it.clip.kind == "chords" }
        assertTrue(chordSteps.isNotEmpty(), "corpus must contain chord steps")
        val chordFirstTry = chordSteps.count { it.firstTryCorrect }
        assertTrue(
            chordFirstTry.toDouble() / chordSteps.size >= 0.95,
            "chord first-try correct $chordFirstTry/${chordSteps.size} is below 95%: " +
                chordSteps.filterNot { it.firstTryCorrect }.joinToString { "${it.clip.id}:${it.failureReason}" }
        )
        assertEquals(0, chordSteps.count { it.falseAdvance }, "chord false advances")
        assertEquals(0, chordSteps.count { it.octaveError }, "chord octave errors")

        val markdown = Evaluator.renderMarkdown(report)
        assertTrue(markdown.contains("First-try correct (positive attempts)"))
        assertTrue(markdown.contains("Wrong-note and no-note attempts"))
    }
}
