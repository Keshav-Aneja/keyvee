package com.keyvee.cli

import java.io.BufferedOutputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class WavData(
    val sampleRate: Int,
    val samples: FloatArray
)

data class WavInfo(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val formatTag: Int,
    val frameCount: Long
) {
    val durationSeconds: Double
        get() = frameCount.toDouble() / sampleRate
}

/**
 * Minimal RIFF/WAVE I/O used by the workbench.
 *
 * Reading supports 16-bit integer PCM and 32-bit IEEE float PCM with one or
 * more channels. Channels are downmixed to mono. If [targetSampleRate] is set,
 * the mono stream is linearly resampled to that rate.
 */
object WavIo {
    const val DEFAULT_SAMPLE_RATE = 48_000

    fun read(path: Path, targetSampleRate: Int? = DEFAULT_SAMPLE_RATE): WavData {
        val parsed = parse(path)
        var samples = parsed.monoSamples
        val sourceRate = parsed.info.sampleRate
        if (targetSampleRate != null && targetSampleRate != sourceRate) {
            samples = resample(samples, sourceRate, targetSampleRate)
        }
        return WavData(targetSampleRate ?: sourceRate, samples)
    }

    fun readNative(path: Path): WavData = read(path, targetSampleRate = null)

    fun info(path: Path): WavInfo = parse(path).info

    fun write(path: Path, data: WavData) {
        require(data.sampleRate > 0) { "sampleRate must be positive" }
        val sampleCount = data.samples.size
        val dataBytes = Math.multiplyExact(sampleCount, 2)
        val fileBytes = 44L + dataBytes
        require(fileBytes <= Int.MAX_VALUE) { "WAV is too large for a RIFF file" }

        path.toAbsolutePath().parent?.let { Files.createDirectories(it) }
        BufferedOutputStream(Files.newOutputStream(path), 64 * 1024).use { out ->
            out.write(ascii("RIFF"))
            out.writeLeInt(36 + dataBytes)
            out.write(ascii("WAVE"))
            out.write(ascii("fmt "))
            out.writeLeInt(16)
            out.writeLeShort(1) // PCM
            out.writeLeShort(1) // mono
            out.writeLeInt(data.sampleRate)
            out.writeLeInt(data.sampleRate * 2)
            out.writeLeShort(2)
            out.writeLeShort(16)
            out.write(ascii("data"))
            out.writeLeInt(dataBytes)

            val bytes = ByteArray(32 * 1024)
            var sampleIndex = 0
            while (sampleIndex < sampleCount) {
                val count = minOf(bytes.size / 2, sampleCount - sampleIndex)
                for (i in 0 until count) {
                    var value = data.samples[sampleIndex + i]
                    if (value.isNaN()) value = 0f
                    value = value.coerceIn(-1f, 1f)
                    val quantized = (value * 32_768f).roundToInt().coerceIn(-32_768, 32_767)
                    val byteIndex = i * 2
                    bytes[byteIndex] = (quantized and 0xff).toByte()
                    bytes[byteIndex + 1] = ((quantized shr 8) and 0xff).toByte()
                }
                out.write(bytes, 0, count * 2)
                sampleIndex += count
            }
        }
    }

    fun resample(samples: FloatArray, sourceRate: Int, targetRate: Int): FloatArray {
        require(sourceRate > 0 && targetRate > 0)
        if (samples.isEmpty() || sourceRate == targetRate) return samples.copyOf()

        val outputLength = max(
            1,
            (samples.size.toDouble() * targetRate / sourceRate).roundToInt()
        )
        val output = FloatArray(outputLength)
        val step = sourceRate.toDouble() / targetRate
        for (i in output.indices) {
            val sourcePosition = i * step
            val left = sourcePosition.toInt().coerceIn(0, samples.lastIndex)
            val right = minOf(left + 1, samples.lastIndex)
            val fraction = (sourcePosition - left).toFloat()
            output[i] = samples[left] + (samples[right] - samples[left]) * fraction
        }
        return output
    }

    fun rms(samples: FloatArray): Double {
        if (samples.isEmpty()) return 0.0
        var sumSquares = 0.0
        for (sample in samples) {
            val value = sample.toDouble()
            sumSquares += value * value
        }
        return sqrt(sumSquares / samples.size)
    }

    private data class Fmt(
        val formatTag: Int,
        val channels: Int,
        val sampleRate: Int,
        val blockAlign: Int,
        val bitsPerSample: Int
    )

    private data class ParsedWav(
        val info: WavInfo,
        val monoSamples: FloatArray
    )

    private fun parse(path: Path): ParsedWav {
        val bytes = Files.readAllBytes(path)
        require(bytes.size >= 12) { "Not a WAV file (too short): $path" }
        require(readAscii(bytes, 0, 4) == "RIFF") { "Missing RIFF header: $path" }
        require(readAscii(bytes, 8, 4) == "WAVE") { "Missing WAVE header: $path" }

        var position = 12
        var fmt: Fmt? = null
        var dataOffset = -1
        var dataSize = -1

        while (position + 8 <= bytes.size) {
            val chunkId = readAscii(bytes, position, 4)
            val chunkSize = readLeInt(bytes, position + 4)
            require(chunkSize >= 0) { "Invalid chunk size in $path" }
            val contentStart = position + 8
            val contentEnd = contentStart.toLong() + chunkSize
            require(contentEnd <= bytes.size.toLong()) { "Truncated '$chunkId' chunk in $path" }

            when (chunkId) {
                "fmt " -> {
                    require(chunkSize >= 16) { "Invalid fmt chunk in $path" }
                    var formatTag = readLeShort(bytes, contentStart)
                    val channels = readLeShort(bytes, contentStart + 2)
                    val sampleRate = readLeInt(bytes, contentStart + 4)
                    val blockAlign = readLeShort(bytes, contentStart + 12)
                    val bitsPerSample = readLeShort(bytes, contentStart + 14)

                    // WAVE_FORMAT_EXTENSIBLE stores the actual format in the GUID.
                    if (formatTag == 0xFFFE && chunkSize >= 40) {
                        formatTag = readLeShort(bytes, contentStart + 24)
                    }

                    require(channels > 0) { "Invalid channel count in $path" }
                    require(sampleRate > 0) { "Invalid sample rate in $path" }
                    require(blockAlign > 0) { "Invalid block alignment in $path" }
                    fmt = Fmt(formatTag, channels, sampleRate, blockAlign, bitsPerSample)
                }

                "data" -> {
                    dataOffset = contentStart
                    dataSize = chunkSize
                }
            }

            val next = contentStart.toLong() + chunkSize + (chunkSize and 1)
            require(next <= Int.MAX_VALUE) { "WAV chunk offset is too large: $path" }
            position = next.toInt()
        }

        val format = requireNotNull(fmt) { "WAV has no fmt chunk: $path" }
        require(dataOffset >= 0 && dataSize >= 0) { "WAV has no data chunk: $path" }
        require(
            (format.formatTag == 1 && format.bitsPerSample == 16) ||
                (format.formatTag == 3 && format.bitsPerSample == 32)
        ) {
            "Unsupported WAV format (tag=${format.formatTag}, bits=${format.bitsPerSample}): $path"
        }

        val expectedBlockAlign = format.channels * format.bitsPerSample / 8
        val blockAlign = if (format.blockAlign > 0) format.blockAlign else expectedBlockAlign
        require(blockAlign >= expectedBlockAlign) {
            "Invalid block alignment ${format.blockAlign} for ${format.bitsPerSample}-bit, " +
                "${format.channels}-channel audio: $path"
        }

        val frameCount = dataSize / blockAlign
        val mono = FloatArray(frameCount)
        val bytesPerSample = format.bitsPerSample / 8
        val channelCount = format.channels
        var frameOffset = dataOffset

        when {
            format.formatTag == 1 -> {
                for (frame in 0 until frameCount) {
                    var sum = 0.0
                    for (channel in 0 until channelCount) {
                        val offset = frameOffset + channel * bytesPerSample
                        val value = readLeShort(bytes, offset).toShort().toInt()
                        sum += value / 32_768.0
                    }
                    mono[frame] = (sum / channelCount).toFloat()
                    frameOffset += blockAlign
                }
            }

            format.formatTag == 3 -> {
                for (frame in 0 until frameCount) {
                    var sum = 0.0
                    for (channel in 0 until channelCount) {
                        val offset = frameOffset + channel * bytesPerSample
                        val bits = readLeInt(bytes, offset)
                        sum += Float.fromBits(bits).toDouble()
                    }
                    mono[frame] = (sum / channelCount).toFloat()
                    frameOffset += blockAlign
                }
            }
        }

        return ParsedWav(
            info = WavInfo(
                sampleRate = format.sampleRate,
                channels = format.channels,
                bitsPerSample = format.bitsPerSample,
                formatTag = format.formatTag,
                frameCount = frameCount.toLong()
            ),
            monoSamples = mono
        )
    }

    private fun readAscii(bytes: ByteArray, offset: Int, length: Int): String =
        String(bytes, offset, length, Charsets.US_ASCII)

    private fun readLeShort(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)

    private fun readLeInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)

    private fun ascii(value: String): ByteArray = value.toByteArray(Charsets.US_ASCII)

    private fun BufferedOutputStream.writeLeShort(value: Int) {
        write(value and 0xff)
        write((value shr 8) and 0xff)
    }

    private fun BufferedOutputStream.writeLeInt(value: Int) {
        write(value and 0xff)
        write((value shr 8) and 0xff)
        write((value shr 16) and 0xff)
        write((value shr 24) and 0xff)
    }

    /**
     * Absolute-peak normalization helper used by the synthetic corpus. It never
     * amplifies a stream; it only attenuates peaks above [ceiling].
     */
    fun limitPeak(samples: FloatArray, ceiling: Float = 0.95f) {
        var peak = 0f
        for (sample in samples) {
            val magnitude = abs(sample)
            if (magnitude > peak) peak = magnitude
        }
        if (peak > ceiling && peak > 0f) {
            val scale = ceiling / peak
            for (i in samples.indices) samples[i] *= scale
        }
    }
}
