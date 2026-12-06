package com.keyvee.pianocoach.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SongDaoTest {
    private lateinit var database: AppDatabase
    private lateinit var songs: SongDao
    private lateinit var sessions: PracticeSessionDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        songs = database.songDao()
        sessions = database.practiceSessionDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun insertListOpenAndDeleteSong() = runTest {
        val first = song(id = "first", importedAt = 1)
        val second = song(id = "second", importedAt = 2)
        songs.insert(first)
        songs.upsert(second)

        assertEquals(
            listOf("second", "first"),
            songs.observeAll().first().map { it.id }
        )
        assertEquals(second, songs.getById("second"))
        assertEquals(second, songs.observeById("second").first())

        assertEquals(1, songs.deleteById("second"))
        assertNull(songs.getById("second"))
        assertEquals(1, songs.count())
    }

    @Test
    fun upsertReplacesExistingSong() = runTest {
        songs.insert(song(id = "song", importedAt = 1, noteCount = 2))
        songs.upsert(song(id = "song", importedAt = 3, noteCount = 7))

        val stored = songs.getById("song")
        assertEquals(7, stored?.noteCount)
        assertEquals(3L, stored?.importedAt)
        assertEquals(1, songs.count())
    }

    @Test
    fun practiceSessionInsertUpdateObserveAndDelete() = runTest {
        val session = PracticeSessionEntity(
            id = "session",
            songId = "song",
            startedAt = 100,
            completedAt = null,
            totalNotes = 20,
            firstTryCorrect = 15,
            wrongAttempts = 5
        )
        sessions.insert(session)

        val completed = session.copy(
            completedAt = 200,
            firstTryCorrect = 18,
            wrongAttempts = 2
        )
        sessions.update(completed)

        assertEquals(completed, sessions.getById("session"))
        assertEquals(listOf(completed), sessions.observeForSong("song").first())

        sessions.deleteForSong("song")
        assertEquals(emptyList<PracticeSessionEntity>(), sessions.observeForSong("song").first())
    }

    private fun song(
        id: String,
        importedAt: Long,
        noteCount: Int = 3
    ): SongEntity = SongEntity(
        id = id,
        title = "Song $id",
        fileName = "$id.mid",
        trackName = "Melody",
        importedAt = importedAt,
        noteCount = noteCount,
        minMidi = 60,
        maxMidi = 64,
        chartJson = """{"songId":"$id"}"""
    )
}
