package com.keyvee.chart

internal object ParsedMidiFixtures {
    fun trackInfo(
        index: Int,
        name: String? = "Track $index",
        noteCount: Int = 1,
        minMidi: Int? = 60,
        maxMidi: Int? = 60,
        averageMidi: Double? = 60.0,
        isPercussion: Boolean = false,
        channels: Set<Int> = setOf(0)
    ): MidiTrackInfo = MidiTrackInfo(
        index = index,
        name = name,
        channels = channels,
        noteCount = noteCount,
        minMidi = if (noteCount == 0) null else minMidi,
        maxMidi = if (noteCount == 0) null else maxMidi,
        averageMidi = if (noteCount == 0) null else averageMidi,
        isPercussion = isPercussion
    )

    fun trackInfoForNotes(
        index: Int,
        name: String?,
        notes: List<MidiNote>
    ): MidiTrackInfo = MidiTrackInfo(
        index = index,
        name = name,
        channels = notes.map { it.channel }.toSet(),
        noteCount = notes.size,
        minMidi = notes.minOfOrNull { it.midi },
        maxMidi = notes.maxOfOrNull { it.midi },
        averageMidi = notes.takeIf { it.isNotEmpty() }?.map { it.midi }?.average(),
        isPercussion = notes.any { it.channel == 9 }
    )

    fun parsed(
        tracks: List<MidiTrackInfo>,
        notesByTrack: Map<Int, List<MidiNote>> = tracks.associate { it.index to emptyList() }
    ): ParsedMidi = ParsedMidi(
        format = 1,
        ppq = 480,
        tracks = tracks,
        notesByTrack = notesByTrack
    )
}
