package com.keyvee.pianocoach.ui.importflow

import com.keyvee.chart.Chart
import com.keyvee.chart.ChartNote
import com.keyvee.pianocoach.data.MidiNoteNames
import kotlin.math.ceil

data class ImportPreview(
    val stepCount: Int,
    val noteCount: Int,
    val maxChordSize: Int,
    val minMidi: Int,
    val maxMidi: Int,
    val pitchRange: String,
    val firstStepLabels: List<String>,
    val estimatedDurationMs: Long,
    val estimatedLength: String
)

object ImportPreviewFormatter {
    const val PREVIEW_STEP_COUNT = 8

    fun from(chart: Chart): ImportPreview {
        val notes = chart.notes
        require(notes.isNotEmpty()) { "A chart must contain notes" }

        val minMidi = notes.minOf { it.expectedMidis.min() }
        val maxMidi = notes.maxOf { it.expectedMidis.max() }
        val noteCount = notes.sumOf { it.expectedMidis.size }
        val durationMs = estimatedDurationMs(notes)

        return ImportPreview(
            stepCount = notes.size,
            noteCount = noteCount,
            maxChordSize = notes.maxOf { it.expectedMidis.size },
            minMidi = minMidi,
            maxMidi = maxMidi,
            pitchRange = MidiNoteNames.rangeName(minMidi, maxMidi),
            firstStepLabels = notes
                .take(PREVIEW_STEP_COUNT)
                .map { stepLabel(it.expectedMidis) },
            estimatedDurationMs = durationMs,
            estimatedLength = formatDuration(durationMs)
        )
    }

    /** Compact label used by the preview, e.g. `C4` or `C4+E4+G4`. */
    fun stepLabel(expectedMidis: List<Int>): String {
        val sorted = expectedMidis.distinct().sorted()
        return when (sorted.size) {
            0 -> "\u2014"
            1 -> MidiNoteNames.name(sorted.single())
            else -> sorted.joinToString("+") { MidiNoteNames.name(it) }
        }
    }

    fun formatDuration(durationMs: Long): String {
        val safeDuration = durationMs.coerceAtLeast(0L)
        val totalSeconds = ceil(safeDuration / 1_000.0).toLong()
        if (totalSeconds < 60L) {
            return "$totalSeconds sec"
        }

        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return if (seconds == 0L) {
            "$minutes min"
        } else {
            "$minutes min $seconds sec"
        }
    }

    private fun estimatedDurationMs(notes: List<ChartNote>): Long {
        val startMs = notes.minOf(ChartNote::startMs)
        val endMs = notes.maxOf { it.startMs + it.durationMs }
        return (endMs - startMs).coerceAtLeast(0L)
    }
}
