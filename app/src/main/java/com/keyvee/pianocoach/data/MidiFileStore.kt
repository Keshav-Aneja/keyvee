package com.keyvee.pianocoach.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class StagedMidiFile(
    val file: File,
    val displayName: String
)

class MidiFileStore(
    context: Context,
    private val songsDirectory: File = File(context.filesDir, "songs"),
    private val stagingDirectory: File = File(context.cacheDir, "midi_imports")
) {
    private val contentResolver = context.applicationContext.contentResolver

    fun songFile(songId: String): File {
        requireValidSongId(songId)
        return File(songsDirectory, "$songId.mid")
    }

    fun displayName(uri: Uri): String? {
        val queriedName = runCatching {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)
                } else {
                    null
                }
            }
        }.getOrNull()

        val candidate = queriedName
            ?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment

        return candidate
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    suspend fun stage(uri: Uri, displayName: String): StagedMidiFile =
        withContext(Dispatchers.IO) {
            if (!stagingDirectory.exists() && !stagingDirectory.mkdirs()) {
                throw IOException("Could not create MIDI staging directory")
            }

            val stagedFile = File.createTempFile("import-", ".mid", stagingDirectory)
            try {
                val input = contentResolver.openInputStream(uri)
                    ?: throw IOException("Could not open selected file")
                input.use { source ->
                    stagedFile.outputStream().use { destination ->
                        source.copyTo(destination)
                    }
                }
                if (stagedFile.length() == 0L) {
                    throw IOException("Selected MIDI file is empty")
                }
                StagedMidiFile(stagedFile, displayName)
            } catch (error: Throwable) {
                stagedFile.delete()
                throw error
            }
        }

    suspend fun commit(staged: StagedMidiFile, songId: String): File =
        withContext(Dispatchers.IO) {
            if (!songsDirectory.exists() && !songsDirectory.mkdirs()) {
                throw IOException("Could not create songs directory")
            }

            val destination = songFile(songId)
            if (destination.exists()) {
                throw IOException("A MIDI file already exists for this song")
            }

            try {
                staged.file.copyTo(destination, overwrite = false)
                destination
            } catch (error: Throwable) {
                destination.delete()
                throw error
            }
        }

    fun discardNow(staged: StagedMidiFile) {
        staged.file.delete()
    }

    suspend fun discard(staged: StagedMidiFile) {
        withContext(Dispatchers.IO) {
            staged.file.delete()
        }
    }

    suspend fun deleteForSong(songId: String): Boolean =
        withContext(Dispatchers.IO) {
            songFile(songId).delete()
        }

    private fun requireValidSongId(songId: String) {
        require(songId.matches(Regex("[A-Za-z0-9_-]+"))) {
            "Invalid song id"
        }
    }
}
