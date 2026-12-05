package com.keyvee.cli

import com.keyvee.detector.engine.DetectorConfig
import java.io.PrintStream
import java.nio.file.Path
import java.util.Locale

object BenchCommand {
    fun run(
        wavPath: Path,
        repeat: Int,
        out: PrintStream = System.out
    ) {
        require(repeat > 0) { "--repeat must be positive" }
        val config = DetectorConfig()

        val loadStart = System.nanoTime()
        val wav = WavIo.read(wavPath, config.sampleRate)
        val loadMs = (System.nanoTime() - loadStart) / 1_000_000.0
        val audioSeconds = wav.samples.size.toDouble() / wav.sampleRate

        val timesMs = DoubleArray(repeat)
        var eventCount = 0
        for (iteration in 0 until repeat) {
            val start = System.nanoTime()
            val result = Replay.replay(wav, emptyList(), config)
            timesMs[iteration] = (System.nanoTime() - start) / 1_000_000.0
            eventCount += result.events.size
        }

        val sorted = timesMs.sorted()
        val totalMs = timesMs.sum()
        val meanMs = totalMs / repeat
        val p95 = Evaluator.percentile(sorted, 95.0) ?: 0.0
        val totalAudioSeconds = audioSeconds * repeat
        val realtimeFactor = if (totalAudioSeconds > 0) {
            (totalMs / 1_000.0) / totalAudioSeconds
        } else {
            Double.POSITIVE_INFINITY
        }
        val msPerAudioSecond = if (audioSeconds > 0) meanMs / audioSeconds else Double.POSITIVE_INFINITY

        out.println("WAV: ${wavPath.toAbsolutePath().normalize()}")
        out.println(
            "Audio: ${format(audioSeconds)} s (${wav.samples.size} samples @ ${wav.sampleRate} Hz)"
        )
        out.println("WAV load: ${format(loadMs)} ms (excluded from processing timings)")
        out.println("Replays: $repeat (fresh engine per replay)")
        out.println(
            "Processing: mean ${format(meanMs)} ms, p95 ${format(p95)} ms, " +
                "min ${format(sorted.first())} ms, max ${format(sorted.last())} ms"
        )
        out.println(
            "Real-time factor: ${format(realtimeFactor)}x " +
                "(processing seconds per audio second)"
        )
        out.println(
            "Realtime speed: ${if (realtimeFactor > 0) format(1.0 / realtimeFactor) else "inf"}x"
        )
        out.println("Throughput: ${format(msPerAudioSecond)} ms per audio-second")
        out.println("Events: $eventCount total (${format(eventCount.toDouble() / repeat)} per replay)")
    }

    private fun format(value: Double): String =
        String.format(Locale.ROOT, "%.3f", value)
}
