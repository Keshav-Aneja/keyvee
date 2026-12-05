package com.keyvee.detector.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DspTest {
    @Test
    fun `fft matches naive dft for small sizes`() {
        for (size in intArrayOf(2, 4, 8, 32)) {
            val inputReal = DoubleArray(size) { index ->
                0.7 * sin(0.37 * index) + 0.2 * cos(0.11 * index)
            }
            val inputImag = DoubleArray(size) { index ->
                0.4 * cos(0.23 * index) - 0.1 * sin(0.71 * index)
            }

            val (expectedReal, expectedImag) = naiveDft(inputReal, inputImag)
            val actualReal = inputReal.copyOf()
            val actualImag = inputImag.copyOf()

            Fft(size).forward(actualReal, actualImag)

            for (bin in 0 until size) {
                assertEquals(
                    expectedReal[bin],
                    actualReal[bin],
                    1e-9,
                    "real part, size=$size bin=$bin"
                )
                assertEquals(
                    expectedImag[bin],
                    actualImag[bin],
                    1e-9,
                    "imaginary part, size=$size bin=$bin"
                )
            }
        }
    }

    @Test
    fun `fft forward then inverse round trips`() {
        val size = 64
        val originalReal = DoubleArray(size) { index ->
            sin(0.13 * index) + 0.3 * cos(0.41 * index)
        }
        val originalImag = DoubleArray(size) { index ->
            0.2 * cos(0.29 * index) - 0.4 * sin(0.07 * index)
        }
        val real = originalReal.copyOf()
        val imag = originalImag.copyOf()

        val fft = Fft(size)
        fft.forward(real, imag)
        fft.inverse(real, imag)

        for (index in 0 until size) {
            assertEquals(originalReal[index], real[index], 1e-9, "real round trip at $index")
            assertEquals(originalImag[index], imag[index], 1e-9, "imag round trip at $index")
        }
    }

    @Test
    fun `bin centered sine peaks at expected bin`() {
        val fftSize = 1024
        val expectedBin = 64
        val real = DoubleArray(fftSize) { index ->
            sin(2.0 * PI * expectedBin * index / fftSize)
        }
        val imag = DoubleArray(fftSize)

        Fft(fftSize).forward(real, imag)
        val power = DoubleArray(fftSize / 2 + 1)
        Spectrum.power(real, imag, power)

        var peakBin = 0
        for (bin in 1 until power.size) {
            if (power[bin] > power[peakBin]) {
                peakBin = bin
            }
        }

        assertEquals(expectedBin, peakBin)
    }

    @Test
    fun `off bin sine interpolation error is below one tenth of a bin`() {
        val fftSize = 2048
        val sampleRate = 48_000
        val expectedBin = 200.37
        val samples = FloatArray(fftSize) { index ->
            sin(2.0 * PI * expectedBin * index / fftSize).toFloat()
        }
        val window = Window.create(WindowType.HANN, fftSize)
        val real = DoubleArray(fftSize)
        Window.apply(samples, 0, fftSize, window, real)
        val imag = DoubleArray(fftSize)

        Fft(fftSize).forward(real, imag)
        val power = DoubleArray(fftSize / 2 + 1)
        Spectrum.power(real, imag, power)

        var peakBin = 1
        for (bin in 2 until fftSize / 2) {
            if (power[bin] > power[peakBin]) {
                peakBin = bin
            }
        }
        val peak = Spectrum.interpolateLogPeak(power, peakBin, sampleRate, fftSize)

        assertTrue(
            abs(peak.bin - expectedBin) < 0.1,
            "expected $expectedBin, got ${peak.bin}"
        )
        assertEquals(
            peak.bin * sampleRate.toDouble() / fftSize,
            peak.frequencyHz,
            1e-9
        )
        assertTrue(peak.power > 0.0)
    }

    @Test
    fun `hann window has zero endpoints and expected sum`() {
        val size = 16
        val hann = Window.create(WindowType.HANN, size)

        assertEquals(0.0, hann.first(), 1e-12)
        assertEquals(0.0, hann.last(), 1e-12)
        assertEquals((size - 1) / 2.0, hann.sum(), 1e-12)
        assertTrue(hann.all { it in 0.0..1.0 })
    }

    @Test
    fun `window special cases and application`() {
        assertArrayEquals(doubleArrayOf(1.0), Window.create(WindowType.HANN, 1), 0.0)
        assertArrayEquals(
            doubleArrayOf(1.0, 1.0, 1.0, 1.0),
            Window.create(WindowType.RECTANGULAR, 4),
            0.0
        )

        val samples = floatArrayOf(1.0f, 2.0f, 3.0f, 4.0f)
        val out = DoubleArray(4)
        Window.apply(samples, offset = 1, length = 2, window = doubleArrayOf(0.5, 2.0), out = out)

        assertEquals(1.0, out[0], 0.0)
        assertEquals(6.0, out[1], 0.0)
    }

    @Test
    fun `interpolation handles zero power and clamps at edges`() {
        val zeroPower = DoubleArray(9)
        val center = Spectrum.interpolateLogPeak(zeroPower, bin = 4, sampleRate = 48_000, fftSize = 16)

        assertTrue(center.power.isFinite())
        assertTrue(center.power >= 0.0)
        assertEquals(4.0, center.bin, 0.0)
        assertEquals(12_000.0, center.frequencyHz, 0.0)

        val edgePower = DoubleArray(9).also { it[0] = 0.25; it[8] = 4.0 }
        val first = Spectrum.interpolateLogPeak(edgePower, bin = 0, sampleRate = 48_000, fftSize = 16)
        val last = Spectrum.interpolateLogPeak(edgePower, bin = 8, sampleRate = 48_000, fftSize = 16)

        assertEquals(0.0, first.bin, 0.0)
        assertEquals(0.0, first.frequencyHz, 0.0)
        assertEquals(0.25, first.power, 0.0)
        assertEquals(8.0, last.bin, 0.0)
        assertEquals(24_000.0, last.frequencyHz, 0.0)
        assertEquals(4.0, last.power, 0.0)
    }

    @Test
    fun `dc blocker removes constant offset`() {
        val sampleRate = 48_000.0
        val samples = FloatArray(48_000) { 0.5f }

        DcBlocker(sampleRate).process(samples)

        assertTrue(rms(samples, samples.size / 2, samples.size / 2) < 1e-4)
    }

    @Test
    fun `dc blocker keeps a 440 hz sine`() {
        val sampleRate = 48_000.0
        val frequency = 440.0
        val input = FloatArray(48_000) { index ->
            (0.5 * sin(2.0 * PI * frequency * index / sampleRate)).toFloat()
        }
        val output = input.copyOf()

        DcBlocker(sampleRate).process(output)

        val start = input.size / 2
        val length = input.size - start
        val inputRms = rms(input, start, length)
        val outputRms = rms(output, start, length)
        assertTrue(outputRms > 0.95 * inputRms, "output RMS $outputRms vs input RMS $inputRms")
        assertTrue(outputRms < 1.05 * inputRms, "output RMS $outputRms vs input RMS $inputRms")
    }

    @Test
    fun `db formulas and midi frequency round trip`() {
        assertEquals(20.0, Db.powerToDb(100.0), 1e-9)
        assertEquals(40.0, Db.amplitudeToDb(100.0), 1e-9)
        assertEquals(100.0, Db.dbToPower(20.0), 1e-9)
        assertEquals(1200.0, Db.cents(880.0, 440.0), 1e-9)
        assertEquals(-1200.0, Db.cents(220.0, 440.0), 1e-9)
        assertEquals(440.0, Db.midiToHz(69), 1e-9)

        for (midi in 21..108) {
            assertEquals(midi.toDouble(), Db.hzToMidi(Db.midiToHz(midi)), 1e-9, "midi $midi")
        }
        assertEquals(
            69.0 + 50.0 / 100.0,
            Db.hzToMidi(Db.midiToHz(69, tuningCents = 50.0)),
            1e-9
        )
    }

    private fun naiveDft(real: DoubleArray, imag: DoubleArray): Pair<DoubleArray, DoubleArray> {
        val size = real.size
        val outReal = DoubleArray(size)
        val outImag = DoubleArray(size)

        for (bin in 0 until size) {
            var sumReal = 0.0
            var sumImag = 0.0
            for (index in 0 until size) {
                val angle = -2.0 * PI * bin * index / size
                val cosine = cos(angle)
                val sine = sin(angle)
                sumReal += real[index] * cosine - imag[index] * sine
                sumImag += real[index] * sine + imag[index] * cosine
            }
            outReal[bin] = sumReal
            outImag[bin] = sumImag
        }

        return outReal to outImag
    }

    private fun rms(samples: FloatArray, offset: Int, length: Int): Double {
        var sum = 0.0
        for (index in offset until offset + length) {
            val value = samples[index].toDouble()
            sum += value * value
        }
        return sqrt(sum / length)
    }
}
