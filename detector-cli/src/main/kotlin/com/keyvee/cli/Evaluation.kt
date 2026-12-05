package com.keyvee.cli

import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectionEvent
import com.keyvee.detector.engine.DetectorConfig
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

data class StepEvaluation(
    val clip: ManifestClip,
    val clipPath: Path,
    val stepIndex: Int,
    val step: ManifestStep,
    val event: DetectionEvent?
) {
    val noNoteCondition: Boolean =
        clip.condition == "silence" || clip.condition == "noise"
    val expectedNotes: List<Int> = step.expectedNotes().toList()
    val labelNotes: List<Int> = step.labelNotes().toList()
    val expectedMidis: List<Int>
        get() = expectedNotes
    val labelMidis: List<Int>
        get() = labelNotes
    val expectedSet: Set<Int> = expectedNotes.toSet()
    val labelSet: Set<Int> = labelNotes.toSet()
    val detectedNotes: List<Int> = event?.let { detection ->
        detection.detectedMidis.ifEmpty {
            detection.detectedMidi?.let(::listOf) ?: emptyList()
        }
    } ?: emptyList()
    val detectedMidis: List<Int>
        get() = detectedNotes
    val detectedSet: Set<Int> = detectedNotes.toSet()
    val missingNotes: List<Int> = expectedSet.filterNot(detectedSet::contains)
    val extraNotes: List<Int> = detectedSet.filterNot(expectedSet::contains)
    val missingMidis: List<Int>
        get() = missingNotes
    val extraMidis: List<Int>
        get() = extraNotes
    val expectedCount: Int = expectedSet.size
    val chordSize: Int
        get() = expectedCount
    val detectedCount: Int = detectedSet.size
    val positive: Boolean =
        !noNoteCondition && labelSet == expectedSet
    val decision: Decision = event?.decision ?: Decision.NONE
    val accepted: Boolean = event != null
    val firstTryCorrect: Boolean =
        positive &&
            event?.decision == Decision.CORRECT &&
            detectedSet.containsAll(expectedSet)
    val falseAdvance: Boolean =
        event?.decision == Decision.CORRECT && !positive
    val wrongAttribution: Boolean =
        event?.decision == Decision.WRONG &&
            detectedSet.containsAll(labelSet)
    val octaveError: Boolean
        get() {
            if (!accepted || noNoteCondition) return false
            val missingLabels = labelSet - detectedSet
            if (missingLabels.isEmpty()) return false
            return missingLabels.any { label ->
                detectedSet.any { detected ->
                    detected != label && abs(detected - label) % 12 == 0
                }
            }
        }
    /**
     * Attack-to-decision latency relative to the manifest onset. Negative
     * values mean the engine decided before the annotated attack and are
     * ignored by aggregate latency percentiles.
     */
    val latencyMs: Double? = event?.let { (it.decisionTimeMs - step.onsetMs).takeIf { value -> value >= 0.0 } }

    val failureReason: String?
        get() {
            if (firstTryCorrect) return null
            if (event == null) return "miss (no non-NONE decision)"
            if (falseAdvance) return "false advance"
            if (wrongAttribution && !positive) {
                return if (expectedCount == 1) {
                    "wrong note identified; attempt still not correct"
                } else {
                    "played note set identified; attempt still not correct"
                }
            }
            if (octaveError) return "octave error"
            if (event.decision == Decision.WRONG) {
                return if (missingNotes.isNotEmpty() && expectedCount > 1) {
                    "missing chord tone(s)"
                } else {
                    "wrong name"
                }
            }
            if (event.decision == Decision.CORRECT) return "correct decision, incomplete expected set"
            return "decision ${event.decision.name.lowercase()}"
        }
}

data class EvalMetrics(
    val totalSteps: Int,
    val positiveSteps: Int,
    val decisions: Int,
    val noneDecisions: Int,
    val firstTryCorrect: Int,
    val firstTryCorrectRate: Double,
    val firstTryWilsonLow: Double,
    val firstTryWilsonHigh: Double,
    val wrongDecisions: Int,
    val wrongAttribution: Int,
    val wrongAttributionRate: Double,
    val falseAdvance: Int,
    val falseAdvanceEligible: Int,
    val falseAdvanceRate: Double,
    val falseAdvancePerAllSteps: Double,
    val acceptedNoteDecisions: Int,
    val octaveErrors: Int,
    val octaveErrorRate: Double,
    val latencyP50Ms: Double?,
    val latencyP95Ms: Double?,
    val expectedToneTotal: Int = 0,
    val expectedToneDetected: Int = 0,
    val toneRecall: Double = 0.0
)

data class BreakdownRow(
    val dimension: String,
    val label: String,
    val metrics: EvalMetrics
)

data class EvalReport(
    val manifestPath: Path,
    val manifest: ManifestFile,
    val config: DetectorConfig,
    val steps: List<StepEvaluation>,
    val metrics: EvalMetrics,
    val breakdown: List<BreakdownRow>
) {
    /** Positive attempts (label set == expected set) that were not accepted on the first try. */
    val failures: List<StepEvaluation> = steps.filter {
        it.positive && !it.firstTryCorrect
    }

    /** Wrong-set, silence and noise attempts. These test false advances / attribution. */
    val negativeAttempts: List<StepEvaluation> = steps.filter {
        !it.positive
    }

    /** Complete positive attempts that also reported notes outside the chart set. */
    val extraNotePositives: List<StepEvaluation> = steps.filter {
        it.firstTryCorrect && it.extraNotes.isNotEmpty()
    }
}

class WavCache {
    private val cache = HashMap<Pair<Path, Int>, WavData>()

    fun read(path: Path, sampleRate: Int): WavData {
        val key = path.toAbsolutePath().normalize() to sampleRate
        return cache.getOrPut(key) {
            require(Files.isRegularFile(path)) { "Missing WAV file: $path" }
            WavIo.read(path, sampleRate)
        }
    }
}

object Evaluator {
    private val registerOrder = listOf("C2-C3", "C3-C4", "C4-C5", "C5-C6", "C6+")
    private val conditionOrder = listOf("clean", "noisy", "silence", "noise")
    private val dynamicOrder = listOf("p", "mf", "f")
    private val kindOrder = listOf(
        "note",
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
    private val chordSizeOrder = listOf("1", "2", "3-4", "5+")

    fun evaluate(
        manifestPath: Path,
        config: DetectorConfig = DetectorConfig(),
        wavCache: WavCache = WavCache()
    ): EvalReport {
        val manifest = ManifestIo.read(manifestPath)
        val steps = ArrayList<StepEvaluation>()

        for (clip in manifest.clips) {
            val clipPath = ManifestIo.resolveClipPath(manifestPath, clip)
            val wav = wavCache.read(clipPath, config.sampleRate)
            val replay = Replay.replay(wav, clip.steps, config)
            val eventsByStep = replay.outcomes.associateBy { it.stepIndex }
            for ((index, step) in clip.steps.withIndex()) {
                steps += StepEvaluation(
                    clip = clip,
                    clipPath = clipPath,
                    stepIndex = index,
                    step = step,
                    event = eventsByStep[index]?.event
                )
            }
        }

        return EvalReport(
            manifestPath = manifestPath.toAbsolutePath().normalize(),
            manifest = manifest,
            config = config,
            steps = steps,
            metrics = metricsFor(steps),
            breakdown = buildBreakdown(steps)
        )
    }

    fun metricsFor(steps: List<StepEvaluation>): EvalMetrics {
        val accepted = steps.filter { it.event != null }
        val positiveSteps = steps.filter { it.positive }
        val firstTryCorrect = steps.count { it.firstTryCorrect }
        val wrongSteps = accepted.filter { it.event?.decision == Decision.WRONG }
        val wrongAttribution = wrongSteps.count { it.wrongAttribution }
        val eligibleFalseAdvance = steps.filter { !it.positive }
        val falseAdvance = eligibleFalseAdvance.count { it.falseAdvance }
        val acceptedNoteSteps = accepted.filter { !it.noNoteCondition }
        val octaveErrors = acceptedNoteSteps.count { it.octaveError }
        val latencies = accepted.mapNotNull { it.latencyMs }.sorted()
        val (wilsonLow, wilsonHigh) = wilsonInterval(firstTryCorrect, positiveSteps.size)
        val expectedToneTotal = positiveSteps.sumOf { it.expectedCount }
        val expectedToneDetected = positiveSteps.sumOf { step ->
            step.detectedSet.count { it in step.expectedSet }
        }

        return EvalMetrics(
            totalSteps = steps.size,
            positiveSteps = positiveSteps.size,
            decisions = accepted.size,
            noneDecisions = steps.size - accepted.size,
            firstTryCorrect = firstTryCorrect,
            firstTryCorrectRate = ratio(firstTryCorrect, positiveSteps.size),
            firstTryWilsonLow = wilsonLow,
            firstTryWilsonHigh = wilsonHigh,
            wrongDecisions = wrongSteps.size,
            wrongAttribution = wrongAttribution,
            wrongAttributionRate = ratio(wrongAttribution, wrongSteps.size),
            falseAdvance = falseAdvance,
            falseAdvanceEligible = eligibleFalseAdvance.size,
            falseAdvanceRate = ratio(falseAdvance, eligibleFalseAdvance.size),
            falseAdvancePerAllSteps = ratio(falseAdvance, steps.size),
            acceptedNoteDecisions = acceptedNoteSteps.size,
            octaveErrors = octaveErrors,
            octaveErrorRate = ratio(octaveErrors, acceptedNoteSteps.size),
            latencyP50Ms = percentile(latencies, 50.0),
            latencyP95Ms = percentile(latencies, 95.0),
            expectedToneTotal = expectedToneTotal,
            expectedToneDetected = expectedToneDetected,
            toneRecall = ratio(expectedToneDetected, expectedToneTotal)
        )
    }

    fun renderMarkdown(report: EvalReport): String = buildString {
        val m = report.metrics
        appendLine("# Keyvee detector evaluation")
        appendLine()
        appendLine("- Manifest: `${report.manifestPath}`")
        appendLine("- WAV sample rate: ${report.config.sampleRate} Hz")
        appendLine("- Clips: ${report.manifest.clips.size}")
        appendLine("- Steps: ${m.totalSteps}")
        appendLine()
        appendLine("## Overall")
        appendLine()
        appendLine("| Metric | Value |")
        appendLine("|---|---:|")
        appendLine("| Non-NONE decisions | ${m.decisions} / ${m.totalSteps} |")
        appendLine("| Misses (no non-NONE decision) | ${m.noneDecisions} |")
        appendLine(
            "| First-try correct (positive attempts) | ${m.firstTryCorrect} / ${m.positiveSteps} " +
                "(${percent(m.firstTryCorrectRate)}; Wilson 95% ${percent(m.firstTryWilsonLow)}-${percent(m.firstTryWilsonHigh)}) |"
        )
        appendLine(
            "| Chord-tone recall (positive attempts) | ${m.expectedToneDetected} / " +
                "${m.expectedToneTotal} (${percent(m.toneRecall)}) |"
        )
        appendLine(
            "| Wrong-note / silence / noise steps | ${m.totalSteps - m.positiveSteps} |"
        )
        appendLine(
            "| Wrong attribution (WRONG detected contains label set) | ${m.wrongAttribution} / " +
                "${m.wrongDecisions} WRONG decisions (${percent(m.wrongAttributionRate)}) |"
        )
        appendLine(
            "| False advances | ${m.falseAdvance} / ${m.falseAdvanceEligible} eligible " +
                "(${percent(m.falseAdvanceRate)}; ${percent(m.falseAdvancePerAllSteps)} of all steps) |"
        )
        appendLine(
            "| Octave errors | ${m.octaveErrors} / ${m.acceptedNoteDecisions} accepted note decisions " +
                "(${percent(m.octaveErrorRate)}) |"
        )
        appendLine(
            "| Latency p50 / p95 | ${millis(m.latencyP50Ms)} / ${millis(m.latencyP95Ms)} |"
        )
        appendLine()

        appendBreakdown(this, "Register", "register", report.breakdown.filter {
            it.dimension == "register"
        })
        appendBreakdown(this, "Condition", "condition", report.breakdown.filter {
            it.dimension == "condition"
        })
        appendBreakdown(this, "Dynamic", "dynamic", report.breakdown.filter {
            it.dimension == "dynamic"
        })
        appendBreakdown(this, "Kind", "kind", report.breakdown.filter {
            it.dimension == "kind"
        })
        appendBreakdown(this, "Chord size", "chord_size", report.breakdown.filter {
            it.dimension == "chord_size"
        })

        appendLine("## Failures")
        appendLine()
        if (report.failures.isEmpty()) {
            appendLine("None.")
        } else {
            appendLine(
                "| Clip | Step | Onset ms | Expected | Label | Decision | Detected | " +
                    "Missing | Extra | Latency ms | Reason |"
            )
            appendLine("|---|---:|---:|---|---|---|---|---|---|---:|---|")
            for (failure in report.failures) {
                appendLine(
                    "| ${escapeMarkdown(failure.clip.id)} | ${failure.stepIndex} | " +
                        "${format(failure.step.onsetMs)} | ${formatSet(failure.expectedNotes)} | " +
                        "${formatSet(failure.labelNotes)} | ${failure.decision.name.lowercase()} | " +
                        "${formatSet(failure.detectedNotes)} | ${formatSet(failure.missingNotes)} | " +
                        "${formatSet(failure.extraNotes)} | ${millis(failure.latencyMs)} | " +
                        "${escapeMarkdown(failure.failureReason ?: "")} |"
                )
            }
        }
        appendLine()

        appendLine("## Positive attempts with extra notes")
        appendLine()
        if (report.extraNotePositives.isEmpty()) {
            appendLine("None.")
        } else {
            appendLine(
                "| Clip | Step | Expected | Label | Decision | Detected | Missing | Extra |"
            )
            appendLine("|---|---:|---|---|---|---|---|---|")
            for (attempt in report.extraNotePositives) {
                appendLine(
                    "| ${escapeMarkdown(attempt.clip.id)} | ${attempt.stepIndex} | " +
                        "${formatSet(attempt.expectedNotes)} | ${formatSet(attempt.labelNotes)} | " +
                        "${attempt.decision.name.lowercase()} | ${formatSet(attempt.detectedNotes)} | " +
                        "${formatSet(attempt.missingNotes)} | ${formatSet(attempt.extraNotes)} |"
                )
            }
        }
        appendLine()

        appendLine("## Wrong-note and no-note attempts")
        appendLine()
        if (report.negativeAttempts.isEmpty()) {
            appendLine("None.")
        } else {
            appendLine(
                "| Clip | Step | Expected | Label | Decision | Detected | Missing | Extra | False advance |"
            )
            appendLine("|---|---:|---|---|---|---|---|---|---|")
            for (attempt in report.negativeAttempts) {
                appendLine(
                    "| ${escapeMarkdown(attempt.clip.id)} | ${attempt.stepIndex} | " +
                        "${formatSet(attempt.expectedNotes)} | ${formatSet(attempt.labelNotes)} | " +
                        "${attempt.decision.name.lowercase()} | ${formatSet(attempt.detectedNotes)} | " +
                        "${formatSet(attempt.missingNotes)} | ${formatSet(attempt.extraNotes)} | " +
                        "${if (attempt.falseAdvance) "YES" else "no"} |"
                )
            }
        }
        appendLine()
    }

    fun writeMarkdown(path: Path, report: EvalReport) {
        path.toAbsolutePath().parent?.let { Files.createDirectories(it) }
        Files.writeString(path, renderMarkdown(report))
    }

    fun writeCsv(path: Path, report: EvalReport) {
        path.toAbsolutePath().parent?.let { Files.createDirectories(it) }
        val lines = ArrayList<String>()
        lines += listOf(
            "clip_id",
            "condition",
            "dynamic",
            "kind",
            "step_index",
            "onset_ms",
            "expected_midi",
            "label_midi",
            "decision",
            "detected_midi",
            "first_try_correct",
            "false_advance",
            "wrong_attribution",
            "octave_error",
            "latency_ms",
            "failure_reason",
            "expected_midis",
            "label_midis",
            "detected_midis",
            "missing_midis",
            "extra_midis",
            "expected_count",
            "detected_count"
        ).joinToString(",")
        for (step in report.steps) {
            lines += listOf(
                step.clip.id,
                step.clip.condition,
                step.clip.dynamics,
                step.clip.kind,
                step.stepIndex.toString(),
                format(step.step.onsetMs),
                step.step.expectedMidi.toString(),
                step.step.labelMidi.toString(),
                step.decision.name.lowercase(),
                (step.event?.detectedMidi ?: step.detectedNotes.firstOrNull())?.toString() ?: "",
                step.firstTryCorrect.toString(),
                step.falseAdvance.toString(),
                step.wrongAttribution.toString(),
                step.octaveError.toString(),
                step.latencyMs?.let { format(it) } ?: "",
                step.failureReason ?: "",
                formatSet(step.expectedNotes),
                formatSet(step.labelNotes),
                formatSet(step.detectedNotes),
                formatSet(step.missingNotes),
                formatSet(step.extraNotes),
                step.expectedCount.toString(),
                step.detectedCount.toString()
            ).joinToString(",") { csvEscape(it) }
        }
        Files.writeString(path, lines.joinToString("\n", postfix = "\n"))
    }

    private fun buildBreakdown(steps: List<StepEvaluation>): List<BreakdownRow> {
        val rows = ArrayList<BreakdownRow>()
        addGroup(rows, steps, "register", registerOrder) { step ->
            if (step.noNoteCondition) null else step.labelNotes.minOrNull()?.let(::registerFor)
        }
        addGroup(rows, steps, "condition", conditionOrder) { it.clip.condition }
        addGroup(rows, steps, "dynamic", dynamicOrder) { it.clip.dynamics }
        addGroup(rows, steps, "kind", kindOrder) { it.clip.kind }
        addGroup(rows, steps, "chord_size", chordSizeOrder) { chordSizeFor(it.chordSize) }
        return rows
    }

    private fun addGroup(
        rows: MutableList<BreakdownRow>,
        steps: List<StepEvaluation>,
        dimension: String,
        knownOrder: List<String>,
        key: (StepEvaluation) -> String?
    ) {
        val groups = steps.groupBy { key(it) }.filterKeys { it != null }
        val orderedKeys = LinkedHashSet<String>()
        orderedKeys += knownOrder.filter { it in groups.keys }
        orderedKeys += groups.keys.filterNotNull().sorted()
        for (group in orderedKeys) {
            val groupSteps = groups[group] ?: continue
            rows += BreakdownRow(dimension, group, metricsFor(groupSteps))
        }
    }

    private fun appendBreakdown(
        output: StringBuilder,
        title: String,
        dimension: String,
        rows: List<BreakdownRow>
    ) {
        output.appendLine("### By $title")
        output.appendLine()
        if (rows.isEmpty()) {
            output.appendLine("No data.")
            output.appendLine()
            return
        }
        output.appendLine(
            "| $title | Steps | Decisions | First-try correct | Tone recall | " +
                "False advance | Octave | p95 latency |"
        )
        output.appendLine("|---|---:|---:|---:|---:|---:|---:|---:|")
        for (row in rows) {
            val m = row.metrics
            output.appendLine(
                "| ${escapeMarkdown(row.label)} | ${m.totalSteps} | ${m.decisions} | " +
                    "${percent(m.firstTryCorrectRate)} (${m.firstTryCorrect}/${m.positiveSteps}) | " +
                    "${percent(m.toneRecall)} (${m.expectedToneDetected}/${m.expectedToneTotal}) | " +
                    "${percent(m.falseAdvanceRate)} (${m.falseAdvance}/${m.falseAdvanceEligible}) | " +
                    "${percent(m.octaveErrorRate)} (${m.octaveErrors}/${m.acceptedNoteDecisions}) | " +
                    "${millis(m.latencyP95Ms)} |"
            )
        }
        output.appendLine()
    }

    private fun chordSizeFor(expectedCount: Int): String = when {
        expectedCount <= 1 -> "1"
        expectedCount == 2 -> "2"
        expectedCount <= 4 -> "3-4"
        else -> "5+"
    }

    private fun registerFor(midi: Int): String = when {
        midi < 48 -> "C2-C3"
        midi < 60 -> "C3-C4"
        midi < 72 -> "C4-C5"
        midi < 84 -> "C5-C6"
        else -> "C6+"
    }

    private fun ratio(numerator: Int, denominator: Int): Double =
        if (denominator == 0) 0.0 else numerator.toDouble() / denominator

    fun percentile(sortedValues: List<Double>, percentile: Double): Double? {
        if (sortedValues.isEmpty()) return null
        if (sortedValues.size == 1) return sortedValues.first()
        val rank = (percentile / 100.0).coerceIn(0.0, 1.0) * (sortedValues.size - 1)
        val lower = rank.toInt()
        val upper = minOf(lower + 1, sortedValues.lastIndex)
        val fraction = rank - lower
        return sortedValues[lower] + (sortedValues[upper] - sortedValues[lower]) * fraction
    }

    private fun wilsonInterval(successes: Int, total: Int): Pair<Double, Double> {
        if (total == 0) return 0.0 to 0.0
        val z = 1.959963984540054
        val p = successes.toDouble() / total
        val z2 = z * z
        val denominator = 1.0 + z2 / total
        val centre = (p + z2 / (2.0 * total)) / denominator
        val margin = z * sqrt(
            (p * (1.0 - p) + z2 / (4.0 * total)) / total
        ) / denominator
        return max(0.0, centre - margin) to minOf(1.0, centre + margin)
    }

    private fun formatSet(notes: Collection<Int>): String =
        notes.joinToString(separator = ", ", prefix = "[", postfix = "]")

    private fun percent(value: Double): String = String.format(java.util.Locale.ROOT, "%.1f%%", value * 100.0)

    private fun millis(value: Double?): String =
        if (value == null) "-" else String.format(java.util.Locale.ROOT, "%.1f", value)

    private fun format(value: Double): String =
        String.format(java.util.Locale.ROOT, "%.3f", value)

    private fun escapeMarkdown(value: String): String = value.replace("|", "\\|")

    private fun csvEscape(value: String): String {
        if (value.none { it == ',' || it == '"' || it == '\n' || it == '\r' }) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }
}
