package com.keyvee.pianocoach.ui.practice

import org.junit.Assert.assertEquals
import org.junit.Test

class MidiNoteNamesTest {
    @Test
    fun `midi numbers use scientific pitch notation`() {
        assertEquals("C3", midiToNoteName(48))
        assertEquals("C4", midiToNoteName(60))
        assertEquals("C#4", midiToNoteName(61))
        assertEquals("A4", midiToNoteName(69))
        assertEquals("C6", midiToNoteName(84))
    }

    @Test
    fun `heard note lists are sorted and formatted with an em dash friendly separator`() {
        assertEquals("C#4 / D4", midiListToNoteNames(listOf(62, 61, 62)))
    }
}
