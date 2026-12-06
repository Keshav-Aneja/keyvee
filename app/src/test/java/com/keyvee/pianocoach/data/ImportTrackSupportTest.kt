package com.keyvee.pianocoach.data

import com.keyvee.chart.MidiTrackInfo
import com.keyvee.chart.ParsedMidi
import org.junit.Assert.assertEquals
import org.junit.Test

class ImportTrackSupportTest {
    @Test
    fun melodyNameWinsEvenWhenAnotherTrackHasMoreNotes() {
        val parsed = parsed(
            track(index = 0, name = "Bass", noteCount = 40, average = 40.0),
            track(index = 1, name = "Lead Vocal", noteCount = 8, average = 70.0)
        )

        assertEquals(1, ImportTrackSupport.defaultTrackIndex(parsed))
    }

    @Test
    fun highestAveragePitchWinsAmongTracksWithAtLeastTenNotes() {
        val parsed = parsed(
            track(index = 0, name = null, noteCount = 30, average = 60.0),
            track(index = 1, name = null, noteCount = 10, average = 74.0),
            track(index = 2, name = null, noteCount = 5, average = 90.0)
        )

        assertEquals(1, ImportTrackSupport.defaultTrackIndex(parsed))
    }

    @Test
    fun mostNotesWinsWhenNoTrackHasTenNotes() {
        val parsed = parsed(
            track(index = 0, name = null, noteCount = 4, average = 80.0),
            track(index = 1, name = null, noteCount = 9, average = 50.0)
        )

        assertEquals(1, ImportTrackSupport.defaultTrackIndex(parsed))
    }

    @Test
    fun percussionTracksAreExcluded() {
        val parsed = parsed(
            track(
                index = 0,
                name = "Drums",
                noteCount = 100,
                average = 60.0,
                channels = setOf(9)
            ),
            track(index = 1, name = "Piano", noteCount = 5, average = 55.0)
        )

        assertEquals(listOf(1), ImportTrackSupport.selectableTracks(parsed).map { it.index })
        assertEquals(1, ImportTrackSupport.defaultTrackIndex(parsed))
    }

    @Test
    fun emptyOrPercussionOnlyFileHasNoDefault() {
        val parsed = parsed(
            track(
                index = 0,
                name = "Drums",
                noteCount = 20,
                average = 60.0,
                isPercussion = true
            )
        )

        assertEquals(null, ImportTrackSupport.defaultTrackIndex(parsed))
        assertEquals(emptyList<MidiTrackInfo>(), ImportTrackSupport.selectableTracks(parsed))
    }

    private fun parsed(vararg tracks: MidiTrackInfo): ParsedMidi = ParsedMidi(
        format = 1,
        ppq = 480,
        tracks = tracks.toList(),
        notesByTrack = emptyMap()
    )

    private fun track(
        index: Int,
        name: String?,
        noteCount: Int,
        average: Double,
        isPercussion: Boolean = false,
        channels: Set<Int> = if (isPercussion) setOf(9) else setOf(0)
    ): MidiTrackInfo = MidiTrackInfo(
        index = index,
        name = name,
        channels = channels,
        noteCount = noteCount,
        minMidi = (average - 5).toInt(),
        maxMidi = (average + 5).toInt(),
        averageMidi = average,
        isPercussion = isPercussion
    )
}
