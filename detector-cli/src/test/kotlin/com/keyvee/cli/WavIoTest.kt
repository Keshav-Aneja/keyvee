package com.keyvee.cli

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class WavIoTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `write then read preserves mono samples`() {
        val source = WavData(
            sampleRate = 48_000,
            samples = floatArrayOf(0f, 0.25f, -0.5f, 1f, -1f, 0.001f, -0.001f)
        )
        val path = tempDir.resolve("round-trip.wav")

        WavIo.write(path, source)
        val actual = WavIo.read(path, targetSampleRate = 48_000)

        assertEquals(source.sampleRate, actual.sampleRate)
        assertEquals(source.samples.size, actual.samples.size)
        for (i in source.samples.indices) {
            // Full-scale +1.0 maps to 32767 with symmetric 16-bit PCM.
            assertEquals(source.samples[i], actual.samples[i], 1f / 32_768f + 1e-7f)
        }
    }

    @Test
    fun `stereo input is downmixed to mono`() {
        val path = tempDir.resolve("stereo.wav")
        writePcm16(
            path = path,
            sampleRate = 44_100,
            channels = 2,
            interleaved = floatArrayOf(
                0.5f, 0f,
                -0.25f, 0.25f,
                0.1f, 0.3f
            )
        )

        val info = WavIo.info(path)
        val actual = WavIo.read(path, targetSampleRate = null)

        assertEquals(44_100, info.sampleRate)
        assertEquals(2, info.channels)
        assertEquals(3, info.frameCount)
        assertEquals(44_100, actual.sampleRate)
        assertEquals(3, actual.samples.size)
        assertEquals(0.25f, actual.samples[0], 1e-4f)
        assertEquals(0.0f, actual.samples[1], 1e-4f)
        assertEquals(0.2f, actual.samples[2], 1e-4f)
    }

    @Test
    fun `resample length and frequency are sane`() {
        val sourceRate = 48_000
        val targetRate = 24_000
        val frequency = 1_000.0
        val sampleCount = sourceRate / 2
        val input = FloatArray(sampleCount) { i ->
            sin(2.0 * PI * frequency * i / sourceRate).toFloat()
        }

        val output = WavIo.resample(input, sourceRate, targetRate)

        assertEquals(targetRate / 2, output.size)
        val start = 100
        val end = output.size - 100
        var positiveCrossings = 0
        for (i in start + 1 until end) {
            if (output[i - 1] <= 0f && output[i] > 0f) positiveCrossings++
        }
        val measuredSeconds = (end - start).toDouble() / targetRate
        val measuredFrequency = positiveCrossings / measuredSeconds
        assertTrue(
            abs(measuredFrequency - frequency) < 10.0,
            "expected ~$frequency Hz, measured $measuredFrequency Hz"
        )
        assertTrue(WavIo.rms(output) > 0.6)
    }

    @Test
    fun `32 bit float wav is accepted`() {
        val path = tempDir.resolve("float.wav")
        writeFloat32(
            path = path,
            sampleRate = 48_000,
            samples = floatArrayOf(0.1f, -0.2f, 0.4f)
        )

        val actual = WavIo.read(path, targetSampleRate = null)

        assertEquals(48_000, actual.sampleRate)
        assertEquals(3, actual.samples.size)
        assertEquals(0.1f, actual.samples[0], 1e-6f)
        assertEquals(-0.2f, actual.samples[1], 1e-6f)
        assertEquals(0.4f, actual.samples[2], 1e-6f)
    }

    private fun writePcm16(
        path: Path,
        sampleRate: Int,
        channels: Int,
        interleaved: FloatArray
    ) {
        val bytesPerSample = 2
        val blockAlign = channels * bytesPerSample
        val dataSize = interleaved.size * bytesPerSample
        val buffer = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(36 + dataSize)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16)
        buffer.putShort(1)
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(sampleRate * blockAlign)
        buffer.putShort(blockAlign.toShort())
        buffer.putShort(16)
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataSize)
        for (sample in interleaved) {
            buffer.putShort((sample.coerceIn(-1f, 1f) * 32_767f).toInt().toShort())
        }
        Files.write(path, buffer.array())
    }

    private fun writeFloat32(path: Path, sampleRate: Int, samples: FloatArray) {
        val dataSize = samples.size * 4
        val buffer = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(36 + dataSize)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16)
        buffer.putShort(3)
        buffer.putShort(1)
        buffer.putInt(sampleRate)
        buffer.putInt(sampleRate * 4)
        buffer.putShort(4)
        buffer.putShort(32)
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataSize)
        for (sample in samples) buffer.putFloat(sample)
        Files.write(path, buffer.array())
    }
}
