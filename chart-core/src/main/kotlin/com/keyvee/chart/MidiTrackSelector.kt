package com.keyvee.chart

/**
 * Pure default-track heuristic shared by import UI and chart generation.
 *
 * Only tracks that contain at least one parsed note and are not percussion are
 * candidates. The caller can still expose [ParsedMidi.tracks] and permit an explicit
 * user override.
 */
object MidiTrackSelector {
    private val nameHints = listOf(
        "melody",
        "lead",
        "vocal",
        "right hand",
        "theme"
    )

    fun defaultTrack(parsed: ParsedMidi): Int? {
        val candidates = parsed.tracks.filter { !it.isPercussion && it.noteCount > 0 }
        if (candidates.isEmpty()) return null

        val named = candidates.filter { track ->
            val name = track.name?.lowercase() ?: return@filter false
            nameHints.any(name::contains)
        }
        if (named.isNotEmpty()) {
            return named.maxWithOrNull(
                compareBy<MidiTrackInfo> { it.noteCount }
                    .thenByDescending { it.index }
            )?.index
        }

        val withEnoughNotes = candidates.filter { it.noteCount >= 10 }
        if (withEnoughNotes.isNotEmpty()) {
            return withEnoughNotes.maxWithOrNull(
                compareBy<MidiTrackInfo> { it.averageMidi ?: Double.NEGATIVE_INFINITY }
                    .thenBy { it.noteCount }
                    .thenByDescending { it.index }
            )?.index
        }

        return candidates.maxWithOrNull(
            compareBy<MidiTrackInfo> { it.noteCount }
                .thenByDescending { it.index }
        )?.index
    }
}
