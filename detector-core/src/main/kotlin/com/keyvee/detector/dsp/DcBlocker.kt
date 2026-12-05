package com.keyvee.detector.dsp

import kotlin.math.PI
import kotlin.math.exp

/** One-pole high-pass (DC blocker) around 15-20 Hz; keeps A0 and removes rumble. */
class DcBlocker(sampleRate: Double, cutoffHz: Double = 15.0) {
    init {
        require(sampleRate > 0.0) { "sample rate must be positive" }
        require(cutoffHz >= 0.0) { "cutoff must be non-negative" }
    }

    private val alpha: Double = exp(-2.0 * PI * cutoffHz / sampleRate)
    private var lastInput = 0.0
    private var lastOutput = 0.0

    fun process(buffer: FloatArray, offset: Int = 0, length: Int = buffer.size) {
        require(offset >= 0 && length >= 0 && offset + length <= buffer.size)
        var previousInput = lastInput
        var previousOutput = lastOutput
        val end = offset + length

        var index = offset
        while (index < end) {
            val input = buffer[index].toDouble()
            val output = alpha * (previousOutput + input - previousInput)
            buffer[index] = output.toFloat()
            previousInput = input
            previousOutput = output
            index++
        }

        lastInput = previousInput
        lastOutput = previousOutput
    }

    fun reset() {
        lastInput = 0.0
        lastOutput = 0.0
    }
}
