package com.keyvee.chart

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ChartContractTest {
    private fun note(index: Int, midi: Int = 60) = ChartNote(
        index = index,
        midi = midi,
        startMs = index * 500L,
        durationMs = 500L,
        velocity = 80
    )

    @Test
    fun `chart requires at least one note`() {
        assertFailsWith<IllegalArgumentException> {
            Chart(
                songId = "song",
                title = "Song",
                sourceFile = "song.mid",
                trackIndex = 0,
                trackName = null,
                notes = emptyList()
            )
        }
    }

    @Test
    fun `chart note defaults expected set to its own midi`() {
        assertEquals(listOf(64), note(0, midi = 64).expectedMidis)
    }

    @Test
    fun `chart rejects empty expected set`() {
        assertFailsWith<IllegalArgumentException> {
            Chart(
                songId = "song",
                title = "Song",
                sourceFile = "song.mid",
                trackIndex = 0,
                trackName = null,
                notes = listOf(note(0).copy(expectedMidis = emptyList()))
            )
        }
    }
}
