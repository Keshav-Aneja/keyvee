package com.keyvee.detector.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Iterative radix-2 complex FFT with precomputed twiddles and bit-reversal table.
 * In-place, allocation-free per transform. One instance per thread.
 */
class Fft(val size: Int) {
    private val bitReversal: IntArray
    private val cosTable: DoubleArray
    private val sinTable: DoubleArray

    init {
        require(size >= 2 && (size and (size - 1)) == 0) {
            "FFT size must be a power of two >= 2"
        }

        var bits = 0
        var remaining = size
        while (remaining > 1) {
            bits++
            remaining = remaining ushr 1
        }

        bitReversal = IntArray(size)
        for (index in 0 until size) {
            var value = index
            var reversed = 0
            repeat(bits) {
                reversed = (reversed shl 1) or (value and 1)
                value = value ushr 1
            }
            bitReversal[index] = reversed
        }

        val halfSize = size / 2
        cosTable = DoubleArray(halfSize) { index ->
            cos(2.0 * PI * index / size)
        }
        sinTable = DoubleArray(halfSize) { index ->
            sin(2.0 * PI * index / size)
        }
    }

    fun forward(real: DoubleArray, imag: DoubleArray) {
        require(real.size == size && imag.size == size) { "arrays must match FFT size" }
        transform(real, imag, inverse = false)
    }

    fun inverse(real: DoubleArray, imag: DoubleArray) {
        require(real.size == size && imag.size == size) { "arrays must match FFT size" }
        transform(real, imag, inverse = true)
    }

    private fun transform(real: DoubleArray, imag: DoubleArray, inverse: Boolean) {
        // Reorder the input into bit-reversed order before the in-place butterflies.
        for (index in 0 until size) {
            val reversed = bitReversal[index]
            if (index < reversed) {
                val realValue = real[index]
                real[index] = real[reversed]
                real[reversed] = realValue

                val imagValue = imag[index]
                imag[index] = imag[reversed]
                imag[reversed] = imagValue
            }
        }

        val direction = if (inverse) 1.0 else -1.0
        var length = 2
        while (length <= size) {
            val halfLength = length / 2
            val twiddleStep = size / length

            var start = 0
            while (start < size) {
                var offset = 0
                var twiddleIndex = 0
                while (offset < halfLength) {
                    val evenIndex = start + offset
                    val oddIndex = evenIndex + halfLength

                    val cosValue = cosTable[twiddleIndex]
                    val sinValue = direction * sinTable[twiddleIndex]

                    val oddReal = real[oddIndex]
                    val oddImag = imag[oddIndex]
                    val rotatedReal = oddReal * cosValue - oddImag * sinValue
                    val rotatedImag = oddReal * sinValue + oddImag * cosValue

                    val evenReal = real[evenIndex]
                    val evenImag = imag[evenIndex]
                    real[evenIndex] = evenReal + rotatedReal
                    imag[evenIndex] = evenImag + rotatedImag
                    real[oddIndex] = evenReal - rotatedReal
                    imag[oddIndex] = evenImag - rotatedImag

                    offset++
                    twiddleIndex += twiddleStep
                }
                start += length
            }
            length = length shl 1
        }

        if (inverse) {
            val scale = 1.0 / size
            for (index in 0 until size) {
                real[index] *= scale
                imag[index] *= scale
            }
        }
    }
}
