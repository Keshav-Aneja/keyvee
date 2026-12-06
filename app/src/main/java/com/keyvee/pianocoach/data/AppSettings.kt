package com.keyvee.pianocoach.data

data class AppSettings(
    val inputGain: Float = DEFAULT_INPUT_GAIN,
    val fallSpeedMs: Int = DEFAULT_FALL_SPEED_MS,
    val showNoteNames: Boolean = DEFAULT_SHOW_NOTE_NAMES,
    val noteThresholdDb: Float = DEFAULT_NOTE_THRESHOLD_DB,
    val labModeEnabled: Boolean = DEFAULT_LAB_MODE_ENABLED,
    val lastSongId: String? = null
) {
    companion object {
        const val DEFAULT_INPUT_GAIN = 1.0f
        const val MIN_INPUT_GAIN = 1.0f
        const val MAX_INPUT_GAIN = 4.0f
        const val DEFAULT_FALL_SPEED_MS = 450
        const val MIN_FALL_SPEED_MS = 300
        const val MAX_FALL_SPEED_MS = 800
        const val DEFAULT_SHOW_NOTE_NAMES = true
        const val DEFAULT_NOTE_THRESHOLD_DB = 12.0f
        const val MIN_NOTE_THRESHOLD_DB = 8.0f
        const val MAX_NOTE_THRESHOLD_DB = 20.0f
        const val DEFAULT_LAB_MODE_ENABLED = false
    }
}
