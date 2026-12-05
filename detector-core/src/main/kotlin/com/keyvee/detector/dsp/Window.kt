package com.keyvee.detector.dsp

import kotlin.math.PI
import kotlin.math.cos

enum class WindowType { HANN, RECTANGULAR }

object Window {
    /** Returns a precomputed window of exactly [size] coefficients. */
    fun create(type: WindowType, size: Int): DoubleArray {
        require(size > 0)
        return when (type) {
            WindowType.HANN ->
                if (size == 1) {
                    doubleArrayOf(1.0)
                } else {
                    DoubleArray(size) { index ->
                        0.5 - 0.5 * cos(2.0 * PI * index / (size - 1))
                    }
                }

            WindowType.RECTANGULAR -> DoubleArray(size) { 1.0 }
        }
    }

    /** out[i] = samples[offset + i] * window[i] for i in 0 until length. */
    fun apply(samples: FloatArray, offset: Int, length: Int, window: DoubleArray, out: DoubleArray) {
        require(offset >= 0 && length >= 0 && offset + length <= samples.size)
        require(window.size == length)
        require(out.size >= length)
        for (index in 0 until length) {
            out[index] = samples[offset + index].toDouble() * window[index]
        }
    }
}
