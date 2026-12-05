package com.keyvee.detector.note

import com.keyvee.detector.engine.DetectorConfig
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow

/** Per-bin minimum-statistics noise tracker: fast fall, slow rise, freeze while a note sounds. */
class NoiseFloorTracker(private val config: DetectorConfig, val frameSize: Int) {
    private val binCount = frameSize / 2 + 1
    private val floorPower = DoubleArray(binCount)
    private val biasPower = 10.0.pow(config.noiseBiasDb / 10.0)
    private var initialized = false

    val floor: DoubleArray
        get() = floorPower

    val isInitialized: Boolean
        get() = initialized

    fun reset() {
        floorPower.fill(0.0)
        initialized = false
    }

    fun update(powerSpectrum: DoubleArray, rmsDb: Double, frozen: Boolean) {
        if (frozen) return
        require(powerSpectrum.size >= binCount) {
            "power spectrum has ${powerSpectrum.size} bins, expected at least $binCount"
        }

        if (!initialized) {
            powerSpectrum.copyInto(floorPower, endIndex = binCount)
            initialized = true
            return
        }

        for (bin in 0 until binCount) {
            val power = powerSpectrum[bin]
            val alpha = if (power < floorPower[bin]) {
                config.noiseFallAlpha
            } else {
                config.noiseRiseAlpha
            }
            floorPower[bin] = (1.0 - alpha) * floorPower[bin] + alpha * power
        }
    }

    fun noiseAt(frequencyHz: Double): Double {
        if (binCount == 0 || !frequencyHz.isFinite()) return 0.0

        val binPosition = frequencyHz * frameSize / config.sampleRate
        val clamped = binPosition.coerceIn(0.0, (binCount - 1).toDouble())
        val lower = floor(clamped).toInt()
        val upper = min(lower + 1, binCount - 1)
        val fraction = clamped - lower
        val interpolated = floorPower[lower] * (1.0 - fraction) + floorPower[upper] * fraction
        return interpolated * biasPower
    }
}
