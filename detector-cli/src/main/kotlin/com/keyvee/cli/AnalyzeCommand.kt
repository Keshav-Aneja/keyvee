package com.keyvee.cli

import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectionEvent
import com.keyvee.detector.engine.DetectorConfig
import kotlinx.serialization.Serializable
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

@Serializable
data class AnalyzeLog(
    val wav: String,
    val expectedMidi: Int,
    val labelMidi: Int,
    val onsetMs: Double,
    val sampleRate: Int,
    val audioDurationMs: Double,
    val events: List<AnalyzeEventLog>,
    val expectedMidis: List<Int> = emptyList(),
    val labelMidis: List<Int> = emptyList()
)

@Serializable
data class AnalyzeEventLog(
    val tMs: Double,
    val onsetTimeMs: Double,
    val expectedMidi: Int,
    val detectedMidi: Int?,
    val decision: String,
    val latencyMs: Double,
    val onset: Boolean = true,
    val onsetFlux: Double,
    val rmsDb: Double,
    val noiseFloorDb: Double,
    val expectedScoreDb: Double,
    val bestScoreDb: Double,
    val expectedCoverage: Double,
    val bestCoverage: Double,
    val expectedExplained: Double,
    val bestExplained: Double,
    val expectedRank: Double,
    val bestRank: Double,
    val frameSize: Int,
    val inharmonicityB: Double,
    val tuningCents: Double,
    val label: String,
    val scores: List<AnalyzeScoreLog>,
    val expectedMidis: List<Int> = emptyList(),
    val labelMidis: List<Int> = emptyList(),
    val detectedMidis: List<Int> = emptyList(),
    val missingMidis: List<Int> = emptyList(),
    val extraMidis: List<Int> = emptyList()
)

@Serializable
data class AnalyzeScoreLog(
    val midi: Int,
    val harmonicDb: Double,
    val coverage: Double,
    val explained: Double,
    val rank: Double,
    val earlyCoverage: Double = 0.0
)

object AnalyzeCommand {
    fun run(
        wavPath: Path,
        expectedMidi: Int,
        labelMidi: Int,
        onsetMs: Double,
        jsonPath: Path?,
        out: PrintStream = System.out
    ) {
        run(
            wavPath = wavPath,
            expectedMidis = intArrayOf(expectedMidi),
            labelMidis = intArrayOf(labelMidi),
            onsetMs = onsetMs,
            jsonPath = jsonPath,
            out = out
        )
    }

    fun run(
        wavPath: Path,
        expectedMidis: IntArray,
        labelMidis: IntArray,
        onsetMs: Double,
        jsonPath: Path?,
        out: PrintStream = System.out
    ) {
        val expectedNotes = normalizeNotes(expectedMidis, "--expected")
        val labelNotes = normalizeNotes(labelMidis, "--label")
        val config = DetectorConfig()
        val wav = WavIo.read(wavPath, config.sampleRate)
        val step = ManifestStep(
            expectedMidi = expectedNotes.first(),
            labelMidi = labelNotes.first(),
            onsetMs = onsetMs,
            expectedMidis = expectedNotes,
            labelMidis = labelNotes
        )
        val replay = Replay.replay(wav, listOf(step), config)

        out.println("WAV: ${wavPath.toAbsolutePath().normalize()}")
        out.println(
            "Audio: ${format(replay.audioDurationMs)} ms @ ${wav.sampleRate} Hz; " +
                "expected=${formatSet(expectedNotes)} label=${formatSet(labelNotes)} " +
                "onset=${format(onsetMs)} ms"
        )
        out.println("Events: ${replay.events.size}")
        for ((index, event) in replay.events.withIndex()) {
            printEvent(out, index + 1, event, step)
        }
        if (replay.events.isEmpty()) out.println("  (none emitted)")

        if (jsonPath != null) {
            val log = AnalyzeLog(
                wav = wavPath.toAbsolutePath().normalize().toString(),
                expectedMidi = expectedNotes.first(),
                labelMidi = labelNotes.first(),
                expectedMidis = expectedNotes,
                labelMidis = labelNotes,
                onsetMs = onsetMs,
                sampleRate = wav.sampleRate,
                audioDurationMs = replay.audioDurationMs,
                events = replay.events.map { it.toLog(step) }
            )
            jsonPath.toAbsolutePath().parent?.let { Files.createDirectories(it) }
            Files.writeString(jsonPath, ManifestIo.json.encodeToString(log))
            out.println("JSON: ${jsonPath.toAbsolutePath().normalize()}")
        }
    }

    fun run(
        wavPath: Path,
        expectedMidis: List<Int>,
        labelMidis: List<Int>,
        onsetMs: Double,
        jsonPath: Path?,
        out: PrintStream = System.out
    ) {
        run(
            wavPath = wavPath,
            expectedMidis = expectedMidis.toIntArray(),
            labelMidis = labelMidis.toIntArray(),
            onsetMs = onsetMs,
            jsonPath = jsonPath,
            out = out
        )
    }

    private fun printEvent(
        out: PrintStream,
        index: Int,
        event: DetectionEvent,
        step: ManifestStep
    ) {
        val expected = event.expectedNotes()
        val detected = event.detectedNotes()
        val expectedSet = expected.toSet()
        val detectedSet = detected.toSet()
        val missing = expected.filterNot { it in detectedSet }
        val extra = detected.filterNot { it in expectedSet }
        out.println(
            "[$index] t=${format(event.decisionTimeMs)} ms onset=${format(event.onsetTimeMs)} ms " +
                "decision=${event.decision.name} expected=${event.expectedMidi} " +
                "detected=${event.detectedMidi ?: "-"} latency=${format(event.latencyMs)} ms " +
                "label=${event.labelFor(step)}"
        )
        out.println(
            "    expectedMidis=${formatSet(expected)} labelMidis=${formatSet(step.labelNotes().toList())} " +
                "detectedMidis=${formatSet(detected)} missingMidis=${formatSet(missing)} " +
                "extraMidis=${formatSet(extra)}"
        )
        val f = event.features
        out.println(
            "    frame=${f.frameSize} rms=${format(f.rmsDb)} dB noise=${format(f.noiseFloorDb)} dB " +
                "flux=${format(f.onsetFlux)} tuning=${format(f.tuningCents)} cents " +
                "B=${format(f.inharmonicityB)}"
        )
        out.println(
            "    expected/best score=${format(f.expectedScoreDb)}/${format(f.bestScoreDb)} dB " +
                "coverage=${format(f.expectedCoverage)}/${format(f.bestCoverage)} " +
                "explained=${format(f.expectedExplained)}/${format(f.bestExplained)} " +
                "rank=${format(f.expectedRank)}/${format(f.bestRank)}"
        )

        val selected = LinkedHashMap<Int, com.keyvee.detector.engine.NoteScore>()
        for (score in event.scores.sortedByDescending { it.rank }.take(5)) {
            selected[score.midi] = score
        }
        for (midi in expected) {
            event.scores.firstOrNull { it.midi == midi }?.let {
                selected[it.midi] = it
            }
        }
        if (selected.isEmpty()) {
            out.println("    scores: (empty)")
        } else {
            out.println("    scores (top 5 plus expected):")
            for (score in selected.values) {
                val marker = if (score.midi in expectedSet) " expected" else ""
                out.println(
                    "      midi=${score.midi}$marker harmonic=${format(score.harmonicDb)} dB " +
                        "coverage=${format(score.coverage)} explained=${format(score.explained)} " +
                        "early=${format(score.earlyCoverage)} rank=${format(score.rank)}"
                )
            }
        }
    }

    private fun DetectionEvent.toLog(step: ManifestStep): AnalyzeEventLog {
        val f = features
        val expected = expectedNotes()
        val detected = detectedNotes()
        val expectedSet = expected.toSet()
        val missing = expectedSet.filterNot(detected.toSet()::contains)
        val extra = detected.filterNot(expectedSet::contains)
        return AnalyzeEventLog(
            tMs = decisionTimeMs,
            onsetTimeMs = onsetTimeMs,
            expectedMidi = expectedMidi,
            detectedMidi = detectedMidi,
            expectedMidis = expected,
            labelMidis = step.labelNotes().toList(),
            detectedMidis = detected,
            missingMidis = missing,
            extraMidis = extra,
            decision = decision.name.lowercase(),
            latencyMs = latencyMs,
            onsetFlux = f.onsetFlux,
            rmsDb = f.rmsDb,
            noiseFloorDb = f.noiseFloorDb,
            expectedScoreDb = f.expectedScoreDb,
            bestScoreDb = f.bestScoreDb,
            expectedCoverage = f.expectedCoverage,
            bestCoverage = f.bestCoverage,
            expectedExplained = f.expectedExplained,
            bestExplained = f.bestExplained,
            expectedRank = f.expectedRank,
            bestRank = f.bestRank,
            frameSize = f.frameSize,
            inharmonicityB = f.inharmonicityB,
            tuningCents = f.tuningCents,
            label = labelFor(step),
            scores = scores.map {
                AnalyzeScoreLog(
                    midi = it.midi,
                    harmonicDb = it.harmonicDb,
                    coverage = it.coverage,
                    explained = it.explained,
                    rank = it.rank,
                    earlyCoverage = it.earlyCoverage
                )
            }
        )
    }

    private fun DetectionEvent.expectedNotes(): List<Int> =
        expectedMidis.ifEmpty { listOf(expectedMidi) }

    private fun DetectionEvent.detectedNotes(): List<Int> =
        detectedMidis.ifEmpty { detectedMidi?.let(::listOf) ?: emptyList() }

    private fun DetectionEvent.labelFor(step: ManifestStep): String {
        val expected = expectedNotes().toSet()
        val label = step.labelNotes().toSet()
        val detected = detectedNotes().toSet()
        return when {
            decision == Decision.NONE -> "none"
            decision == Decision.CORRECT &&
                expected == label &&
                detected.containsAll(expected) -> "correct"
            decision == Decision.WRONG && detected.containsAll(label) -> "wrong"
            else -> "wrong-name"
        }
    }

    private fun normalizeNotes(notes: IntArray, option: String): List<Int> {
        val values = notes.toList()
        require(values.isNotEmpty()) { "$option must contain at least one MIDI value" }
        require(values.size <= ManifestStep.MAX_NOTES) {
            "$option may contain at most ${ManifestStep.MAX_NOTES} notes"
        }
        require(values.all { it in 0..127 }) {
            "$option values must be MIDI values in 0..127"
        }
        return values.distinct().sorted()
    }

    private fun formatSet(notes: Collection<Int>): String =
        notes.joinToString(separator = ", ", prefix = "[", postfix = "]")

    private fun format(value: Double): String =
        String.format(Locale.ROOT, "%.3f", value)
}
