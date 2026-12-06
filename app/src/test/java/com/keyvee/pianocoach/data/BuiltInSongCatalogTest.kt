package com.keyvee.pianocoach.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInSongCatalogTest {
    @Test
    fun `catalog provides three songs at each difficulty`() {
        assertEquals(9, BuiltInSongCatalog.songs.size)
        SongDifficulty.entries.forEach { difficulty ->
            assertEquals(
                3,
                BuiltInSongCatalog.songsFor(difficulty).size
            )
        }

        val titles = BuiltInSongCatalog.songs.map { it.title }
        assertTrue(titles.any { it == "Ode to Joy" })
        assertTrue(titles.any { it == "Für Elise" })
        assertTrue(titles.any { it == "Moonlight Sonata" })
        assertTrue(BuiltInSongCatalog.songs.all { it.noteCount >= 20 })
    }

    @Test
    fun `every built-in has a valid unique chart and resolves by id`() {
        val ids = BuiltInSongCatalog.songs.map { it.id }
        assertEquals(ids.size, ids.distinct().size)

        BuiltInSongCatalog.songs.forEach { song ->
            assertTrue(song.id.startsWith("builtin-"))
            assertEquals(song.id, song.chart.songId)
            assertEquals(song.chart.songId, BuiltInSongCatalog.chart(song.id)?.songId)
            assertEquals(song.noteCount, song.chart.notes.size)
            assertEquals(song.chart.notes, song.chart.notes.sortedBy { it.startMs })
            assertTrue(song.chart.notes.all { it.expectedMidis == listOf(it.midi) })
            assertTrue(song.chart.notes.all { it.durationMs > 0L })
            assertTrue(song.minMidi >= 21)
            assertTrue(song.maxMidi <= 108)
            assertTrue(song.minMidi <= song.maxMidi)
        }
    }

    @Test
    fun `unknown ids do not masquerade as built-ins`() {
        assertTrue(!BuiltInSongCatalog.isBuiltIn("imported-song"))
        assertNull(BuiltInSongCatalog.chart("imported-song"))
        assertNull(BuiltInSongCatalog.song("imported-song"))
    }
}
