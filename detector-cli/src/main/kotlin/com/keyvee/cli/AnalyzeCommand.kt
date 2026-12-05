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
    val events: List<AnalyzeEventLog>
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
    val scores: List<AnalyzeScoreLog>
)

@Serializable
data class AnalyzeScoreLog(
    val midi: Int,
    val harmonicDb: Double,
    val coverage: Double,
    val explained: Double,
    val rank: Double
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
        val config = DetectorConfig()
        val wav = WavIo.read(wavPath, config.sampleRate)
        val step = ManifestStep(expectedMidi, labelMidi, onsetMs)
        val replay = Replay.replay(wav, listOf(step), config)

        out.println("WAV: ${wavPath.toAbsolutePath().normalize()}")
        out.println(
            "Audio: ${format(replay.audioDurationMs)} ms @ ${wav.sampleRate} Hz; " +
                "expected=$expectedMidi label=$labelMidi onset=${format(onsetMs)} ms"
        )
        out.println("Events: ${replay.events.size}")
        for ((index, event) in replay.events.withIndex()) {
            printEvent(out, index + 1, event, labelMidi)
        }
        if (replay.events.isEmpty()) out.println("  (none emitted)")

        if (jsonPath != null) {
            val log = AnalyzeLog(
                wav = wavPath.toAbsolutePath().normalize().toString(),
                expectedMidi = expectedMidi,
                labelMidi = labelMidi,
                onsetMs = onsetMs,
                sampleRate = wav.sampleRate,
                audioDurationMs = replay.audioDurationMs,
                events = replay.events.map { it.toLog(labelMidi) }
            )
            jsonPath.toAbsolutePath().parent?.let { Files.createDirectories(it) }
            Files.writeString(jsonPath, ManifestIo.json.encodeToString(log))
            out.println("JSON: ${jsonPath.toAbsolutePath().normalize()}")
        }
    }

    private fun printEvent(
        out: PrintStream,
        index: Int,
        event: DetectionEvent,
        labelMidi: Int
    ) {
        out.println(
            "[$index] t=${format(event.decisionTimeMs)} ms onset=${format(event.onsetTimeMs)} ms " +
                "decision=${event.decision.name} expected=${event.expectedMidi} " +
                "detected=${event.detectedMidi ?: "-"} latency=${format(event.latencyMs)} ms " +
                "label=${event.toLog(labelMidi).label}"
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
        event.scores.firstOrNull { it.midi == event.expectedMidi }?.let {
            selected[it.midi] = it
        }
        if (selected.isEmpty()) {
            out.println("    scores: (empty)")
        } else {
            out.println("    scores (top 5 plus expected):")
            for (score in selected.values) {
                val marker = if (score.midi == event.expectedMidi) " expected" else ""
                out.println(
                    "      midi=${score.midi}$marker harmonic=${format(score.harmonicDb)} dB " +
                        "coverage=${format(score.coverage)} explained=${format(score.explained)} " +
                        "rank=${format(score.rank)}"
                )
            }
        }
    }

    private fun DetectionEvent.toLog(labelMidi: Int): AnalyzeEventLog {
        val f = features
        return AnalyzeEventLog(
            tMs = decisionTimeMs,
            onsetTimeMs = onsetTimeMs,
            expectedMidi = expectedMidi,
            detectedMidi = detectedMidi,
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
            label = labelFor(this, labelMidi),
            scores = scores.map {
                AnalyzeScoreLog(
                    midi = it.midi,
                    harmonicDb = it.harmonicDb,
                    coverage = it.coverage,
                    explained = it.explained,
                    rank = it.rank
                )
            }
        )
    }

    private fun labelFor(event: DetectionEvent, labelMidi: Int): String = when {
        event.decision == Decision.NONE -> "none"
        event.decision == Decision.CORRECT &&
            event.detectedMidi == event.expectedMidi &&
            event.expectedMidi == labelMidi -> "correct"
        event.decision == Decision.WRONG && event.detectedMidi == labelMidi -> "wrong"
        else -> "wrong-name"
    }

    private fun format(value: Double): String =
        String.format(Locale.ROOT, "%.3f", value)
}
