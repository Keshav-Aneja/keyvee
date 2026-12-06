package com.keyvee.chart

/**
 * Converts one parsed MIDI track into a monophonic falling-key chart.
 *
 * The frozen [MidiNote] contract exposes milliseconds rather than source ticks, so
 * onset clusters are grouped by [MidiNote.startMs] with a 10 ms tolerance. Notes
 * produced by the parser at one MIDI tick therefore always share an onset, while
 * sequencer jitter of up to 10 ms is coalesced. A new group starts when a note is
 * more than 10 ms after the group's first onset. Each output step keeps the timing
 * and velocity of the winning (highest) note in its group.
 */
class MonophonicMelodyExtractor : MelodyExtractor {
    override fun extract(
        parsed: ParsedMidi,
        trackIndex: Int,
        songId: String,
        title: String,
        sourceFile: String
    ): Chart {
        val track = parsed.tracks.firstOrNull { it.index == trackIndex }
        val notes = parsed.notesByTrack[trackIndex].orEmpty()

        val playable = notes
            .asSequence()
            .filter { it.velocity in 1..127 }
            .filter { it.durationMs >= MIN_DURATION_MS }
            .filter { it.midi in MIN_MIDI..MAX_MIDI }
            .sortedBy { it.startMs }
            .toList()

        if (playable.isEmpty()) {
            throw MidiParseException(MidiError.NO_NOTES, MidiMessages.NO_NOTES)
        }

        val groups = mutableListOf<MutableList<MidiNote>>()
        for (note in playable) {
            val current = groups.lastOrNull()
            if (current == null || note.startMs - current.first().startMs > ONSET_TOLERANCE_MS) {
                groups += mutableListOf(note)
            } else {
                current += note
            }
        }

        val chartNotes = groups.mapIndexed { index, group ->
            val kept = group.maxWith(
                compareBy<MidiNote> { it.midi }
                    .thenBy { it.velocity }
                    .thenBy { it.durationMs }
            )
            ChartNote(
                index = index,
                midi = kept.midi,
                expectedMidis = listOf(kept.midi),
                startMs = kept.startMs,
                durationMs = kept.durationMs,
                velocity = kept.velocity
            )
        }

        return Chart(
            version = 1,
            songId = songId,
            title = title,
            sourceFile = sourceFile,
            trackIndex = trackIndex,
            trackName = track?.name,
            notes = chartNotes
        )
    }

    private companion object {
        const val ONSET_TOLERANCE_MS = 10L
        const val MIN_DURATION_MS = 40L
        const val MIN_MIDI = 21
        const val MAX_MIDI = 108
    }
}
