package com.keyvee.pianocoach.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "practice_sessions")
data class PracticeSessionEntity(
    @PrimaryKey val id: String,
    val songId: String,
    val startedAt: Long,
    val completedAt: Long?,
    val totalNotes: Int,
    val firstTryCorrect: Int,
    val wrongAttempts: Int,
    @ColumnInfo(defaultValue = "0")
    val toneCorrect: Int = 0,
    @ColumnInfo(defaultValue = "0")
    val toneTotal: Int = 0
)
