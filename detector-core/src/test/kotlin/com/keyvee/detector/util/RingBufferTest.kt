package com.keyvee.detector.util

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RingBufferTest {
    @Test
    fun `writes and reads across wraparound`() {
        val ring = RingBuffer(8)
        ring.write(FloatArray(6) { it.toFloat() })
        ring.write(FloatArray(4) { (it + 6).toFloat() })

        val out = FloatArray(6)
        assertTrue(ring.copyRange(4, out, 0, 6))
        assertContentEquals(floatArrayOf(4f, 5f, 6f, 7f, 8f, 9f), out)
        assertTrue(ring.copyRange(8, out, 0, 2))
        assertContentEquals(floatArrayOf(8f, 9f, 6f, 7f, 8f, 9f), out)
    }

    @Test
    fun `rejects overwritten and future ranges`() {
        val ring = RingBuffer(4)
        ring.write(FloatArray(10) { it.toFloat() })
        val out = FloatArray(4)
        assertFalse(ring.copyRange(0, out, 0, 4))
        assertFalse(ring.copyRange(8, out, 0, 4))
        assertTrue(ring.copyRange(6, out, 0, 4))
        assertContentEquals(floatArrayOf(6f, 7f, 8f, 9f), out)
    }

    @Test
    fun `reset clears stream position`() {
        val ring = RingBuffer(4)
        ring.write(floatArrayOf(1f, 2f, 3f))
        ring.reset()
        assertFalse(ring.copyRange(0, FloatArray(1), 0, 1))
        ring.write(floatArrayOf(9f))
        val out = FloatArray(1)
        assertTrue(ring.copyRange(0, out, 0, 1))
        assertContentEquals(floatArrayOf(9f), out)
    }
}
