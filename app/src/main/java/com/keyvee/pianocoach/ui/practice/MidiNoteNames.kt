package com.keyvee.pianocoach.ui.practice

private val NOTE_NAMES = arrayOf(
    "C",
    "C#",
    "D",
    "D#",
    "E",
    "F",
    "F#",
    "G",
    "G#",
    "A",
    "A#",
    "B"
)

/**
 * Converts a MIDI note number to scientific pitch notation with middle C as C4.
 */
internal fun midiToNoteName(midi: Int): String {
    val clamped = midi.coerceIn(0, 127)
    return "${NOTE_NAMES[clamped % 12]}${(clamped / 12) - 1}"
}

internal fun midiListToNoteNames(midis: List<Int>): String =
    midis.distinct().sorted().joinToString(" / ") { midiToNoteName(it) }
