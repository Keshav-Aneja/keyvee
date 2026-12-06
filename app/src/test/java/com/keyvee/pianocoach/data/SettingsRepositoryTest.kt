package com.keyvee.pianocoach.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class SettingsRepositoryTest {
    private lateinit var dataStore: InMemoryPreferencesDataStore
    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        dataStore = InMemoryPreferencesDataStore()
        repository = SettingsRepository(dataStore)
    }

    @Test
    fun defaultsMatchDesign() = runBlocking {
        assertEquals(AppSettings(), repository.settings.first())
    }

    @Test
    fun settersWriteDesignKeysAndValues() = runBlocking {
        repository.setInputGain(2.5f)
        repository.setFallSpeedMs(620)
        repository.setShowNoteNames(false)
        repository.setNoteThresholdDb(9.5f)
        repository.setLabModeEnabled(true)
        repository.setLastSongId("song-1")

        assertEquals(
            AppSettings(
                inputGain = 2.5f,
                fallSpeedMs = 620,
                showNoteNames = false,
                noteThresholdDb = 9.5f,
                labModeEnabled = true,
                lastSongId = "song-1"
            ),
            repository.settings.first()
        )

        val stored = dataStore.data.first()
        assertEquals(2.5f, stored[SettingsRepository.INPUT_GAIN])
        assertEquals(620, stored[SettingsRepository.FALL_SPEED_MS])
        assertEquals(false, stored[SettingsRepository.SHOW_NOTE_NAMES])
        assertEquals(9.5f, stored[SettingsRepository.NOTE_THRESHOLD_DB])
        assertEquals(true, stored[SettingsRepository.LAB_MODE_ENABLED])
        assertEquals("song-1", stored[SettingsRepository.LAST_SONG_ID])
    }

    @Test
    fun inputGainIsClampedAndLastSongCanBeCleared() = runBlocking {
        repository.setInputGain(10f)
        assertEquals(4f, repository.settings.first().inputGain)

        repository.setInputGain(-1f)
        assertEquals(1f, repository.settings.first().inputGain)

        repository.setLastSongId("song-1")
        repository.setLastSongId(null)
        assertNull(repository.settings.first().lastSongId)
    }

    @Test
    fun fallSpeedAndThresholdAreClampedToSettingsRanges() = runBlocking {
        repository.setFallSpeedMs(100)
        repository.setNoteThresholdDb(2f)
        assertEquals(300, repository.settings.first().fallSpeedMs)
        assertEquals(8f, repository.settings.first().noteThresholdDb)

        repository.setFallSpeedMs(2_000)
        repository.setNoteThresholdDb(30f)
        assertEquals(800, repository.settings.first().fallSpeedMs)
        assertEquals(20f, repository.settings.first().noteThresholdDb)
    }
}
