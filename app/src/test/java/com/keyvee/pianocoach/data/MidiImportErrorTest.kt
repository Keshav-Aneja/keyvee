package com.keyvee.pianocoach.data

import com.keyvee.chart.MidiError
import com.keyvee.chart.MidiParseException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MidiImportErrorTest {
    @Test
    fun parserErrorCategoriesMapToFriendlyErrors() {
        val cases = listOf(
            MidiError.NOT_MIDI to MidiImportError.NOT_MIDI_MESSAGE,
            MidiError.FORMAT_2 to MidiImportError.FORMAT_2_MESSAGE,
            MidiError.SMPTE to MidiImportError.SMPTE_MESSAGE,
            MidiError.TRUNCATED to MidiImportError.CORRUPT_MESSAGE,
            MidiError.NO_NOTES to MidiImportError.NO_NOTES_MESSAGE
        )

        for ((midiError, expectedMessage) in cases) {
            val mapped = MidiImportErrorMapper.from(
                MidiParseException(midiError, "technical detail")
            )
            assertEquals(expectedMessage, mapped.message)
        }
    }

    @Test
    fun format2AndSmpteAreDistinguished() {
        assertTrue(
            MidiImportErrorMapper.from(
                IllegalArgumentException("This MIDI uses format 2")
            ) is MidiImportError.UnsupportedFormat2
        )
        assertTrue(
            MidiImportErrorMapper.from(
                IllegalStateException("SMPTE time division is unsupported")
            ) is MidiImportError.SmpteTiming
        )
    }

    @Test
    fun noNotesMessageMapsToNoNotesError() {
        assertTrue(
            MidiImportErrorMapper.from(
                IllegalArgumentException("track contains no notes")
            ) is MidiImportError.NoNotes
        )
    }

    @Test
    fun unknownFailureMapsToCorruptFile() {
        val mapped = MidiImportErrorMapper.from(IllegalStateException("unexpected"))
        assertTrue(mapped is MidiImportError.CorruptFile)
        assertEquals(MidiImportError.CORRUPT_MESSAGE, mapped.message)
    }

    @Test
    fun extensionValidationIsCaseInsensitiveAndPathSafe() {
        assertTrue(MidiImportError.isMidiFileName("song.mid"))
        assertTrue(MidiImportError.isMidiFileName("SONG.MIDI"))
        assertTrue(MidiImportError.isMidiFileName("folder/song.Mid"))
        assertTrue(!MidiImportError.isMidiFileName("song.mid.txt"))
        assertTrue(!MidiImportError.isMidiFileName("song.wav"))
        assertTrue(!MidiImportError.isMidiFileName(null))
    }

    @Test
    fun longSongWarningFormatsNoteCountButDoesNotRejectIt() {
        assertEquals(
            "This song has 1,240 notes. Practice may be long.",
            ImportWarnings.forNoteCount(1_240)
        )
        assertEquals(null, ImportWarnings.forNoteCount(1_000))
    }

    @Test
    fun saveFailureIsPublicAndFriendly() {
        val error = MidiImportError.SaveFailed()
        assertEquals(MidiImportError.SAVE_FAILED_MESSAGE, error.message)
        assertTrue(MidiImportErrorMapper.from(error) === error)
    }
}
