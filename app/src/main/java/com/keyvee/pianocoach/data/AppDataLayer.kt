package com.keyvee.pianocoach.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.keyvee.chart.MelodyExtractor
import com.keyvee.chart.MonophonicMelodyExtractor
import com.keyvee.chart.SmfMidiParser
import com.keyvee.chart.SmfParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Single app-owned entry point for persistence, MIDI parsing and repositories.
 *
 * Navigation can keep calling the two-argument library/import composables; those
 * screens resolve [getInstance] by default. AppContainer should expose the same
 * singleton when the main integration is wired.
 */
class AppDataLayer(
    context: Context,
    val database: AppDatabase = AppDatabase.create(context),
    val parser: SmfParser = SmfMidiParser(),
    val extractor: MelodyExtractor = MonophonicMelodyExtractor(),
    val fileStore: MidiFileStore = MidiFileStore(context),
    settingsStore: DataStore<Preferences> = defaultSettingsStore(context)
) {
    val applicationContext: Context = context.applicationContext

    val songDao: SongDao = database.songDao()
    val practiceSessionDao: PracticeSessionDao = database.practiceSessionDao()

    val settingsRepository = SettingsRepository(settingsStore)
    val songRepository = SongRepository(database, fileStore, settingsRepository)
    val importRepository = ImportRepository(
        fileStore = fileStore,
        songDao = songDao,
        settingsRepository = settingsRepository,
        parser = parser,
        extractor = extractor
    )

    companion object {
        @Volatile
        private var instance: AppDataLayer? = null

        private val settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile
        private var sharedSettingsStore: DataStore<Preferences>? = null

        fun getInstance(context: Context): AppDataLayer {
            return instance ?: synchronized(this) {
                instance ?: AppDataLayer(context.applicationContext).also {
                    instance = it
                }
            }
        }

        private fun defaultSettingsStore(context: Context): DataStore<Preferences> {
            return sharedSettingsStore ?: synchronized(this) {
                sharedSettingsStore ?: PreferenceDataStoreFactory.create(
                    scope = settingsScope,
                    produceFile = {
                        context.applicationContext.preferencesDataStoreFile(
                            SettingsRepository.PREFERENCES_FILE_NAME
                        )
                    }
                ).also {
                    sharedSettingsStore = it
                }
            }
        }
    }
}
