package com.keyvee.chart

data class MidiTrackInfo(
    val index: Int,
    val name: String?,
    val channels: Set<Int>,
    val noteCount: Int,
    val minMidi: Int?,
    val maxMidi: Int?,
    val averageMidi: Double?,
    val isPercussion: Boolean
)

data class MidiNote(
    val startMs: Long,
    val durationMs: Long,
    val midi: Int,
    val velocity: Int,
    val channel: Int
)

data class ParsedMidi(
    val format: Int,
    val ppq: Int,
    val tracks: List<MidiTrackInfo>,
    val notesByTrack: Map<Int, List<MidiNote>>
)

interface SmfParser {
    fun parse(bytes: ByteArray): ParsedMidi
}

interface MelodyExtractor {
    fun extract(
        parsed: ParsedMidi,
        trackIndex: Int,
        songId: String,
        title: String,
        sourceFile: String
    ): Chart
}
