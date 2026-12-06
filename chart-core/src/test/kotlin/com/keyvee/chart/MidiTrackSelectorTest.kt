package com.keyvee.chart

import com.keyvee.chart.ParsedMidiFixtures.trackInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MidiTrackSelectorTest {
    @Test
    fun `prefers a named melody track regardless of pitch or note count`() {
        val parsed = ParsedMidiFixtures.parsed(
            tracks = listOf(
                trackInfo(0, name = "Accompaniment", noteCount = 100, averageMidi = 48.0),
                trackInfo(1, name = "MELODY", noteCount = 4, averageMidi = 72.0)
            )
        )

        assertEquals(1, MidiTrackSelector.defaultTrack(parsed))
    }

    @Test
    fun `recognizes lead vocal right-hand and theme name hints`() {
        for (name in listOf("Lead", "Vocal", "Piano Right Hand", "Main Theme")) {
            val parsed = ParsedMidiFixtures.parsed(
                tracks = listOf(
                    trackInfo(0, name = "Bass", noteCount = 50, averageMidi = 40.0),
                    trackInfo(1, name = name, noteCount = 2, averageMidi = 80.0)
                )
            )

            assertEquals(1, MidiTrackSelector.defaultTrack(parsed), name)
        }
    }

    @Test
    fun `excludes percussion tracks before applying name hints`() {
        val parsed = ParsedMidiFixtures.parsed(
            tracks = listOf(
                trackInfo(
                    0,
                    name = "Melody Drums",
                    noteCount = 100,
                    averageMidi = 60.0,
                    isPercussion = true
                ),
                trackInfo(1, name = "Piano", noteCount = 3, averageMidi = 64.0)
            )
        )

        assertEquals(1, MidiTrackSelector.defaultTrack(parsed))
    }

    @Test
    fun `selects the highest average pitch among tracks with at least ten notes`() {
        val parsed = ParsedMidiFixtures.parsed(
            tracks = listOf(
                trackInfo(0, name = "Piano", noteCount = 40, averageMidi = 55.0),
                trackInfo(1, name = "Upper", noteCount = 10, averageMidi = 70.0),
                trackInfo(2, name = "Tiny", noteCount = 9, averageMidi = 90.0)
            )
        )

        assertEquals(1, MidiTrackSelector.defaultTrack(parsed))
    }

    @Test
    fun `falls back to the non-percussion track with the most notes`() {
        val parsed = ParsedMidiFixtures.parsed(
            tracks = listOf(
                trackInfo(0, name = "Left", noteCount = 4, averageMidi = 40.0),
                trackInfo(1, name = "Right", noteCount = 9, averageMidi = 80.0),
                trackInfo(
                    2,
                    name = "Drums",
                    noteCount = 100,
                    averageMidi = 50.0,
                    isPercussion = true
                )
            )
        )

        assertEquals(1, MidiTrackSelector.defaultTrack(parsed))
    }

    @Test
    fun `returns null when no playable non-percussion track exists`() {
        val empty = ParsedMidiFixtures.parsed(
            tracks = listOf(
                trackInfo(0, name = "Melody", noteCount = 0),
                trackInfo(1, name = "Drums", noteCount = 20, isPercussion = true)
            )
        )
        val percussionOnly = ParsedMidiFixtures.parsed(
            tracks = listOf(
                trackInfo(0, name = "Melody", noteCount = 20, isPercussion = true)
            )
        )

        assertNull(MidiTrackSelector.defaultTrack(empty))
        assertNull(MidiTrackSelector.defaultTrack(percussionOnly))
    }
}
