package com.keyvee.chart

import com.keyvee.chart.MidiTestBytes.concat
import com.keyvee.chart.MidiTestBytes.endOfTrack
import com.keyvee.chart.MidiTestBytes.event
import com.keyvee.chart.MidiTestBytes.file
import com.keyvee.chart.MidiTestBytes.meta
import com.keyvee.chart.MidiTestBytes.noteOff
import com.keyvee.chart.MidiTestBytes.noteOn
import com.keyvee.chart.MidiTestBytes.tempo
import com.keyvee.chart.MidiTestBytes.timeSignature
import com.keyvee.chart.MidiTestBytes.track
import com.keyvee.chart.MidiTestBytes.trackName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class SmfMidiParserTest {
    private val parser = SmfMidiParser()

    @Test
    fun `parses format 0 with PPQ timing and track metadata`() {
        val payload = concat(
            trackName("Melody"),
            timeSignature(),
            noteOn(delta = 0, midi = 60, velocity = 100),
            noteOff(delta = 480, midi = 60),
            noteOn(delta = 0, midi = 64, velocity = 80),
            noteOff(delta = 240, midi = 64),
            endOfTrack()
        )

        val parsed = parser.parse(file(format = 0, ppq = 480, tracks = listOf(track(payload))))

        assertEquals(0, parsed.format)
        assertEquals(480, parsed.ppq)
        assertEquals(1, parsed.tracks.size)
        val info = parsed.tracks.single()
        assertEquals(0, info.index)
        assertEquals("Melody", info.name)
        assertEquals(setOf(0), info.channels)
        assertEquals(2, info.noteCount)
        assertEquals(60, info.minMidi)
        assertEquals(64, info.maxMidi)
        assertEquals(62.0, info.averageMidi)
        assertFalse(info.isPercussion)

        val notes = parsed.notesByTrack.getValue(0)
        assertEquals(2, notes.size)
        assertEquals(MidiNote(0, 500, 60, 100, 0), notes[0])
        assertEquals(MidiNote(500, 250, 64, 80, 0), notes[1])
    }

    @Test
    fun `parses format 1 and builds a tempo change timeline across tracks`() {
        val conductor = concat(
            trackName("Conductor"),
            tempo(500_000),
            tempo(1_000_000, delta = 480),
            endOfTrack()
        )
        val music = concat(
            trackName("Melody"),
            noteOn(delta = 0, midi = 60, velocity = 90),
            noteOn(delta = 480, midi = 62, velocity = 91),
            noteOff(delta = 480, midi = 60),
            noteOff(delta = 0, midi = 62),
            endOfTrack()
        )

        val parsed = parser.parse(
            file(format = 1, ppq = 480, tracks = listOf(track(conductor), track(music)))
        )

        assertEquals(1, parsed.format)
        assertEquals(2, parsed.tracks.size)
        assertEquals(0, parsed.tracks[0].noteCount)
        assertEquals(2, parsed.tracks[1].noteCount)
        assertTrue(parsed.notesByTrack.getValue(0).isEmpty())

        val notes = parsed.notesByTrack.getValue(1)
        assertEquals(listOf(60, 62), notes.map { it.midi })
        assertEquals(0, notes[0].startMs)
        assertEquals(1_500, notes[0].durationMs)
        assertEquals(500, notes[1].startMs)
        assertEquals(1_000, notes[1].durationMs)
    }

    @Test
    fun `supports running status and note-on velocity zero as note-off`() {
        val payload = concat(
            trackName("Lead"),
            noteOn(delta = 0, midi = 60, velocity = 100),
            event(0, 62, 90),
            event(240, 60, 0),
            event(0, 62, 0),
            endOfTrack()
        )

        val notes = parser.parse(file(tracks = listOf(track(payload))))
            .notesByTrack
            .getValue(0)

        assertEquals(2, notes.size)
        assertEquals(listOf(60, 62), notes.map { it.midi })
        assertEquals(listOf(0L, 0L), notes.map { it.startMs })
        assertEquals(listOf(250L, 250L), notes.map { it.durationMs })
        assertEquals(listOf(100, 90), notes.map { it.velocity })
    }

    @Test
    fun `matches overlapping repeats per channel and note in fifo order`() {
        val payload = concat(
            noteOn(delta = 0, midi = 60, velocity = 80),
            noteOn(delta = 240, midi = 60, velocity = 90),
            noteOff(delta = 240, midi = 60),
            noteOff(delta = 240, midi = 60),
            endOfTrack()
        )

        val notes = parser.parse(file(tracks = listOf(track(payload))))
            .notesByTrack
            .getValue(0)

        assertEquals(2, notes.size)
        assertEquals(0, notes[0].startMs)
        assertEquals(500, notes[0].durationMs)
        assertEquals(250, notes[1].startMs)
        assertEquals(500, notes[1].durationMs)
        assertEquals(80, notes[0].velocity)
        assertEquals(90, notes[1].velocity)
    }

    @Test
    fun `safely skips sysex and unknown meta events`() {
        val payload = concat(
            trackName("Theme"),
            event(0, 0xF0, 3, 0x7D, 0x01, 0xF7),
            MidiTestBytes.concat(MidiTestBytes.vlq(0), meta(0x7E, 1, 2, 3, 4)),
            event(0, 0xF7, 2, 0x7D, 0x02),
            noteOn(delta = 0, midi = 69, velocity = 77),
            noteOff(delta = 96, midi = 69),
            endOfTrack()
        )

        val parsed = parser.parse(file(tracks = listOf(track(payload))))

        assertEquals("Theme", parsed.tracks.single().name)
        assertEquals(listOf(MidiNote(0, 100, 69, 77, 0)), parsed.notesByTrack.getValue(0))
    }

    @Test
    fun `flags percussion tracks on channel index nine`() {
        val payload = concat(
            trackName("Drums"),
            noteOn(delta = 0, midi = 36, velocity = 100, channel = 9),
            noteOff(delta = 120, midi = 36, channel = 9),
            endOfTrack()
        )

        val parsed = parser.parse(file(tracks = listOf(track(payload))))
        val track = parsed.tracks.single()

        assertTrue(track.isPercussion)
        assertEquals(setOf(9), track.channels)
        assertEquals(1, track.noteCount)
        assertEquals(36, track.minMidi)
        assertEquals(36, track.maxMidi)
        assertEquals(36.0, track.averageMidi)
    }

    @Test
    fun `closes an unmatched note at end of track`() {
        val payload = concat(
            noteOn(delta = 0, midi = 72, velocity = 88),
            endOfTrack()
        )

        val note = parser.parse(file(tracks = listOf(track(payload))))
            .notesByTrack
            .getValue(0)
            .single()

        assertEquals(0, note.startMs)
        assertEquals(0, note.durationMs)
    }

    @Test
    fun `rejects non-MIDI input with the friendly error`() {
        val error = assertFailsWith<MidiParseException> {
            parser.parse("not a midi file".toByteArray())
        }

        assertEquals(MidiError.NOT_MIDI, error.error)
        assertEquals(MidiMessages.NOT_MIDI, error.message)
    }

    @Test
    fun `rejects format 2 with the friendly error`() {
        val error = assertFailsWith<MidiParseException> {
            parser.parse(
                file(
                    format = 2,
                    tracks = listOf(track(concat(noteOn(0, 60), noteOff(480, 60), endOfTrack())))
                )
            )
        }

        assertEquals(MidiError.FORMAT_2, error.error)
        assertEquals(MidiMessages.FORMAT_2, error.message)
    }

    @Test
    fun `rejects SMPTE division with the friendly error`() {
        val error = assertFailsWith<MidiParseException> {
            parser.parse(
                file(
                    format = 0,
                    divisionOverride = 0xE728,
                    tracks = listOf(track(endOfTrack()))
                )
            )
        }

        assertEquals(MidiError.SMPTE, error.error)
        assertEquals(MidiMessages.SMPTE, error.message)
    }

    @Test
    fun `rejects truncated files`() {
        val valid = file(
            tracks = listOf(track(concat(noteOn(0, 60), noteOff(480, 60), endOfTrack())))
        )
        val error = assertFailsWith<MidiParseException> {
            parser.parse(valid.copyOf(valid.size - 1))
        }

        assertEquals(MidiError.TRUNCATED, error.error)
        assertEquals(MidiMessages.CORRUPT, error.message)
    }

    @Test
    fun `rejects malformed running status`() {
        val error = assertFailsWith<MidiParseException> {
            parser.parse(
                file(
                    tracks = listOf(
                        track(MidiTestBytes.concat(MidiTestBytes.bytes(0x00, 60, 100), endOfTrack()))
                    )
                )
            )
        }

        assertEquals(MidiError.TRUNCATED, error.error)
    }

    @Test
    fun `rejects a declared track count mismatch`() {
        val error = assertFailsWith<MidiParseException> {
            parser.parse(
                file(
                    tracks = listOf(track(endOfTrack())),
                    declaredTrackCount = 2
                )
            )
        }

        assertEquals(MidiError.TRUNCATED, error.error)
    }
}
