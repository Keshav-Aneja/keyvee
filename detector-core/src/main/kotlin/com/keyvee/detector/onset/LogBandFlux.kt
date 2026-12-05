package com.keyvee.detector.onset

import com.keyvee.detector.engine.DetectorConfig
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.log2

/**
 * SuperFlux-lite log-band flux: log-spaced bands, log compression, max filter,
 * and difference against [DetectorConfig.onsetDiffFrames] frames ago.
 */
class LogBandFlux(private val config: DetectorConfig) {
    private val fftSize = config.onsetFrame
    private val binCount = fftSize / 2 + 1
    private val diffFrames = config.onsetDiffFrames

    val bandCount: Int

    /**
     * Indexed by FFT bin. -1 means the bin is DC, outside the configured range,
     * or otherwise not assigned to a band.
     */
    private val binToBand: IntArray
    private val bandEnergy: DoubleArray
    private val logEnergy: DoubleArray
    private val maxFiltered: DoubleArray
    private val maxHistory: Array<DoubleArray>
    private var frameIndex: Long = 0

    init {
        require(config.onsetMinHz > 0.0) { "onsetMinHz must be positive" }
        require(config.onsetMaxHz > config.onsetMinHz) { "onsetMaxHz must exceed onsetMinHz" }
        require(config.onsetBandsPerOctave > 0) { "onsetBandsPerOctave must be positive" }
        require(diffFrames > 0) { "onsetDiffFrames must be positive" }

        val nominalBandCount = ceil(
            log2(config.onsetMaxHz / config.onsetMinHz) * config.onsetBandsPerOctave
        ).toInt().coerceAtLeast(1)

        // Assign each FFT bin to exactly one nominal log-spaced band.
        val nominalBinToBand = IntArray(binCount) { -1 }
        val nominalBandBinCounts = IntArray(nominalBandCount)
        for (bin in 1 until binCount) {
            val frequency = bin.toDouble() * config.sampleRate / fftSize
            if (frequency < config.onsetMinHz || frequency > config.onsetMaxHz) continue

            var band = floor(
                log2(frequency / config.onsetMinHz) * config.onsetBandsPerOctave
            ).toInt()
            if (band < 0) band = 0
            if (band >= nominalBandCount) band = nominalBandCount - 1

            nominalBinToBand[bin] = band
            nominalBandBinCounts[band]++
        }

        // Compact away empty bands so the max filter only sees real neighbours.
        val nominalToActive = IntArray(nominalBandCount) { -1 }
        var activeBandCount = 0
        for (band in 0 until nominalBandCount) {
            if (nominalBandBinCounts[band] > 0) {
                nominalToActive[band] = activeBandCount++
            }
        }
        require(activeBandCount > 0) { "no FFT bins fall within the onset band range" }
        bandCount = activeBandCount

        binToBand = IntArray(binCount) { bin ->
            val nominalBand = nominalBinToBand[bin]
            if (nominalBand >= 0) nominalToActive[nominalBand] else -1
        }
        bandEnergy = DoubleArray(activeBandCount)
        logEnergy = DoubleArray(activeBandCount)
        maxFiltered = DoubleArray(activeBandCount)
        maxHistory = Array(diffFrames) { DoubleArray(activeBandCount) }
    }

    fun reset() {
        frameIndex = 0
        for (historyFrame in maxHistory) {
            historyFrame.fill(0.0)
        }
    }

    /** Consume one power spectrum and return the current flux value. */
    fun flux(powerSpectrum: DoubleArray): Double {
        require(powerSpectrum.size >= binCount) {
            "power spectrum must contain at least $binCount bins"
        }

        bandEnergy.fill(0.0)
        for (bin in 1 until binCount) {
            val band = binToBand[bin]
            if (band >= 0) {
                bandEnergy[band] += powerSpectrum[bin]
            }
        }

        for (band in 0 until bandCount) {
            logEnergy[band] = log10(1.0 + bandEnergy[band])
        }
        for (band in 0 until bandCount) {
            var maximum = logEnergy[band]
            if (band > 0 && logEnergy[band - 1] > maximum) {
                maximum = logEnergy[band - 1]
            }
            if (band + 1 < bandCount && logEnergy[band + 1] > maximum) {
                maximum = logEnergy[band + 1]
            }
            maxFiltered[band] = maximum
        }

        val historyIndex = (frameIndex % diffFrames).toInt()
        var flux = 0.0
        if (frameIndex >= diffFrames) {
            val previousMax = maxHistory[historyIndex]
            for (band in 0 until bandCount) {
                val difference = logEnergy[band] - previousMax[band]
                if (difference > 0.0) {
                    flux += difference
                }
            }
        }
        maxFiltered.copyInto(maxHistory[historyIndex])
        frameIndex++
        return flux
    }
}
