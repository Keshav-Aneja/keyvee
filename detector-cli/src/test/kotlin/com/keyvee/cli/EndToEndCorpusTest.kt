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
        assertEquals(metrics.wrongDecisions, metrics.wrongAttribution)
        assertEquals(0, metrics.octaveErrors)
        assertTrue(
            (metrics.latencyP95Ms ?: Double.MAX_VALUE) <= 150.0,
            "p95 latency ${metrics.latencyP95Ms} ms exceeds 150 ms"
        )

        val markdown = Evaluator.renderMarkdown(report)
        assertTrue(markdown.contains("First-try correct (positive attempts)"))
        assertTrue(markdown.contains("Wrong-note and no-note attempts"))
    }
}
