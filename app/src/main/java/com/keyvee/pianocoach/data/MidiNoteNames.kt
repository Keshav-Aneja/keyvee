package com.keyvee.pianocoach.data

import kotlin.math.roundToInt

object MidiNoteNames {
    private val pitchClasses = arrayOf(
        "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"
    )

    fun name(midi: Int): String {
        require(midi in 0..127) { "MIDI note must be in 0..127" }
        val octave = midi / 12 - 1
        return "${pitchClasses[midi % 12]}$octave"
    }

    fun averageName(averageMidi: Double): String =
        name(averageMidi.roundToInt().coerceIn(0, 127))

    fun rangeName(minMidi: Int, maxMidi: Int): String =
        "${name(minMidi)}-${name(maxMidi)}"
}
