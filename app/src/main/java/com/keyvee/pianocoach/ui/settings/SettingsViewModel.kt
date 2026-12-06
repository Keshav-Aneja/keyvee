package com.keyvee.pianocoach.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.keyvee.pianocoach.data.AppSettings
import com.keyvee.pianocoach.data.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class SettingsViewModel(
    private val repository: SettingsRepository
) : ViewModel() {
    private val mutableSettings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = mutableSettings.asStateFlow()

    init {
        viewModelScope.launch {
            repository.settings.collect { mutableSettings.value = it }
        }
    }

    fun previewInputGain(value: Float) {
        updateLocal { it.copy(inputGain = value) }
    }

    fun commitInputGain() {
        val value = mutableSettings.value.inputGain
        viewModelScope.launch { repository.setInputGain(value) }
    }

    fun previewFallSpeedMs(value: Int) {
        updateLocal { it.copy(fallSpeedMs = value) }
    }

    fun commitFallSpeedMs() {
        val value = mutableSettings.value.fallSpeedMs
        viewModelScope.launch { repository.setFallSpeedMs(value) }
    }

    fun setShowNoteNames(value: Boolean) {
        updateLocal { it.copy(showNoteNames = value) }
        viewModelScope.launch { repository.setShowNoteNames(value) }
    }

    fun previewNoteThresholdDb(value: Float) {
        updateLocal { it.copy(noteThresholdDb = value) }
    }

    fun commitNoteThresholdDb() {
        val value = mutableSettings.value.noteThresholdDb
        viewModelScope.launch { repository.setNoteThresholdDb(value) }
    }

    fun setLabModeEnabled(value: Boolean) {
        updateLocal { it.copy(labModeEnabled = value) }
        viewModelScope.launch { repository.setLabModeEnabled(value) }
    }

    private fun updateLocal(transform: (AppSettings) -> AppSettings) {
        mutableSettings.value = transform(mutableSettings.value)
    }

    class Factory(
        private val repository: SettingsRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(SettingsViewModel::class.java))
            return SettingsViewModel(repository) as T
        }
    }
}
