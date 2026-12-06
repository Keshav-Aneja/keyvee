package com.keyvee.pianocoach.data

import android.net.Uri
import com.keyvee.chart.Chart
import com.keyvee.chart.ChartMode
import com.keyvee.chart.MelodyExtractor
import com.keyvee.chart.MidiTrackInfo
import com.keyvee.chart.MonophonicMelodyExtractor
import com.keyvee.chart.ParsedMidi
import com.keyvee.chart.PolyphonicMelodyExtractor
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

    val defaultPolyphonicTrackIndices: List<Int>
        get() = selectableTracks
            .filter { track ->
                parsed.notesByTrack[track.index].orEmpty()
                    .any(PolyphonicMelodyExtractor::isPlayable)
            }
            .map { it.index }
            .sorted()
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
    private val currentTimeMs: () -> Long = System::currentTimeMillis,
    private val polyphonicExtractor: PolyphonicMelodyExtractor = PolyphonicMelodyExtractor()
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

    /**
     * Builds a chart for the selected import mode. Monophonic requests preserve the
     * existing single-track path exactly; polyphonic requests merge every selected
     * track into guided chord steps.
     */
    suspend fun buildChart(
        prepared: PreparedImport,
        trackIndices: List<Int>,
        mode: ChartMode
    ): Chart = withContext(Dispatchers.IO) {
        when (mode) {
            ChartMode.MONOPHONIC -> {
                val selected = trackIndices.distinct()
                if (selected.size != 1) {
                    throw MidiImportError.NoNotes()
                }
                buildChart(prepared, selected.single())
            }

            ChartMode.POLYPHONIC -> {
                val selected = trackIndices.distinct().sorted()
                if (selected.isEmpty()) throw MidiImportError.NoNotes()
                selected.forEach { trackIndex -> validatePlayableTrack(prepared, trackIndex) }

                try {
                    polyphonicExtractor.extract(
                        parsed = prepared.parsed,
                        trackIndices = selected,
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
                trackName = chart.trackName
                    ?: track?.name?.takeIf { chart.trackIndices.size == 1 },
                importedAt = currentTimeMs(),
                noteCount = chart.notes.sumOf { it.expectedMidis.size },
                minMidi = chart.notes.minOf { it.expectedMidis.min() },
                maxMidi = chart.notes.maxOf { it.expectedMidis.max() },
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

    private fun validatePlayableTrack(prepared: PreparedImport, trackIndex: Int) {
        val track = prepared.parsed.tracks.firstOrNull { it.index == trackIndex }
            ?: throw MidiImportError.NoNotes()
        if (track.isPercussion || track.noteCount == 0) {
            throw MidiImportError.NoNotes()
        }
        val hasPlayable = prepared.parsed.notesByTrack[trackIndex].orEmpty()
            .any(PolyphonicMelodyExtractor::isPlayable)
        if (!hasPlayable) throw MidiImportError.NoNotes()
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
