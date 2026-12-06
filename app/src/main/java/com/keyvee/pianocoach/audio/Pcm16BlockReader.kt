package com.keyvee.pianocoach.audio

import kotlin.math.roundToLong

/**
 * Turns PCM-16 reads from AudioRecord into fixed-size float blocks.
 *
 * The first block is placed backwards from the read completion time so its
 * timestamp still refers to the first sample. Later timestamps advance from that
 * anchor by the exact number of captured samples, which keeps detector time
 * monotonic even when thread scheduling jitters between reads.
 */
internal class Pcm16BlockReader(
    private val sampleRate: Int,
    private val blockSizeSamples: Int = AUDIO_BLOCK_SIZE_SAMPLES,
    private val clock: () -> Long = System::nanoTime
) {
    private val pcm = ShortArray(blockSizeSamples)
    private var anchorNanos: Long? = null
    private var samplesSinceAnchor = 0L

    init {
        require(sampleRate > 0) { "sampleRate must be positive" }
        require(blockSizeSamples > 0) { "blockSizeSamples must be positive" }
    }

    fun reset() {
        anchorNanos = null
        samplesSinceAnchor = 0L
    }

    /**
     * Reads one block and returns null only when AudioRecord produced no samples.
     * Read failures are allowed to propagate to the capture loop.
     */
    fun read(record: AudioRecordHandle): AudioBlock? {
        val sampleCount = record.read(pcm, 0, blockSizeSamples)
        if (sampleCount == 0) return null
        require(sampleCount in 1..blockSizeSamples) {
            "AudioRecord returned $sampleCount samples for a $blockSizeSamples-sample buffer"
        }

        val completedNanos = clock()
        val anchor = anchorNanos ?: (
            completedNanos - samplesToNanos(sampleCount.toLong())
            ).also { anchorNanos = it }
        val blockStartNanos = anchor + samplesToNanos(samplesSinceAnchor)
        samplesSinceAnchor += sampleCount

        return AudioBlock(
            samples = Pcm16.toFloat(pcm, 0, sampleCount),
            tNanos = blockStartNanos,
            sampleRate = sampleRate
        )
    }

    private fun samplesToNanos(samples: Long): Long =
        (samples * 1_000_000_000.0 / sampleRate).roundToLong()
}
