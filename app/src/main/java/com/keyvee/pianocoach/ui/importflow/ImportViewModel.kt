package com.keyvee.pianocoach.ui.importflow

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.keyvee.chart.Chart
import com.keyvee.chart.ChartMode
import com.keyvee.chart.MidiTrackInfo
import com.keyvee.pianocoach.data.AppDataLayer
import com.keyvee.pianocoach.data.ImportRepository
import com.keyvee.pianocoach.data.ImportWarnings
import com.keyvee.pianocoach.data.MidiImportError
import com.keyvee.pianocoach.data.MidiImportErrorMapper
import com.keyvee.pianocoach.data.PreparedImport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface ImportUiState {
    data object Idle : ImportUiState

    data class Loading(val message: String) : ImportUiState

    data class TrackPicker(
        val fileName: String,
        val tracks: List<MidiTrackInfo>,
        val mode: ChartMode = ChartMode.MONOPHONIC,
        val selectedTrackIndex: Int? = null,
        val selectedTrackIndices: Set<Int> = emptySet(),
        val message: String? = null
    ) : ImportUiState

    data class Preview(
        val fileName: String,
        val tracks: List<MidiTrackInfo>,
        val mode: ChartMode,
        val selectedTrackIndex: Int?,
        val selectedTrackIndices: Set<Int>,
        val preview: ImportPreview,
        val warning: String? = null,
        val errorMessage: String? = null
    ) : ImportUiState

    data class Saving(val fileName: String) : ImportUiState

    data class Saved(val songId: String) : ImportUiState

    data class Failed(val message: String) : ImportUiState
}

class ImportViewModel(
    private val importRepository: ImportRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow<ImportUiState>(ImportUiState.Idle)
    val uiState: StateFlow<ImportUiState> = _uiState.asStateFlow()

    private var preparedImport: PreparedImport? = null
    private var previewChart: Chart? = null
    private var selectedTracks: List<MidiTrackInfo> = emptyList()
    private var operation: Job? = null

    // Cache cleanup must outlive a cancelled ViewModel.
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun onFilePicked(uri: Uri) {
        operation?.cancel()
        discardPreparedAsync()
        _uiState.value = ImportUiState.Loading("Copying and reading MIDI…")

        operation = viewModelScope.launch {
            try {
                val prepared = importRepository.prepare(uri)
                preparedImport = prepared
                previewChart = null
                selectedTracks = emptyList()
                _uiState.value = ImportUiState.TrackPicker(
                    fileName = prepared.displayName,
                    tracks = prepared.selectableTracks,
                    mode = ChartMode.MONOPHONIC,
                    selectedTrackIndex = prepared.defaultTrackIndex,
                    selectedTrackIndices = prepared.defaultPolyphonicTrackIndices.toSet()
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                _uiState.value = ImportUiState.Failed(
                    MidiImportErrorMapper.from(error).message.orEmpty()
                )
            }
        }
    }

    fun selectTrack(trackIndex: Int) {
        val picker = _uiState.value as? ImportUiState.TrackPicker ?: return
        if (picker.tracks.none { it.index == trackIndex }) return
        _uiState.value = picker.copy(
            selectedTrackIndex = trackIndex,
            message = null
        )
    }

    fun selectMode(mode: ChartMode) {
        val picker = _uiState.value as? ImportUiState.TrackPicker ?: return
        if (picker.mode == mode) return
        _uiState.value = picker.copy(mode = mode, message = null)
    }

    fun togglePolyphonicTrack(trackIndex: Int) {
        val picker = _uiState.value as? ImportUiState.TrackPicker ?: return
        if (picker.mode != ChartMode.POLYPHONIC) return
        if (picker.tracks.none { it.index == trackIndex }) return

        val selected = picker.selectedTrackIndices.toMutableSet()
        if (!selected.add(trackIndex)) {
            selected.remove(trackIndex)
        }
        _uiState.value = picker.copy(
            selectedTrackIndices = selected,
            message = null
        )
    }

    fun buildPreview() {
        val prepared = preparedImport ?: return
        val picker = _uiState.value as? ImportUiState.TrackPicker ?: return

        val tracksForPreview: List<MidiTrackInfo>
        val build: suspend () -> Chart
        when (picker.mode) {
            ChartMode.MONOPHONIC -> {
                val trackIndex = picker.selectedTrackIndex ?: return
                val track = picker.tracks.firstOrNull { it.index == trackIndex } ?: return
                if (track.noteCount == 0) {
                    _uiState.value = picker.copy(
                        message = MidiImportError.NO_NOTES_MESSAGE
                    )
                    return
                }
                tracksForPreview = listOf(track)
                build = { importRepository.buildChart(prepared, trackIndex) }
            }

            ChartMode.POLYPHONIC -> {
                val selected = picker.selectedTrackIndices.distinct().sorted()
                if (selected.isEmpty()) {
                    _uiState.value = picker.copy(
                        message = MidiImportError.NO_NOTES_MESSAGE
                    )
                    return
                }
                tracksForPreview = picker.tracks.filter { it.index in selected }
                build = {
                    importRepository.buildChart(
                        prepared = prepared,
                        trackIndices = selected,
                        mode = ChartMode.POLYPHONIC
                    )
                }
            }
        }

        _uiState.value = ImportUiState.Loading("Building preview…")
        operation = viewModelScope.launch {
            try {
                val chart = build()
                previewChart = chart
                selectedTracks = tracksForPreview
                _uiState.value = ImportUiState.Preview(
                    fileName = prepared.displayName,
                    tracks = tracksForPreview,
                    mode = picker.mode,
                    selectedTrackIndex = picker.selectedTrackIndex,
                    selectedTrackIndices = picker.selectedTrackIndices,
                    preview = ImportPreviewFormatter.from(chart),
                    warning = ImportWarnings.forNoteCount(
                        chart.notes.sumOf { it.expectedMidis.size }
                    )
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                _uiState.value = picker.copy(
                    message = MidiImportErrorMapper.from(error).message
                )
            }
        }
    }

    fun backToTracks() {
        val prepared = preparedImport ?: return
        val preview = _uiState.value as? ImportUiState.Preview ?: return
        _uiState.value = ImportUiState.TrackPicker(
            fileName = prepared.displayName,
            tracks = prepared.selectableTracks,
            mode = preview.mode,
            selectedTrackIndex = preview.selectedTrackIndex,
            selectedTrackIndices = preview.selectedTrackIndices
        )
        previewChart = null
        selectedTracks = emptyList()
    }

    fun save() {
        val prepared = preparedImport ?: return
        val chart = previewChart ?: return
        val state = _uiState.value as? ImportUiState.Preview ?: return

        _uiState.value = ImportUiState.Saving(prepared.displayName)
        operation = viewModelScope.launch {
            try {
                val saved = importRepository.save(prepared, chart, selectedTracks.firstOrNull())
                preparedImport = null
                previewChart = null
                selectedTracks = emptyList()
                _uiState.value = ImportUiState.Saved(saved.songId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                _uiState.value = state.copy(
                    errorMessage = MidiImportErrorMapper.from(error).message
                )
            }
        }
    }

    fun startOver() {
        operation?.cancel()
        discardPreparedAsync()
        previewChart = null
        selectedTracks = emptyList()
        _uiState.value = ImportUiState.Idle
    }

    fun cancelImport() {
        operation?.cancel()
        discardPreparedAsync()
        previewChart = null
        selectedTracks = emptyList()
        _uiState.value = ImportUiState.Idle
    }

    override fun onCleared() {
        operation?.cancel()
        discardPreparedAsync()
        super.onCleared()
    }

    private fun discardPreparedAsync() {
        val prepared = preparedImport ?: return
        preparedImport = null
        cleanupScope.launch {
            importRepository.discard(prepared)
        }
    }

    class Factory(
        private val dataLayer: AppDataLayer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(ImportViewModel::class.java))
            return ImportViewModel(dataLayer.importRepository) as T
        }
    }
}
