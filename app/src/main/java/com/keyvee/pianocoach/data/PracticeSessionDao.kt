package com.keyvee.pianocoach.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PracticeSessionDao {
    @Insert
    suspend fun insert(session: PracticeSessionEntity)

    @Update
    suspend fun update(session: PracticeSessionEntity)

    @Query("SELECT * FROM practice_sessions WHERE songId = :songId ORDER BY startedAt DESC")
    fun observeForSong(songId: String): Flow<List<PracticeSessionEntity>>

    @Query("SELECT * FROM practice_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getById(sessionId: String): PracticeSessionEntity?

    @Query("DELETE FROM practice_sessions WHERE songId = :songId")
    suspend fun deleteForSong(songId: String)
}
