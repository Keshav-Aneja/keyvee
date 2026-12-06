package com.keyvee.pianocoach.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PianoLayoutTest {
    @Test
    fun `phone window centers the active note with two octaves of white keys`() {
        val window = PianoLayout.window(
            activeMidi = 60,
            chartMinMidi = 48,
            chartMaxMidi = 84,
            whiteKeyCount = 15,
            autoScroll = true
        )

        assertEquals(15, window.whiteMidis.size)
        assertTrue(60 in window.visibleMidis)
        assertNotNull(window.keyVisualFor(60))
    }

    @Test
    fun `tablet window stays stable around a chart that fits`() {
        val first = PianoLayout.window(
            activeMidi = 48,
            chartMinMidi = 48,
            chartMaxMidi = 84,
            whiteKeyCount = 29,
            autoScroll = false
        )
        val later = PianoLayout.window(
            activeMidi = 84,
            chartMinMidi = 48,
            chartMaxMidi = 84,
            whiteKeyCount = 29,
            autoScroll = false
        )

        assertEquals(29, first.whiteMidis.size)
        assertEquals(first, later)
        assertTrue(48 in first.visibleMidis)
        assertTrue(84 in first.visibleMidis)
    }

    @Test
    fun `key visuals cover the keyboard width with black keys layered on whites`() {
        val window = PianoLayout.window(
            activeMidi = 69,
            chartMinMidi = 48,
            chartMaxMidi = 84,
            whiteKeyCount = 29,
            autoScroll = false
        )
        val visuals = window.keyVisuals()
        val whiteKeys = visuals.filterNot { it.isBlack }
        val blackKeys = visuals.filter { it.isBlack }

        assertTrue(PianoLayout.isBlackKey(61))
        assertTrue(!PianoLayout.isBlackKey(60))
        assertEquals(29, whiteKeys.size)
        assertTrue(blackKeys.isNotEmpty())
        assertEquals(0f, whiteKeys.first().leftFraction, 0.0001f)
        assertEquals(1f, whiteKeys.last().leftFraction + whiteKeys.last().widthFraction, 0.0001f)
        assertTrue(blackKeys.all { it.centerFraction in 0f..1f })
        assertNotNull(window.keyVisualFor(61))
    }
}
