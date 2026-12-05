package com.keyvee.detector.onset

import com.keyvee.detector.dsp.Fft
import com.keyvee.detector.dsp.Spectrum
import com.keyvee.detector.dsp.Window
import com.keyvee.detector.dsp.WindowType
import com.keyvee.detector.engine.DetectorConfig
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Streaming onset detector. The engine feeds one Hann-windowed frame every hop
 * (frames overlap); the detector owns FFT, band flux, adaptive threshold,
 * peak picking, RMS gate and refractory.
 */
class OnsetDetector(private val config: DetectorConfig) {
    private val frameSize = config.onsetFrame
    private val fft = Fft(frameSize)
    private val hannWindow = Window.create(WindowType.HANN, frameSize)
    private val windowed = DoubleArray(frameSize)
    private val imag = DoubleArray(frameSize)
    private val powerSpectrum = DoubleArray(frameSize / 2 + 1)
    private val bandFlux = LogBandFlux(config)
    private val refractorySamples = config.msToSamples(config.onsetRefractoryMs).toLong()

    private val medianHistory = DoubleArray(config.onsetMedianFrames)
    private val medianScratch = DoubleArray(config.onsetMedianFrames)
    private var medianWriteIndex = 0

    private var previousFlux1 = 0.0
    private var previousFlux2 = 0.0
    private var previousRmsDb = -120.0

    var lastFlux: Double = 0.0
        private set
    var lastRmsDb: Double = -120.0
        private set
    var lastOnsetSample: Long = Long.MIN_VALUE
        private set

    init {
        require(config.onsetMedianFrames > 0) { "onsetMedianFrames must be positive" }
    }

    fun reset() {
        bandFlux.reset()
        resetBaseline()
        lastFlux = 0.0
        lastRmsDb = -120.0
        previousRmsDb = -120.0
        lastOnsetSample = Long.MIN_VALUE
    }

    /**
     * Clear the adaptive-threshold and peak-picking history after a decision.
     * Framing state and [lastOnsetSample] are retained so an old onset cannot
     * immediately re-arm the detector.
     */
    fun resetBaseline() {
        medianHistory.fill(0.0)
        medianWriteIndex = 0
        previousFlux1 = 0.0
        previousFlux2 = 0.0
    }

    /**
     * Analyze [config.onsetFrame] samples starting at [frameOffset].
     * [centerSample] is the absolute stream index of the frame center.
     * Returns true exactly when this frame is an accepted onset.
     */
    fun processFrame(audio: FloatArray, frameOffset: Int, centerSample: Long): Boolean {
        require(audio.size >= frameSize) { "audio must contain at least one complete onset frame" }
        require(frameOffset >= 0 && frameOffset <= audio.size - frameSize) {
            "frameOffset must describe a complete frame inside audio"
        }

        var sumSquares = 0.0
        for (i in 0 until frameSize) {
            val sample = audio[frameOffset + i].toDouble()
            sumSquares += sample * sample
        }
        val rms = sqrt(sumSquares / frameSize)
        lastRmsDb = 20.0 * log10(rms + 1e-9)
        val rmsRiseDb = lastRmsDb - previousRmsDb
        previousRmsDb = lastRmsDb

        Window.apply(audio, frameOffset, frameSize, hannWindow, windowed)
        imag.fill(0.0)
        fft.forward(windowed, imag)
        Spectrum.power(windowed, imag, powerSpectrum)
        lastFlux = bandFlux.flux(powerSpectrum)

        medianHistory[medianWriteIndex] = lastFlux
        medianWriteIndex++
        if (medianWriteIndex == medianHistory.size) {
            medianWriteIndex = 0
        }
        val threshold = medianFlux() * config.onsetMedianFactor + config.onsetDelta

        val previousMaximum = max(previousFlux1, previousFlux2)
        val isPeak = lastFlux >= previousMaximum - PEAK_EPSILON
        val passesGate = lastRmsDb > config.rmsGateDb
        val passesRmsRise = rmsRiseDb >= config.onsetMinRmsRiseDb
        val passesRefractory = lastOnsetSample == Long.MIN_VALUE ||
            centerSample - lastOnsetSample > refractorySamples

        if (isPeak && lastFlux > threshold && passesGate && passesRmsRise && passesRefractory) {
            lastOnsetSample = centerSample
            // Keep the adaptive baseline. Clearing it here makes the very next
            // frame look like a peak (threshold falls back to onsetDelta) and a
            // sustained/beating note immediately re-triggers.
            return true
        }

        previousFlux2 = previousFlux1
        previousFlux1 = lastFlux
        return false
    }

    /** Median of the rolling flux window, including the current frame. */
    private fun medianFlux(): Double {
        medianHistory.copyInto(medianScratch)
        insertionSort(medianScratch)
        val middle = medianScratch.size / 2
        return if (medianScratch.size % 2 == 0) {
            (medianScratch[middle - 1] + medianScratch[middle]) * 0.5
        } else {
            medianScratch[middle]
        }
    }

    private fun insertionSort(values: DoubleArray) {
        for (i in 1 until values.size) {
            val value = values[i]
            var j = i - 1
            while (j >= 0 && values[j] > value) {
                values[j + 1] = values[j]
                j--
            }
            values[j + 1] = value
        }
    }

    private companion object {
        const val PEAK_EPSILON = 1e-9
    }
}
