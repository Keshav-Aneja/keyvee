package com.keyvee.chart

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PolyphonicMelodyExtractorTest {
    private val extractor = PolyphonicMelodyExtractor()

    @Test
    fun `chord onset becomes a sorted polyphonic step with cluster envelope`() {
        val parsed = parsed(
            0 to listOf(
                note(startMs = 0, midi = 60, velocity = 70, durationMs = 500),
                note(startMs = 0, midi = 64, velocity = 80, durationMs = 600),
                note(startMs = 0, midi = 67, velocity = 90, durationMs = 700),
                note(startMs = 500, midi = 62, velocity = 75, durationMs = 400)
            ),
            names = mapOf(0 to "Piano")
        )

        val chart = extractor.extract(
            parsed = parsed,
            trackIndices = listOf(0),
            songId = "song",
            title = "Song",
            sourceFile = "song.mid"
        )

        assertEquals(2, chart.version)
        assertEquals(ChartMode.POLYPHONIC, chart.mode)
        assertEquals(listOf(0), chart.trackIndices)
        assertEquals(0, chart.trackIndex)
        assertEquals("Piano", chart.trackName)
        assertEquals(2, chart.notes.size)
        assertEquals(
            ChartNote(
                index = 0,
                midi = 67,
                expectedMidis = listOf(60, 64, 67),
                startMs = 0,
                durationMs = 700,
                velocity = 90
            ),
            chart.notes[0]
        )
        assertEquals(
            ChartNote(
                index = 1,
                midi = 62,
                expectedMidis = listOf(62),
                startMs = 500,
                durationMs = 400,
                velocity = 75
            ),
            chart.notes[1]
        )
    }

    @Test
    fun `groups onsets within ten milliseconds of the groups first onset`() {
        val parsed = parsed(
            0 to listOf(
                note(startMs = 100, midi = 60),
                note(startMs = 110, midi = 64),
                note(startMs = 111, midi = 67),
                note(startMs = 120, midi = 72)
            )
        )

        val chart = extractor.extract(parsed, listOf(0), "song", "Song", "song.mid")

        assertEquals(
            listOf(listOf(60, 64), listOf(67, 72)),
            chart.notes.map { it.expectedMidis }
        )
        assertEquals(listOf(100L, 111L), chart.notes.map { it.startMs })
    }

    @Test
    fun `deduplicates a pitch by highest velocity then longest duration`() {
        val parsed = parsed(
            0 to listOf(
                note(startMs = 0, midi = 60, velocity = 70, durationMs = 900),
                note(startMs = 0, midi = 60, velocity = 90, durationMs = 600),
                note(startMs = 0, midi = 60, velocity = 90, durationMs = 400),
                note(startMs = 0, midi = 64, velocity = 85, durationMs = 200)
            )
        )

        val chart = extractor.extract(parsed, listOf(0), "song", "Song", "song.mid")

        assertEquals(
            ChartNote(
                index = 0,
                midi = 64,
                expectedMidis = listOf(60, 64),
                startMs = 0,
                durationMs = 600,
                velocity = 90
            ),
            chart.notes.single()
        )
    }

    @Test
    fun `filters zero velocity short and out of range notes`() {
        val parsed = parsed(
            0 to listOf(
                note(startMs = 0, midi = 62, durationMs = 39),
                note(startMs = 0, midi = 62, velocity = 0),
                note(startMs = 0, midi = 20),
                note(startMs = 0, midi = 109),
                note(startMs = 100, midi = 21, durationMs = 40),
                note(startMs = 200, midi = 108, durationMs = 40)
            )
        )

        val chart = extractor.extract(parsed, listOf(0), "song", "Song", "song.mid")

        assertEquals(
            listOf(listOf(21), listOf(108)),
            chart.notes.map { it.expectedMidis }
        )
    }

    @Test
    fun `caps large chords keeping lowest highest and strongest pitches`() {
        // 48..62 with velocities 1..15. Lowest 48 and highest 62 are mandatory;
        // the remaining ten slots go to the ten fastest of 49..61.
        val parsed = parsed(
            0 to (48..62).mapIndexed { index, midi ->
                note(startMs = 0, midi = midi, velocity = index + 1)
            }
        )

        val chart = extractor.extract(parsed, listOf(0), "song", "Song", "song.mid")
        val chord = chart.notes.single()

        assertEquals(12, chord.expectedMidis.size)
        assertEquals(
            listOf(48, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62),
            chord.expectedMidis
        )
        assertEquals(62, chord.midi)
        assertEquals(15, chord.velocity)
    }

    @Test
    fun `cap tie break keeps lower pitches deterministically`() {
        val parsed = parsed(
            0 to (48..62).map { midi -> note(startMs = 0, midi = midi, velocity = 80) }
        )

        val chart = extractor.extract(parsed, listOf(0), "song", "Song", "song.mid")

        assertEquals(
            listOf(48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 62),
            chart.notes.single().expectedMidis
        )
    }

    @Test
    fun `merges selected tracks into a union of onsets`() {
        val parsed = parsed(
            0 to listOf(
                note(startMs = 0, midi = 60),
                note(startMs = 500, midi = 64)
            ),
            1 to listOf(
                note(startMs = 0, midi = 48),
                note(startMs = 505, midi = 67)
            ),
            names = mapOf(0 to "Right", 1 to "Bass")
        )

        val chart = extractor.extract(
            parsed = parsed,
            trackIndices = listOf(1, 0),
            songId = "song",
            title = "Song",
            sourceFile = "song.mid"
        )

        assertEquals(2, chart.version)
        assertEquals(ChartMode.POLYPHONIC, chart.mode)
        assertEquals(listOf(0, 1), chart.trackIndices)
        assertEquals(0, chart.trackIndex)
        assertNull(chart.trackName)
        assertEquals(
            listOf(listOf(48, 60), listOf(64, 67)),
            chart.notes.map { it.expectedMidis }
        )
    }

    @Test
    fun `a single selected track keeps its name in poly mode`() {
        val parsed = parsed(
            0 to listOf(note(startMs = 0, midi = 60), note(startMs = 500, midi = 64)),
            1 to listOf(note(startMs = 0, midi = 48), note(startMs = 505, midi = 67)),
            names = mapOf(0 to "Right", 1 to "Bass")
        )

        val chart = extractor.extract(parsed, listOf(1), "song", "Song", "song.mid")

        assertEquals(listOf(1), chart.trackIndices)
        assertEquals(1, chart.trackIndex)
        assertEquals("Bass", chart.trackName)
        assertEquals(
            listOf(listOf(48), listOf(67)),
            chart.notes.map { it.expectedMidis }
        )
    }

    @Test
    fun `rejects empty unknown percussion and unplayable tracks`() {
        val valid = parsed(0 to listOf(note(startMs = 0, midi = 60)))
        assertNoNotes {
            extractor.extract(valid, emptyList(), "song", "Song", "song.mid")
        }
        assertNoNotes {
            extractor.extract(valid, listOf(99), "song", "Song", "song.mid")
        }

        val percussion = parsed(
            0 to listOf(note(startMs = 0, midi = 36, channel = 9))
        )
        assertNoNotes {
            extractor.extract(percussion, listOf(0), "song", "Song", "song.mid")
        }

        val mixed = parsed(
            0 to listOf(note(startMs = 0, midi = 60)),
            1 to listOf(note(startMs = 0, midi = 62, durationMs = 10))
        )
        assertNoNotes {
            extractor.extract(mixed, listOf(0, 1), "song", "Song", "song.mid")
        }
    }

    @Test
    fun `all filtered notes produce the friendly NO_NOTES error`() {
        val parsed = parsed(
            0 to listOf(
                note(startMs = 0, midi = 20),
                note(startMs = 0, midi = 60, durationMs = 10),
                note(startMs = 0, midi = 60, velocity = 0)
            )
        )

        assertNoNotes {
            extractor.extract(parsed, listOf(0), "song", "Song", "song.mid")
        }
    }

    @Test
    fun `monophonic regression keeps version one and one expected note per step`() {
        val parsed = parsed(
            0 to listOf(
                note(startMs = 0, midi = 60),
                note(startMs = 0, midi = 64),
                note(startMs = 0, midi = 67),
                note(startMs = 500, midi = 62)
            )
        )

        val chart = MonophonicMelodyExtractor()
            .extract(parsed, 0, "song", "Song", "song.mid")

        assertEquals(1, chart.version)
        assertEquals(ChartMode.MONOPHONIC, chart.mode)
        assertEquals(listOf(0), chart.trackIndices)
        assertEquals(listOf(67, 62), chart.notes.map { it.midi })
        assertTrue(chart.notes.all { it.expectedMidis == listOf(it.midi) })
    }

    private fun assertNoNotes(block: () -> Unit) {
        val error = assertFailsWith<MidiParseException> { block() }
        assertEquals(MidiError.NO_NOTES, error.error)
        assertEquals(MidiMessages.NO_NOTES, error.message)
    }

    private fun note(
        startMs: Long,
        midi: Int,
        velocity: Int = 80,
        durationMs: Long = 500,
        channel: Int = 0
    ): MidiNote = MidiNote(
        startMs = startMs,
        durationMs = durationMs,
        midi = midi,
        velocity = velocity,
        channel = channel
    )

    private fun parsed(
        vararg tracks: Pair<Int, List<MidiNote>>,
        names: Map<Int, String?> = emptyMap()
    ): ParsedMidi {
        val trackInfos = tracks.map { (index, notes) ->
            ParsedMidiFixtures.trackInfoForNotes(index, names[index], notes)
        }
        return ParsedMidiFixtures.parsed(
            tracks = trackInfos,
            notesByTrack = tracks.toMap()
        )
    }
}
