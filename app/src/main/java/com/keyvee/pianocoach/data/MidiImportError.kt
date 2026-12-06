package com.keyvee.pianocoach.data

import com.keyvee.chart.MidiError
import com.keyvee.chart.MidiParseException
import java.util.Locale

sealed class MidiImportError(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause) {

    class NotMidiFile(cause: Throwable? = null) : MidiImportError(NOT_MIDI_MESSAGE, cause)

    class UnsupportedFormat2(cause: Throwable? = null) :
        MidiImportError(FORMAT_2_MESSAGE, cause)

    class SmpteTiming(cause: Throwable? = null) :
        MidiImportError(SMPTE_MESSAGE, cause)

    class NoNotes(cause: Throwable? = null) : MidiImportError(NO_NOTES_MESSAGE, cause)

    class CorruptFile(cause: Throwable? = null) :
        MidiImportError(CORRUPT_MESSAGE, cause)

    class SaveFailed(cause: Throwable? = null) :
        MidiImportError(SAVE_FAILED_MESSAGE, cause)

    companion object {
        const val NOT_MIDI_MESSAGE =
            "That file doesn’t look like a MIDI file. Choose a .mid or .midi file."
        const val FORMAT_2_MESSAGE =
            "This MIDI uses format 2, which isn’t supported. Export it as format 0 or 1."
        const val SMPTE_MESSAGE =
            "This MIDI uses SMPTE timing, which isn’t supported yet."
        const val NO_NOTES_MESSAGE =
            "That track has no playable notes. Choose another track."
        const val CORRUPT_MESSAGE =
            "We couldn’t read this MIDI file. It may be damaged."
        const val SAVE_FAILED_MESSAGE =
            "We couldn’t save this song. Check your available storage and try again."

        fun isMidiFileName(fileName: String?): Boolean {
            val normalized = fileName
                ?.substringAfterLast('/')
                ?.substringAfterLast('\\')
                ?.trim()
                ?.lowercase(Locale.ROOT)
                .orEmpty()
            return normalized.endsWith(".mid") || normalized.endsWith(".midi")
        }

        fun tooManyNotesMessage(noteCount: Int): String =
            "This song has ${String.format(Locale.US, "%,d", noteCount)} notes. Practice may be long."
    }
}

object MidiImportErrorMapper {
    fun from(throwable: Throwable): MidiImportError {
        if (throwable is MidiImportError) return throwable
        if (throwable is MidiParseException) {
            return when (throwable.error) {
                MidiError.NOT_MIDI -> MidiImportError.NotMidiFile(throwable)
                MidiError.FORMAT_2 -> MidiImportError.UnsupportedFormat2(throwable)
                MidiError.SMPTE -> MidiImportError.SmpteTiming(throwable)
                MidiError.TRUNCATED -> MidiImportError.CorruptFile(throwable)
                MidiError.NO_NOTES -> MidiImportError.NoNotes(throwable)
            }
        }

        val messages = generateSequence(throwable) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
            .lowercase(Locale.ROOT)

        return when {
            "format 2" in messages || "format2" in messages || "format-2" in messages ->
                MidiImportError.UnsupportedFormat2(throwable)

            "smpte" in messages ->
                MidiImportError.SmpteTiming(throwable)

            "no playable notes" in messages ||
                "no notes" in messages ||
                "empty track" in messages ||
                "track is empty" in messages ->
                MidiImportError.NoNotes(throwable)

            else -> MidiImportError.CorruptFile(throwable)
        }
    }
}

object ImportWarnings {
    const val LONG_SONG_NOTE_THRESHOLD = 1_000

    fun forNoteCount(noteCount: Int): String? =
        if (noteCount > LONG_SONG_NOTE_THRESHOLD) {
            MidiImportError.tooManyNotesMessage(noteCount)
        } else {
            null
        }
}
