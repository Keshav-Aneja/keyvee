package com.keyvee.pianocoach.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.keyvee.pianocoach.data.AppDataLayer
import com.keyvee.pianocoach.data.BuiltInSong
import com.keyvee.pianocoach.data.BuiltInSongCatalog
import com.keyvee.pianocoach.data.SongEntity
import com.keyvee.pianocoach.data.SongRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LibraryViewModel(
    private val songRepository: SongRepository
) : ViewModel() {
    val builtInSongs: List<BuiltInSong> = BuiltInSongCatalog.songs

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    val songs: StateFlow<List<SongEntity>?> = songRepository.observeSongs()
        .catch { error ->
            if (error is CancellationException) throw error
            _errorMessage.value = "Couldn't read the local song library. Please restart."
            emit(emptyList())
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null
        )

    fun deleteSong(songId: String) {
        viewModelScope.launch {
            try {
                songRepository.deleteSong(songId)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                _errorMessage.value = "Couldn’t delete that song. Please try again."
            }
        }
    }

    fun clearError() {
        _errorMessage.value = null
    }

    class Factory(
        private val dataLayer: AppDataLayer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(LibraryViewModel::class.java))
            return LibraryViewModel(dataLayer.songRepository) as T
        }
    }
}
