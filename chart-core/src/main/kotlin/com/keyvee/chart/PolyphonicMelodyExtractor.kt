package com.keyvee.chart

/**
 * Converts one or more parsed MIDI tracks into a guided polyphonic chart.
 *
 * All playable notes from the selected tracks are merged and grouped by onset.
 * A new chord step starts when a note is more than [ONSET_TOLERANCE_MS] after the
 * first onset of the current group, matching the monophonic extractor's timing
 * tolerance.
 *
 * Duplicate pitches inside a group keep the note with the highest velocity; when
 * velocities tie, the longest note wins. The resulting chord keeps its lowest and
 * highest pitches and, when it has more than [Chart.MAX_EXPECTED_NOTES] distinct
 * pitches, fills the remaining slots by descending velocity with ascending MIDI
 * pitch as the deterministic tie-break. Each step uses the cluster's first onset,
 * maximum duration and maximum velocity, and its expected set is sorted ascending
 * and always valid for [Chart].
 */
class PolyphonicMelodyExtractor {
    fun extract(
        parsed: ParsedMidi,
        trackIndices: List<Int>,
        songId: String,
        title: String,
        sourceFile: String
    ): Chart {
        val selected = trackIndices.distinct().sorted()
        if (selected.isEmpty()) throw noNotes()

        val tracks = selected.map { index ->
            parsed.tracks.firstOrNull { it.index == index } ?: throw noNotes()
        }
        if (tracks.any { it.isPercussion }) throw noNotes()

        // Every selected track must be able to contribute at least one playable
        // note. This keeps a multi-track selection from silently ignoring a track
        // the user explicitly chose.
        selected.forEach { index ->
            val notes = parsed.notesByTrack[index].orEmpty()
            if (notes.none(::isPlayable)) throw noNotes()
        }

        val playable = selected
            .flatMap { index -> parsed.notesByTrack[index].orEmpty() }
            .asSequence()
            .filter(::isPlayable)
            .sortedBy { it.startMs }
            .toList()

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
            val distinct = deduplicatePitches(group)
            val kept = capChord(distinct)
            ChartNote(
                index = index,
                midi = kept.last().midi,
                expectedMidis = kept.map { it.midi },
                startMs = group.first().startMs,
                durationMs = distinct.maxOf { it.durationMs },
                velocity = distinct.maxOf { it.velocity }
            )
        }

        return Chart(
            version = 2,
            songId = songId,
            title = title,
            sourceFile = sourceFile,
            trackIndex = selected.first(),
            trackIndices = selected,
            trackName = tracks.singleOrNull()?.name,
            mode = ChartMode.POLYPHONIC,
            notes = chartNotes
        )
    }

    private fun deduplicatePitches(group: List<MidiNote>): List<MidiNote> =
        group
            .groupBy { it.midi }
            .values
            .map { copies ->
                copies.maxWith(
                    compareBy<MidiNote> { it.velocity }
                        .thenBy { it.durationMs }
                )
            }
            .sortedBy { it.midi }

    private fun capChord(notes: List<MidiNote>): List<MidiNote> {
        if (notes.size <= Chart.MAX_EXPECTED_NOTES) return notes

        val lowest = notes.first()
        val highest = notes.last()
        val fill = notes
            .subList(1, notes.lastIndex)
            .sortedWith(
                compareByDescending<MidiNote> { it.velocity }
                    .thenBy { it.midi }
            )
            .take(Chart.MAX_EXPECTED_NOTES - 2)

        return (fill + lowest + highest).sortedBy { it.midi }
    }

    private fun noNotes(): MidiParseException =
        MidiParseException(MidiError.NO_NOTES, MidiMessages.NO_NOTES)

    companion object {
        /** Maximum distance from the group's first onset, inclusive. */
        const val ONSET_TOLERANCE_MS = 10L

        const val MIN_DURATION_MS = 40L
        const val MIN_MIDI = 21
        const val MAX_MIDI = 108

        /** Shared with the import layer so track validation matches extraction. */
        fun isPlayable(note: MidiNote): Boolean =
            note.velocity in 1..127 &&
                note.durationMs >= MIN_DURATION_MS &&
                note.midi in MIN_MIDI..MAX_MIDI
    }
}
