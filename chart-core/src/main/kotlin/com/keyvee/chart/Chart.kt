package com.keyvee.chart

import kotlinx.serialization.Serializable

@Serializable
data class Chart(
    val version: Int = 1,
    val songId: String,
    val title: String,
    val sourceFile: String,
    val trackIndex: Int,
    val trackName: String?,
    val notes: List<ChartNote>
) {
    init {
        require(notes.isNotEmpty()) { "chart must contain at least one note" }
        require(notes.all { it.expectedMidis.isNotEmpty() }) {
            "every chart note must have at least one expected MIDI note"
        }
    }
}
