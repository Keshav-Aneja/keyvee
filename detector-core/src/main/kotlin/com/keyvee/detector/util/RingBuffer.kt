package com.keyvee.detector.util

/**
 * Fixed-capacity mono float ring buffer addressed by absolute stream sample index.
 *
 * Not thread-safe: the audio thread is the only writer/reader in the detector.
 */
class RingBuffer(val capacity: Int) {
    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val data = FloatArray(capacity)
    private var writePosition = 0

    /** Total number of samples ever written; also the absolute index of the next sample. */
    var totalWritten: Long = 0L
        private set

    fun reset() {
        writePosition = 0
        totalWritten = 0L
        data.fill(0f)
    }

    fun write(input: FloatArray, offset: Int = 0, length: Int = input.size) {
        require(offset >= 0 && length >= 0 && offset + length <= input.size) { "invalid range" }
        var source = offset
        var remaining = length
        while (remaining > 0) {
            val chunk = minOf(remaining, capacity - writePosition)
            System.arraycopy(input, source, data, writePosition, chunk)
            writePosition = (writePosition + chunk) % capacity
            source += chunk
            remaining -= chunk
            totalWritten += chunk
        }
    }

    fun availableSamples(): Long = minOf(totalWritten, capacity.toLong())

    /**
     * Copy [length] samples beginning at absolute sample [startSample].
     * Returns false when the range has already been overwritten or is not yet written.
     */
    fun copyRange(startSample: Long, dest: FloatArray, destOffset: Int = 0, length: Int): Boolean {
        require(length >= 0)
        require(destOffset >= 0 && destOffset + length <= dest.size)
        val oldest = totalWritten - capacity
        if (startSample < 0L || startSample < oldest || startSample + length > totalWritten) return false
        var source = (startSample % capacity).toInt()
        var destIndex = destOffset
        var remaining = length
        while (remaining > 0) {
            val chunk = minOf(remaining, capacity - source)
            System.arraycopy(data, source, dest, destIndex, chunk)
            source = (source + chunk) % capacity
            destIndex += chunk
            remaining -= chunk
        }
        return true
    }
}
