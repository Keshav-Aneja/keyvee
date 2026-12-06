package com.keyvee.pianocoach.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class Pcm16Test {
    @Test
    fun `converts signed pcm16 endpoints into the float audio range`() {
        assertEquals(-1.0f, Pcm16.toFloat(Short.MIN_VALUE), 0.0f)
        assertEquals(0.0f, Pcm16.toFloat(0), 0.0f)
        assertEquals(32767.0f / 32768.0f, Pcm16.toFloat(Short.MAX_VALUE), 0.0f)
    }

    @Test
    fun `converts an offset slice without touching adjacent samples`() {
        val pcm = shortArrayOf(10, 16384, 0, -16384, 20)

        val converted = Pcm16.toFloat(pcm, offset = 1, length = 3)

        assertArrayEquals(
            floatArrayOf(0.5f, 0.0f, -0.5f),
            converted,
            0.0f
        )
    }
}
