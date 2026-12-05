package com.keyvee.cli

import com.keyvee.detector.engine.DetectorConfig
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

object SweepCommand {
    fun run(
        manifestPath: Path,
        parameter: String,
        from: Double,
        to: Double,
        step: Double,
        outputPath: Path?,
        out: PrintStream = System.out
    ) {
        val values = ConfigSweep.values(parameter, from, to, step)
        val cache = WavCache()
        val rows = ArrayList<SweepRow>()
        for (value in values) {
            val config = ConfigSweep.withValue(DetectorConfig(), parameter, value)
            val report = try {
                Evaluator.evaluate(manifestPath, config, cache)
            } catch (exception: IllegalArgumentException) {
                throw IllegalArgumentException(
                    "Sweep value $parameter=$value produced an invalid configuration or run: " +
                        exception.message,
                    exception
                )
            }
            rows += SweepRow(value, report.metrics)
        }

        val markdown = render(manifestPath, parameter, values, rows)
        if (outputPath == null) {
            out.print(markdown)
        } else {
            outputPath.toAbsolutePath().parent?.let { Files.createDirectories(it) }
            Files.writeString(outputPath, markdown)
            out.println("Wrote sweep report: ${outputPath.toAbsolutePath().normalize()}")
        }
    }

    private data class SweepRow(
        val value: Double,
        val metrics: EvalMetrics
    )

    private fun render(
        manifestPath: Path,
        parameter: String,
        values: List<Double>,
        rows: List<SweepRow>
    ): String = buildString {
        appendLine("# Detector parameter sweep: `$parameter`")
        appendLine()
        appendLine("- Manifest: `${manifestPath.toAbsolutePath().normalize()}`")
        appendLine("- Values: ${values.joinToString(", ") { formatValue(it) }}")
        appendLine()
        appendLine("| $parameter | First-try correct | False advance | p95 latency ms | Decisions |")
        appendLine("|---:|---:|---:|---:|---:|")
        for (row in rows) {
            val m = row.metrics
            appendLine(
                "| ${formatValue(row.value)} | " +
                    "${percent(m.firstTryCorrectRate)} (${m.firstTryCorrect}/${m.positiveSteps}) | " +
                    "${percent(m.falseAdvanceRate)} (${m.falseAdvance}/${m.falseAdvanceEligible}) | " +
                    "${m.latencyP95Ms?.let { formatNumber(it) } ?: "-"} | ${m.decisions} |"
            )
        }
    }

    private fun formatValue(value: Double): String {
        val isInt = value == Math.rint(value)
        return if (isInt) value.toLong().toString() else formatNumber(value)
    }

    private fun formatNumber(value: Double): String =
        String.format(Locale.ROOT, "%.4f", value).trimEnd('0').trimEnd('.')

    private fun percent(value: Double): String =
        String.format(Locale.ROOT, "%.1f%%", value * 100.0)
}
