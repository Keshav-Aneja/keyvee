package com.keyvee.pianocoach.ui.importflow

import com.keyvee.chart.Chart
import com.keyvee.chart.ChartMode
import com.keyvee.chart.ChartNote
import org.junit.Assert.assertEquals
import org.junit.Test

class ImportPreviewTest {
    @Test
    fun previewIncludesCountRangeAndFirstEightNotes() {
        val notes = (0 until 10).map { index ->
            ChartNote(
                index = index,
                midi = 60 + index,
                startMs = index * 500L,
                durationMs = 400L,
                velocity = 80
            )
        }
        val chart = Chart(
            songId = "song",
            title = "Preview",
            sourceFile = "preview.mid",
            trackIndex = 0,
            trackName = "Melody",
            notes = notes
        )

        val preview = ImportPreviewFormatter.from(chart)

        assertEquals(10, preview.stepCount)
        assertEquals(10, preview.noteCount)
        assertEquals(1, preview.maxChordSize)
        assertEquals("C4-A4", preview.pitchRange)
        assertEquals(
            listOf("C4", "C#4", "D4", "D#4", "E4", "F4", "F#4", "G4"),
            preview.firstStepLabels
        )
        assertEquals(4_900L, preview.estimatedDurationMs)
        assertEquals("5 sec", preview.estimatedLength)
    }

    @Test
    fun polyphonicPreviewCountsStepsTonesAndChordSize() {
        val chart = Chart(
            version = 2,
            songId = "song",
            title = "Poly preview",
            sourceFile = "preview.mid",
            trackIndex = 0,
            trackIndices = listOf(0, 1),
            trackName = null,
            mode = ChartMode.POLYPHONIC,
            notes = listOf(
                ChartNote(
                    index = 0,
                    midi = 64,
                    expectedMidis = listOf(48, 60, 64),
                    startMs = 0,
                    durationMs = 500,
                    velocity = 90
                ),
                ChartNote(
                    index = 1,
                    midi = 69,
                    expectedMidis = listOf(50, 62, 65, 69),
                    startMs = 500,
                    durationMs = 400,
                    velocity = 90
                )
            )
        )

        val preview = ImportPreviewFormatter.from(chart)

        assertEquals(2, preview.stepCount)
        assertEquals(7, preview.noteCount)
        assertEquals(4, preview.maxChordSize)
        assertEquals("C3-A4", preview.pitchRange)
        assertEquals(
            listOf("C3+C4+E4", "D3+D4+F4+A4"),
            preview.firstStepLabels
        )
        assertEquals(900L, preview.estimatedDurationMs)
        assertEquals("1 sec", preview.estimatedLength)
    }

    @Test
    fun durationFormattingIsReadable() {
        assertEquals("0 sec", ImportPreviewFormatter.formatDuration(0))
        assertEquals("1 sec", ImportPreviewFormatter.formatDuration(1))
        assertEquals("1 min", ImportPreviewFormatter.formatDuration(60_000))
        assertEquals("1 min 5 sec", ImportPreviewFormatter.formatDuration(65_000))
    }
}
