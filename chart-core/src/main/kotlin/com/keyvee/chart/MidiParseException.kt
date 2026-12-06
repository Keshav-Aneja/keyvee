package com.keyvee.chart

/**
 * Stable error categories for MIDI import. The app layer can map these directly to
 * the friendly messages in DESIGN section 10.6.
 */
enum class MidiError {
    NOT_MIDI,
    FORMAT_2,
    SMPTE,
    TRUNCATED,
    NO_NOTES
}

/**
 * Thrown when a Standard MIDI File cannot be parsed or cannot produce a chart.
 *
 * [message] is already user-facing where DESIGN specifies exact wording. More detailed
 * byte-level information is intentionally not exposed in the message; callers should
 * use [error] for branching.
 */
class MidiParseException(
    val error: MidiError,
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

internal object MidiMessages {
    const val NOT_MIDI =
        "That file doesn\u2019t look like a MIDI file. Choose a .mid or .midi file."
    const val FORMAT_2 =
        "This MIDI uses format 2, which isn\u2019t supported. Export it as format 0 or 1."
    const val SMPTE =
        "This MIDI uses SMPTE timing, which isn\u2019t supported yet."
    const val NO_NOTES =
        "That track has no playable notes. Choose another track."
    const val CORRUPT =
        "We couldn\u2019t read this MIDI file. It may be damaged."
}
