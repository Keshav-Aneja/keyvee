package com.keyvee.pianocoach.data

import androidx.room.withTransaction
import com.keyvee.chart.Chart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class SongRepository(
    private val database: AppDatabase,
    private val fileStore: MidiFileStore,
    private val settingsRepository: SettingsRepository? = null
) {
    private val songDao = database.songDao()
    private val sessionDao = database.practiceSessionDao()

    val songs: Flow<List<SongEntity>> = songDao.observeAll()

    fun observeSongs(): Flow<List<SongEntity>> = songDao.observeAll()

    fun observeSong(songId: String): Flow<SongEntity?> = songDao.observeById(songId)

    fun observeChart(songId: String): Flow<Chart?> =
        songDao.observeById(songId)
            .map { song -> song?.chartJson?.let(ChartJsonCodec::decodeOrNull) }
            .flowOn(Dispatchers.IO)

    suspend fun getSong(songId: String): SongEntity? = songDao.getById(songId)

    suspend fun getChart(songId: String): Chart? = withContext(Dispatchers.IO) {
        songDao.getById(songId)?.chartJson?.let(ChartJsonCodec::decode)
    }

    suspend fun saveSong(song: SongEntity) {
        songDao.upsert(song)
    }

    suspend fun deleteSong(songId: String): Boolean {
        val deleted = database.withTransaction {
            sessionDao.deleteForSong(songId)
            songDao.deleteById(songId) > 0
        }
        fileStore.deleteForSong(songId)
        if (deleted) {
            try {
                val settings = settingsRepository
                if (settings != null && settings.settings.first().lastSongId == songId) {
                    settings.setLastSongId(null)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                // Clearing a convenience preference must not fail song deletion.
            }
        }
        return deleted
    }

    fun observeSessions(songId: String): Flow<List<PracticeSessionEntity>> =
        sessionDao.observeForSong(songId)

    suspend fun getSession(sessionId: String): PracticeSessionEntity? =
        sessionDao.getById(sessionId)

    suspend fun saveSession(session: PracticeSessionEntity) {
        sessionDao.insert(session)
    }

    suspend fun updateSession(session: PracticeSessionEntity) {
        sessionDao.update(session)
    }
}
