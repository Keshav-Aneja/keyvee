package com.keyvee.pianocoach.data

import org.junit.Assert.assertEquals
import org.junit.Test

class MidiNoteNamesTest {
    @Test
    fun middleCIsC4() {
        assertEquals("C4", MidiNoteNames.name(60))
    }

    @Test
    fun sharpsAndRangeAreFormattedFromMidiNumbers() {
        assertEquals("C#4", MidiNoteNames.name(61))
        assertEquals("A4", MidiNoteNames.name(69))
        assertEquals("A0", MidiNoteNames.name(21))
        assertEquals("C8", MidiNoteNames.name(108))
        assertEquals("C4-G4", MidiNoteNames.rangeName(60, 67))
    }

    @Test
    fun averagePitchRoundsToNearestNote() {
        assertEquals("C4", MidiNoteNames.averageName(60.0))
        assertEquals("C#4", MidiNoteNames.averageName(60.6))
    }
}
