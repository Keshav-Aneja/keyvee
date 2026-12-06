package com.keyvee.chart

import kotlinx.serialization.Serializable

@Serializable
enum class ChartMode {
    MONOPHONIC,
    POLYPHONIC
}

@Serializable
data class Chart(
    val version: Int = 2,
    val songId: String,
    val title: String,
    val sourceFile: String,
    val trackIndex: Int,
    val trackIndices: List<Int> = listOf(trackIndex),
    val trackName: String?,
    val mode: ChartMode = ChartMode.MONOPHONIC,
    val notes: List<ChartNote>
) {
    init {
        require(notes.isNotEmpty()) { "chart must contain at least one note" }
        require(trackIndices.isNotEmpty()) { "chart must reference at least one track" }
        require(trackIndices.distinct().size == trackIndices.size) {
            "chart track indices must be distinct"
        }
        require(trackIndex in trackIndices) {
            "chart primary track must be one of trackIndices"
        }
        require(notes.all { it.expectedMidis.isNotEmpty() }) {
            "every chart note must have at least one expected MIDI note"
        }
        require(notes.all { it.expectedMidis.size <= MAX_EXPECTED_NOTES }) {
            "chart notes must not contain more than $MAX_EXPECTED_NOTES expected notes"
        }
        require(notes.all { it.expectedMidis == it.expectedMidis.distinct().sorted() }) {
            "expected MIDI notes must be sorted and distinct"
        }
        require(notes.all { it.midi == it.expectedMidis.max() }) {
            "chart note primary MIDI must be the highest expected note"
        }
    }

    companion object {
        const val MAX_EXPECTED_NOTES = 12
    }
}
