package com.keyvee.pianocoach.lab

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WavPcm16Test {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `writes canonical mono pcm16 RIFF header and samples`() {
        val file = temporaryFolder.newFile("clip.wav")
        val samples = floatArrayOf(-1f, -0.5f, 0f, 0.5f, 1f, Float.NaN)

        WavPcm16.write(file, samples, sampleRate = 48_000)

        val bytes = file.readBytes()
        assertEquals(44 + samples.size * 2, bytes.size)
        assertEquals("RIFF", bytes.ascii(0, 4))
        assertEquals(bytes.size - 8, bytes.intLittleEndian(4))
        assertEquals("WAVE", bytes.ascii(8, 4))
        assertEquals("fmt ", bytes.ascii(12, 4))
        assertEquals(16, bytes.intLittleEndian(16))
        assertEquals(1, bytes.shortLittleEndian(20))
        assertEquals(1, bytes.shortLittleEndian(22))
        assertEquals(48_000, bytes.intLittleEndian(24))
        assertEquals(96_000, bytes.intLittleEndian(28))
        assertEquals(2, bytes.shortLittleEndian(32))
        assertEquals(16, bytes.shortLittleEndian(34))
        assertEquals("data", bytes.ascii(36, 4))
        assertEquals(samples.size * 2, bytes.intLittleEndian(40))

        val decoded = ShortArray(samples.size) { index ->
            bytes.shortLittleEndian(44 + index * 2).toShort()
        }
        val expected = samples.map { WavPcm16.toPcm16(it).toShort() }.toShortArray()
        assertArrayEquals(expected, decoded)
        assertEquals(Short.MIN_VALUE, decoded[0])
        assertEquals(Short.MAX_VALUE, decoded[4])
    }

    @Test
    fun `writes partial sample count without changing file layout`() {
        val file = temporaryFolder.newFile("partial.wav")
        val samples = FloatArray(20) { index -> (index - 10) / 20f }

        WavPcm16.write(file, samples, sampleCount = 7, sampleRate = 44_100)

        val bytes = file.readBytes()
        assertEquals(44 + 7 * 2, bytes.size)
        assertEquals(7 * 2, bytes.intLittleEndian(40))
        assertEquals(44_100, bytes.intLittleEndian(24))
        assertEquals(bytes.size - 8, bytes.intLittleEndian(4))
    }

    @Test
    fun `clamps quantization endpoints`() {
        assertEquals(Short.MIN_VALUE.toInt(), WavPcm16.toPcm16(-2f))
        assertEquals(Short.MAX_VALUE.toInt(), WavPcm16.toPcm16(2f))
        assertEquals(0, WavPcm16.toPcm16(Float.NaN))
    }
}

private fun ByteArray.ascii(offset: Int, length: Int): String =
    String(this, offset, length, Charsets.US_ASCII)

private fun ByteArray.shortLittleEndian(offset: Int): Int =
    (this[offset].toInt() and 0xFF) or
        ((this[offset + 1].toInt() and 0xFF) shl 8)

private fun ByteArray.intLittleEndian(offset: Int): Int =
    (this[offset].toInt() and 0xFF) or
        ((this[offset + 1].toInt() and 0xFF) shl 8) or
        ((this[offset + 2].toInt() and 0xFF) shl 16) or
        ((this[offset + 3].toInt() and 0xFF) shl 24)
