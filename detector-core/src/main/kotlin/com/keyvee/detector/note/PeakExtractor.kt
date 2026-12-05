package com.keyvee.detector.note

import com.keyvee.detector.engine.DetectorConfig
import com.keyvee.detector.dsp.Spectrum
import kotlin.math.pow

data class SpectralPeak(
    val bin: Int,
    val frequencyHz: Double,
    val power: Double,
    val noisePower: Double
)

class PeakExtractor(private val config: DetectorConfig) {
    /** Strong local maxima of the difference spectrum, interpolated, strongest [config.maxPeaks]. */
    fun extract(excessPower: DoubleArray, noiseFloor: NoiseFloorTracker): List<SpectralPeak> {
        if (excessPower.size < 3 || config.maxPeaks <= 0) return emptyList()

        // Spectrum.power() fills bins 0..N/2, so N is recoverable from the array length.
        val fftSize = (excessPower.size - 1) * 2
        if (fftSize < 2) return emptyList()

        val thresholdFactor = 10.0.pow(config.peakFloorDb / 10.0)
        val peaks = ArrayList<SpectralPeak>()
        val lastPeakableBin = excessPower.size - 2

        for (bin in 1..lastPeakableBin) {
            val power = excessPower[bin]
            if (!(power > excessPower[bin - 1] && power > excessPower[bin + 1])) continue

            val binFrequency = bin.toDouble() * config.sampleRate / fftSize
            val threshold = noiseFloor.noiseAt(binFrequency) * thresholdFactor
            if (!(power > threshold)) continue

            val interpolated = Spectrum.interpolateLogPeak(
                power = excessPower,
                bin = bin,
                sampleRate = config.sampleRate,
                fftSize = fftSize
            )
            peaks += SpectralPeak(
                bin = bin,
                frequencyHz = interpolated.frequencyHz,
                power = interpolated.power,
                noisePower = noiseFloor.noiseAt(interpolated.frequencyHz)
            )
        }

        peaks.sortByDescending { it.power }
        return if (peaks.size <= config.maxPeaks) peaks else peaks.subList(0, config.maxPeaks).toList()
    }
}
