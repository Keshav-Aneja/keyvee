package com.keyvee.pianocoach.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

class SettingsRepository(
    private val dataStore: DataStore<Preferences>
) {
    val settings: Flow<AppSettings> = dataStore.data
        .catch { error ->
            if (error is IOException) {
                emit(emptyPreferences())
            } else {
                throw error
            }
        }
        .map(::toSettings)

    suspend fun setInputGain(value: Float) {
        val clamped = value.coerceIn(AppSettings.MIN_INPUT_GAIN, AppSettings.MAX_INPUT_GAIN)
        dataStore.edit { it[INPUT_GAIN] = clamped }
    }

    suspend fun setFallSpeedMs(value: Int) {
        dataStore.edit {
            it[FALL_SPEED_MS] = value.coerceIn(
                AppSettings.MIN_FALL_SPEED_MS,
                AppSettings.MAX_FALL_SPEED_MS
            )
        }
    }

    suspend fun setShowNoteNames(value: Boolean) {
        dataStore.edit { it[SHOW_NOTE_NAMES] = value }
    }

    suspend fun setNoteThresholdDb(value: Float) {
        dataStore.edit {
            it[NOTE_THRESHOLD_DB] = value.coerceIn(
                AppSettings.MIN_NOTE_THRESHOLD_DB,
                AppSettings.MAX_NOTE_THRESHOLD_DB
            )
        }
    }

    suspend fun setLabModeEnabled(value: Boolean) {
        dataStore.edit { it[LAB_MODE_ENABLED] = value }
    }

    suspend fun setLastSongId(value: String?) {
        dataStore.edit { preferences ->
            if (value.isNullOrBlank()) {
                preferences.remove(LAST_SONG_ID)
            } else {
                preferences[LAST_SONG_ID] = value
            }
        }
    }

    private fun toSettings(preferences: Preferences): AppSettings = AppSettings(
        inputGain = (preferences[INPUT_GAIN] ?: AppSettings.DEFAULT_INPUT_GAIN)
            .coerceIn(AppSettings.MIN_INPUT_GAIN, AppSettings.MAX_INPUT_GAIN),
        fallSpeedMs = (preferences[FALL_SPEED_MS] ?: AppSettings.DEFAULT_FALL_SPEED_MS)
            .coerceIn(AppSettings.MIN_FALL_SPEED_MS, AppSettings.MAX_FALL_SPEED_MS),
        showNoteNames = preferences[SHOW_NOTE_NAMES] ?: AppSettings.DEFAULT_SHOW_NOTE_NAMES,
        noteThresholdDb = (preferences[NOTE_THRESHOLD_DB]
            ?: AppSettings.DEFAULT_NOTE_THRESHOLD_DB)
            .coerceIn(
                AppSettings.MIN_NOTE_THRESHOLD_DB,
                AppSettings.MAX_NOTE_THRESHOLD_DB
            ),
        labModeEnabled = preferences[LAB_MODE_ENABLED]
            ?: AppSettings.DEFAULT_LAB_MODE_ENABLED,
        lastSongId = preferences[LAST_SONG_ID]
    )

    companion object {
        const val PREFERENCES_FILE_NAME = "settings"

        internal val INPUT_GAIN = floatPreferencesKey("input_gain")
        internal val FALL_SPEED_MS = intPreferencesKey("fall_speed_ms")
        internal val SHOW_NOTE_NAMES = booleanPreferencesKey("show_note_names")
        internal val NOTE_THRESHOLD_DB = floatPreferencesKey("note_threshold_db")
        internal val LAB_MODE_ENABLED = booleanPreferencesKey("lab_mode_enabled")
        internal val LAST_SONG_ID = stringPreferencesKey("last_song_id")
    }
}
