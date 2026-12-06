package com.keyvee.pianocoach.data

import com.keyvee.chart.MidiTrackInfo
import com.keyvee.chart.MidiTrackSelector
import com.keyvee.chart.ParsedMidi

object ImportTrackSupport {
    fun selectableTracks(parsed: ParsedMidi): List<MidiTrackInfo> =
        parsed.tracks
            .filterNot(::isPercussion)
            .sortedBy { it.index }

    fun defaultTrackIndex(parsed: ParsedMidi): Int? {
        val playableParsed = parsed.copy(
            tracks = parsed.tracks.filterNot(::isPercussion)
        )
        return MidiTrackSelector.defaultTrack(playableParsed)
    }

    private fun isPercussion(track: MidiTrackInfo): Boolean =
        track.isPercussion || MIDI_PERCUSSION_CHANNEL in track.channels

    private const val MIDI_PERCUSSION_CHANNEL = 9
}
