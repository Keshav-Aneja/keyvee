package com.keyvee.chart

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MonophonicMelodyExtractorTest {
    private val extractor = MonophonicMelodyExtractor()

    @Test
    fun `reduces a chord onset to its highest note and creates sequential steps`() {
        val notes = listOf(
            note(startMs = 0, midi = 60, velocity = 70),
            note(startMs = 0, midi = 67, velocity = 90),
            note(startMs = 0, midi = 64, velocity = 80),
            note(startMs = 500, midi = 69, velocity = 72)
        )
        val parsed = parsedWith(notes)

        val chart = extractor.extract(
            parsed = parsed,
            trackIndex = 0,
            songId = "song-1",
            title = "Test Song",
            sourceFile = "test.mid"
        )

        assertEquals(1, chart.version)
        assertEquals("song-1", chart.songId)
        assertEquals("Test Song", chart.title)
        assertEquals("test.mid", chart.sourceFile)
        assertEquals(0, chart.trackIndex)
        assertEquals("Melody", chart.trackName)
        assertEquals(2, chart.notes.size)
        assertEquals(
            ChartNote(
                index = 0,
                midi = 67,
                expectedMidis = listOf(67),
                startMs = 0,
                durationMs = 500,
                velocity = 90
            ),
            chart.notes[0]
        )
        assertEquals(listOf(0, 1), chart.notes.map { it.index })
        assertEquals(listOf(67, 69), chart.notes.map { it.midi })
    }

    @Test
    fun `groups onsets within ten milliseconds and keeps the top note`() {
        val notes = listOf(
            note(startMs = 100, midi = 60, velocity = 70),
            note(startMs = 105, midi = 64, velocity = 80),
            note(startMs = 111, midi = 67, velocity = 90),
            note(startMs = 110, midi = 62, velocity = 75)
        )
        val parsed = parsedWith(notes, name = "Right Hand")

        val chart = extractor.extract(parsed, 0, "song", "Song", "song.mid")

        assertEquals("Right Hand", chart.trackName)
        assertEquals(listOf(64, 67), chart.notes.map { it.midi })
        assertEquals(listOf(105L, 111L), chart.notes.map { it.startMs })
        assertEquals(2, chart.notes.size)
    }

    @Test
    fun `filters short zero velocity and out of range notes and deduplicates one onset`() {
        val notes = listOf(
            note(startMs = 0, durationMs = 39, midi = 40),
            note(startMs = 20, durationMs = 0, midi = 41),
            note(startMs = 50, durationMs = 40, midi = 42, velocity = 81),
            note(startMs = 100, midi = 20),
            note(startMs = 100, midi = 109),
            note(startMs = 200, midi = 60, velocity = 0),
            note(startMs = 300, midi = 43, velocity = 82),
            note(startMs = 300, midi = 43, velocity = 82),
            note(startMs = 305, midi = 43, velocity = 83),
            note(startMs = 400, midi = 108),
            note(startMs = 400, midi = 109),
            note(startMs = 500, midi = 21)
        )
        val parsed = parsedWith(notes)

        val chart = extractor.extract(parsed, 0, "song", "Song", "song.mid")

        assertEquals(listOf(42, 43, 108, 21), chart.notes.map { it.midi })
        assertEquals(listOf(0, 1, 2, 3), chart.notes.map { it.index })
        assertEquals(83, chart.notes[1].velocity)
    }

    @Test
    fun `throws NO_NOTES for an empty selected track`() {
        val parsed = parsedWith(emptyList())

        val error = assertFailsWith<MidiParseException> {
            extractor.extract(parsed, 0, "song", "Song", "song.mid")
        }

        assertEquals(MidiError.NO_NOTES, error.error)
        assertEquals(MidiMessages.NO_NOTES, error.message)
    }

    @Test
    fun `throws NO_NOTES when every note is filtered out`() {
        val parsed = parsedWith(
            listOf(
                note(startMs = 0, durationMs = 10, midi = 60),
                note(startMs = 100, midi = 5),
                note(startMs = 200, midi = 120),
                note(startMs = 300, midi = 60, velocity = 0)
            )
        )

        val error = assertFailsWith<MidiParseException> {
            extractor.extract(parsed, 0, "song", "Song", "song.mid")
        }
        assertEquals(MidiError.NO_NOTES, error.error)
    }

    @Test
    fun `throws NO_NOTES for an unknown track index`() {
        val parsed = parsedWith(listOf(note(startMs = 0, midi = 60)))

        val error = assertFailsWith<MidiParseException> {
            extractor.extract(parsed, 99, "song", "Song", "song.mid")
        }

        assertEquals(MidiError.NO_NOTES, error.error)
    }

    private fun note(
        startMs: Long,
        durationMs: Long = 500,
        midi: Int = 60,
        velocity: Int = 80,
        channel: Int = 0
    ): MidiNote = MidiNote(
        startMs = startMs,
        durationMs = durationMs,
        midi = midi,
        velocity = velocity,
        channel = channel
    )

    private fun parsedWith(notes: List<MidiNote>, name: String? = "Melody"): ParsedMidi {
        val track = ParsedMidiFixtures.trackInfoForNotes(0, name, notes)
        return ParsedMidiFixtures.parsed(
            tracks = listOf(track),
            notesByTrack = mapOf(0 to notes)
        )
    }
}
