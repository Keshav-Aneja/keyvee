package com.keyvee.detector.dsp

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

data class InterpolatedPeak(
    val frequencyHz: Double,
    val power: Double,
    /** Fractional bin position (may be non-integer). */
    val bin: Double
)

object Spectrum {
    /**
     * out[k] = real[k]^2 + imag[k]^2 for k in 0..size/2.
     * [out] must have at least size/2 + 1 elements.
     */
    fun power(real: DoubleArray, imag: DoubleArray, out: DoubleArray) {
        require(real.size == imag.size)
        require(real.size >= 2 && (real.size and (real.size - 1)) == 0)
        require(out.size >= real.size / 2 + 1)
        for (bin in 0..real.size / 2) {
            out[bin] = real[bin] * real[bin] + imag[bin] * imag[bin]
        }
    }

    /**
     * Parabolic interpolation of the log-power peak at integer [bin].
     * Clamps at the spectrum edges.
     */
    fun interpolateLogPeak(power: DoubleArray, bin: Int, sampleRate: Int, fftSize: Int): InterpolatedPeak {
        require(sampleRate > 0) { "sample rate must be positive" }
        require(fftSize >= 2) { "FFT size must be at least 2" }

        val maxBin = fftSize / 2
        require(power.size > maxBin) { "power array must contain bins 0..$maxBin" }
        require(bin in 0..maxBin) { "bin must be in 0..$maxBin" }

        val binWidth = sampleRate.toDouble() / fftSize
        if (bin == 0 || bin == maxBin) {
            return InterpolatedPeak(
                frequencyHz = bin * binWidth,
                power = power[bin].coerceAtLeast(0.0),
                bin = bin.toDouble()
            )
        }

        val left = logPower(power[bin - 1])
        val center = logPower(power[bin])
        val right = logPower(power[bin + 1])
        val denominator = left - 2.0 * center + right

        var delta = if (abs(denominator) <= 1e-30) {
            0.0
        } else {
            0.5 * (left - right) / denominator
        }
        if (!delta.isFinite()) {
            delta = 0.0
        }
        delta = delta.coerceIn(-0.5, 0.5)

        val logPeak = center - 0.25 * (left - right) * delta
        val peakPower = if (logPeak.isFinite()) {
            exp(logPeak)
        } else {
            power[bin].coerceAtLeast(0.0)
        }

        return InterpolatedPeak(
            frequencyHz = (bin + delta) * binWidth,
            power = peakPower,
            bin = bin + delta
        )
    }

    private fun logPower(power: Double): Double =
        if (power > Db.EPS) ln(power) else ln(Db.EPS)
}
