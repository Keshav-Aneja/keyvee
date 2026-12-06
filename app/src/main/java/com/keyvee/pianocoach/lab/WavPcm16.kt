package com.keyvee.pianocoach.lab

import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.math.roundToInt

/**
 * Minimal mono PCM16 WAV writer used for optional lab clips.
 *
 * The RIFF header is little-endian and uses the canonical 44-byte PCM layout.
 */
object WavPcm16 {
    private const val RIFF_HEADER_BYTES = 44
    private const val PCM_FORMAT = 1
    private const val MONO_CHANNELS = 1
    private const val BITS_PER_SAMPLE = 16

    fun write(file: File, samples: FloatArray, sampleRate: Int) {
        write(file, samples, samples.size, sampleRate)
    }

    /**
     * Writes the first [sampleCount] mono float samples. Values are clamped to
     * [-1, 1] and quantized to signed 16-bit PCM.
     */
    fun write(file: File, samples: FloatArray, sampleCount: Int, sampleRate: Int) {
        require(sampleCount in 0..samples.size) {
            "sampleCount $sampleCount is outside 0..${samples.size}"
        }
        validateSampleRate(sampleRate)
        val dataBytes = sampleCount.toLong() * Short.SIZE_BYTES
        require(dataBytes <= Int.MAX_VALUE - RIFF_HEADER_BYTES) {
            "WAV data is too large for a RIFF file"
        }

        ensureParentDirectory(file)
        BufferedOutputStream(file.outputStream()).use { output ->
            output.writeHeader(sampleRate, dataBytes.toInt())
            for (index in 0 until sampleCount) {
                output.writeShortLittleEndian(toPcm16(samples[index]))
            }
        }
    }

    fun write(file: File, samples: ShortArray, sampleRate: Int) {
        validateSampleRate(sampleRate)
        val dataBytes = samples.size.toLong() * Short.SIZE_BYTES
        require(dataBytes <= Int.MAX_VALUE - RIFF_HEADER_BYTES) {
            "WAV data is too large for a RIFF file"
        }

        ensureParentDirectory(file)
        BufferedOutputStream(file.outputStream()).use { output ->
            output.writeHeader(sampleRate, dataBytes.toInt())
            samples.forEach { sample ->
                output.writeShortLittleEndian(sample.toInt())
            }
        }
    }

    fun toPcm16(sample: Float): Int {
        if (sample.isNaN()) return 0
        val clamped = sample.coerceIn(-1f, 1f)
        return when {
            clamped <= -1f -> Short.MIN_VALUE.toInt()
            clamped >= 1f -> Short.MAX_VALUE.toInt()
            else -> (clamped * Short.MAX_VALUE).roundToInt()
        }
    }

    private fun OutputStream.writeHeader(sampleRate: Int, dataBytes: Int) {
        val byteRate = sampleRate.toLong() * MONO_CHANNELS * (BITS_PER_SAMPLE / 8)
        require(byteRate <= 0xFFFF_FFFFL) { "Byte rate is too large for a RIFF header" }
        val riffSize = 36L + dataBytes

        writeAscii("RIFF")
        writeIntLittleEndian(riffSize.toInt())
        writeAscii("WAVE")
        writeAscii("fmt ")
        writeIntLittleEndian(16)
        writeShortLittleEndian(PCM_FORMAT)
        writeShortLittleEndian(MONO_CHANNELS)
        writeIntLittleEndian(sampleRate)
        writeIntLittleEndian(byteRate.toInt())
        writeShortLittleEndian((MONO_CHANNELS * (BITS_PER_SAMPLE / 8)))
        writeShortLittleEndian(BITS_PER_SAMPLE)
        writeAscii("data")
        writeIntLittleEndian(dataBytes)
    }

    private fun OutputStream.writeAscii(value: String) {
        write(value.toByteArray(Charsets.US_ASCII))
    }

    private fun OutputStream.writeIntLittleEndian(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 24) and 0xFF)
    }

    private fun OutputStream.writeShortLittleEndian(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
    }

    private fun validateSampleRate(sampleRate: Int) {
        require(sampleRate > 0) { "sampleRate must be positive" }
    }

    private fun ensureParentDirectory(file: File) {
        val parent = file.parentFile ?: return
        if (parent.exists()) {
            if (!parent.isDirectory) {
                throw IOException("WAV parent path is not a directory: ${parent.path}")
            }
            return
        }
        if (!parent.mkdirs() && !parent.isDirectory) {
            throw IOException("Unable to create WAV directory: ${parent.path}")
        }
    }
}
