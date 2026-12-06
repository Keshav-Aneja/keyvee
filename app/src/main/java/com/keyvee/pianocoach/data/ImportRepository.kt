package com.keyvee.pianocoach.data

import android.net.Uri
import com.keyvee.chart.Chart
import com.keyvee.chart.MelodyExtractor
import com.keyvee.chart.MidiTrackInfo
import com.keyvee.chart.MonophonicMelodyExtractor
import com.keyvee.chart.ParsedMidi
import com.keyvee.chart.SmfMidiParser
import com.keyvee.chart.SmfParser
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class PreparedImport(
    val songId: String,
    val displayName: String,
    val title: String,
    val stagedFile: StagedMidiFile,
    val parsed: ParsedMidi
) {
    val selectableTracks: List<MidiTrackInfo>
        get() = ImportTrackSupport.selectableTracks(parsed)

    val defaultTrackIndex: Int?
        get() = ImportTrackSupport.defaultTrackIndex(parsed)
}

data class SavedSong(
    val songId: String,
    val midiFile: File
)

class ImportRepository(
    private val fileStore: MidiFileStore,
    private val songDao: SongDao,
    private val settingsRepository: SettingsRepository,
    private val parser: SmfParser = SmfMidiParser(),
    private val extractor: MelodyExtractor = MonophonicMelodyExtractor(),
    private val newSongId: () -> String = { UUID.randomUUID().toString() },
    private val currentTimeMs: () -> Long = System::currentTimeMillis
) {
    suspend fun prepare(uri: Uri): PreparedImport = withContext(Dispatchers.IO) {
        val displayName = fileStore.displayName(uri)
        if (!MidiImportError.isMidiFileName(displayName)) {
            throw MidiImportError.NotMidiFile()
        }

        val fileName = requireNotNull(displayName)
        val staged = try {
            fileStore.stage(uri, fileName)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            throw MidiImportErrorMapper.from(error)
        }

        try {
            val parsed = parser.parse(staged.file.readBytes())
            PreparedImport(
                songId = newSongId(),
                displayName = fileName,
                title = titleFromFileName(fileName),
                stagedFile = staged,
                parsed = parsed
            )
        } catch (error: CancellationException) {
            fileStore.discard(staged)
            throw error
        } catch (error: Throwable) {
            fileStore.discard(staged)
            throw MidiImportErrorMapper.from(error)
        }
    }

    suspend fun buildChart(
        prepared: PreparedImport,
        trackIndex: Int
    ): Chart = withContext(Dispatchers.IO) {
        val track = prepared.parsed.tracks.firstOrNull { it.index == trackIndex }
            ?: throw MidiImportError.NoNotes()
        if (track.isPercussion || track.noteCount == 0) {
            throw MidiImportError.NoNotes()
        }

        try {
            extractor.extract(
                parsed = prepared.parsed,
                trackIndex = trackIndex,
                songId = prepared.songId,
                title = prepared.title,
                sourceFile = prepared.displayName
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            throw MidiImportErrorMapper.from(error)
        }
    }

    suspend fun save(
        prepared: PreparedImport,
        chart: Chart,
        track: MidiTrackInfo?
    ): SavedSong = withContext(Dispatchers.IO) {
        val entity = try {
            SongEntity(
                id = prepared.songId,
                title = prepared.title,
                fileName = prepared.displayName,
                trackName = chart.trackName ?: track?.name,
                importedAt = currentTimeMs(),
                noteCount = chart.notes.size,
                minMidi = chart.notes.minOf { it.midi },
                maxMidi = chart.notes.maxOf { it.midi },
                chartJson = ChartJsonCodec.encode(chart)
            )
        } catch (error: Throwable) {
            throw MidiImportError.SaveFailed(error)
        }

        val midiFile = try {
            fileStore.commit(prepared.stagedFile, prepared.songId)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            throw MidiImportError.SaveFailed(error)
        }

        try {
            songDao.upsert(entity)
        } catch (error: CancellationException) {
            fileStore.deleteForSong(prepared.songId)
            throw error
        } catch (error: Throwable) {
            fileStore.deleteForSong(prepared.songId)
            throw MidiImportError.SaveFailed(error)
        }

        // Keep the staged copy until the row is durable so a transient database
        // failure can be retried without asking the user to pick the file again.
        fileStore.discardNow(prepared.stagedFile)

        // The song is already safely persisted at this point. A settings write
        // failure should not turn a successful import into a visible failure.
        try {
            settingsRepository.setLastSongId(prepared.songId)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            // Best-effort convenience setting.
        }

        SavedSong(prepared.songId, midiFile)
    }

    suspend fun discard(prepared: PreparedImport) {
        fileStore.discard(prepared.stagedFile)
    }

    private fun titleFromFileName(fileName: String): String {
        val cleanName = fileName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .substringBeforeLast('.')
            .trim()
        return cleanName.ifBlank { "Untitled song" }
    }
}
