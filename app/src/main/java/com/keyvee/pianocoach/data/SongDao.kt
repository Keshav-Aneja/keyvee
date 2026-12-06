package com.keyvee.pianocoach.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface SongDao {
    @Query("SELECT * FROM songs ORDER BY importedAt DESC, id ASC")
    fun observeAll(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs WHERE id = :songId LIMIT 1")
    fun observeById(songId: String): Flow<SongEntity?>

    @Query("SELECT * FROM songs WHERE id = :songId LIMIT 1")
    suspend fun getById(songId: String): SongEntity?

    @Upsert
    suspend fun upsert(song: SongEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(song: SongEntity)

    @Query("DELETE FROM songs WHERE id = :songId")
    suspend fun deleteById(songId: String): Int

    @Query("SELECT COUNT(*) FROM songs")
    suspend fun count(): Int
}
