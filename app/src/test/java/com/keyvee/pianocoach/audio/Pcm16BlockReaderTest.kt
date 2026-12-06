package com.keyvee.pianocoach.audio

import java.util.ArrayDeque
import kotlin.math.roundToLong
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Pcm16BlockReaderTest {
    @Test
    fun `produces 512-sample float blocks with monotonic sample time`() {
        val firstReadComplete = 10_000_000_000L
        val clocks = ArrayDeque(listOf(firstReadComplete, 20_000_000_000L))
        val reader = Pcm16BlockReader(
            sampleRate = 48_000,
            blockSizeSamples = 512,
            clock = { clocks.removeFirst() }
        )
        val handle = ScriptedAudioRecordHandle(
            chunks = ArrayDeque(
                listOf(
                    ShortArray(512) { index -> if (index == 0) Short.MAX_VALUE else 0 },
                    ShortArray(512) { index -> if (index == 0) Short.MIN_VALUE else 0 }
                )
            )
        )

        val first = reader.read(handle)!!
        val second = reader.read(handle)!!

        assertEquals(512, first.samples.size)
        assertEquals(32767.0f / 32768.0f, first.samples[0], 0.0f)
        assertEquals(-1.0f, second.samples[0], 0.0f)
        val blockNanos = (512L * 1_000_000_000.0 / 48_000.0).roundToLong()
        assertEquals(firstReadComplete - blockNanos, first.tNanos)
        assertEquals(first.tNanos + blockNanos, second.tNanos)
        assertEquals(48_000, first.sampleRate)
    }

    @Test
    fun `partial final block advances the next timestamp by exact sample count`() {
        val firstReadComplete = 5_000_000_000L
        val clocks = ArrayDeque(listOf(firstReadComplete, 99_000_000_000L))
        val reader = Pcm16BlockReader(
            sampleRate = 44_100,
            blockSizeSamples = 512,
            clock = { clocks.removeFirst() }
        )
        val handle = ScriptedAudioRecordHandle(
            chunks = ArrayDeque(
                listOf(
                    ShortArray(512) { 100 },
                    ShortArray(100) { -100 }
                )
            )
        )

        val first = reader.read(handle)!!
        val second = reader.read(handle)!!

        assertEquals(100, second.samples.size)
        val firstDuration =
            (512L * 1_000_000_000.0 / 44_100.0).roundToLong()
        assertEquals(firstReadComplete - firstDuration, first.tNanos)
        assertEquals(first.tNanos + firstDuration, second.tNanos)
    }

    @Test
    fun `zero-sample read does not consume a timestamp`() {
        val reader = Pcm16BlockReader(
            sampleRate = 48_000,
            clock = { 1_000_000_000L }
        )
        val handle = ScriptedAudioRecordHandle(
            chunks = ArrayDeque(
                listOf(
                    ShortArray(0),
                    ShortArray(512) { 1 }
                )
            )
        )

        assertNull(reader.read(handle))
        val block = reader.read(handle)!!

        val blockNanos = (512L * 1_000_000_000.0 / 48_000.0).roundToLong()
        assertEquals(1_000_000_000L - blockNanos, block.tNanos)
        assertArrayEquals(FloatArray(512) { 1.0f / 32768.0f }, block.samples, 0.0f)
    }

    private class ScriptedAudioRecordHandle(
        private val chunks: ArrayDeque<ShortArray>
    ) : AudioRecordHandle {
        override val sampleRate: Int = 48_000

        override fun startRecording() = Unit

        override fun stop() = Unit

        override fun read(destination: ShortArray, offset: Int, length: Int): Int {
            val chunk = chunks.removeFirst()
            chunk.copyInto(
                destination = destination,
                destinationOffset = offset,
                startIndex = 0,
                endIndex = chunk.size
            )
            return chunk.size
        }

        override fun release() = Unit
    }
}
