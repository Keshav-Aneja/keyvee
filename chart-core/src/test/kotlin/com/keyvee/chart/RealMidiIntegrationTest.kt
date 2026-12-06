package com.keyvee.chart

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RealMidiIntegrationTest {
    @Test
    fun `Fur Elise fixture parses and produces a plausible chart`() {
        val bytes = javaClass.getResourceAsStream("/midi/fur_elise.mid")
            ?.use { it.readBytes() }
        assertNotNull(bytes)

        val parsed = SmfMidiParser().parse(bytes)
        assertEquals(0, parsed.format)
        assertEquals(480, parsed.ppq)
        assertEquals(1, parsed.tracks.size)
        assertTrue(parsed.tracks.single().name.orEmpty().contains("Elise"))
        assertTrue(parsed.tracks.single().noteCount > 900)

        val selectedTrack = MidiTrackSelector.defaultTrack(parsed)
        assertEquals(0, selectedTrack)

        val chart = MonophonicMelodyExtractor().extract(
            parsed = parsed,
            trackIndex = selectedTrack!!,
            songId = "fur-elise",
            title = "Für Elise",
            sourceFile = "fur_elise.mid"
        )

        assertEquals(908, chart.notes.size)
        assertEquals(0, chart.notes.first().index)
        assertEquals(76, chart.notes.first().midi)
        assertEquals(0, chart.notes.first().startMs)
        assertEquals(69, chart.notes.last().midi)
        assertEquals(chart.notes.size - 1, chart.notes.last().index)
        assertTrue(chart.notes.all { it.expectedMidis == listOf(it.midi) })
        assertTrue(chart.notes.zipWithNext().all { (a, b) -> a.startMs <= b.startMs })
    }
}
