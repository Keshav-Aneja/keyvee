package com.keyvee.cli

import java.io.PrintStream
import java.nio.file.Path
import java.util.Locale
import kotlin.math.log10

object SummaryCommand {
    fun run(wavPath: Path, out: PrintStream = System.out) {
        val info = WavIo.info(wavPath)
        val audio = WavIo.readNative(wavPath)
        val rms = WavIo.rms(audio.samples)
        val rmsDb = if (rms > 0.0) 20.0 * log10(rms) else Double.NEGATIVE_INFINITY

        out.println("File: ${wavPath.toAbsolutePath().normalize()}")
        out.println("Sample rate: ${info.sampleRate} Hz")
        out.println("Channels: ${info.channels}")
        out.println("Duration: ${String.format(Locale.ROOT, "%.3f", info.durationSeconds)} s")
        out.println("Samples: ${info.frameCount} frames (${info.bitsPerSample}-bit)")
        out.println(
            "RMS: ${String.format(Locale.ROOT, "%.6f", rms)} " +
                "(${if (rmsDb.isFinite()) String.format(Locale.ROOT, "%.2f", rmsDb) else "-inf"} dBFS)"
        )
    }
}
