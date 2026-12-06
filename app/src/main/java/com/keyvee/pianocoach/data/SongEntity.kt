package com.keyvee.pianocoach.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "songs")
data class SongEntity(
    @PrimaryKey val id: String,
    val title: String,
    val fileName: String,
    val trackName: String?,
    val importedAt: Long,
    val noteCount: Int,
    val minMidi: Int,
    val maxMidi: Int,
    val chartJson: String
)
