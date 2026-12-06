package com.keyvee.pianocoach.audio

/**
 * PCM-16 conversion used by the capture path.
 *
 * Android delivers signed little-endian 16-bit samples. Dividing by 32768 keeps
 * the full negative range at -1.0 and the full positive range just below +1.0.
 */
object Pcm16 {
    private const val SCALE = 1.0f / 32768.0f

    fun toFloat(sample: Short): Float = sample * SCALE

    fun toFloat(samples: ShortArray, offset: Int = 0, length: Int = samples.size): FloatArray {
        require(offset >= 0)
        require(length >= 0)
        require(offset + length <= samples.size)

        return FloatArray(length) { index -> toFloat(samples[offset + index]) }
    }
}
