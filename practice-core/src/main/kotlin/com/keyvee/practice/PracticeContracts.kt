package com.keyvee.practice

import kotlinx.coroutines.flow.StateFlow

enum class NoteDecision { CORRECT, WRONG, NONE }

data class DetectionInput(
    val expectedMidis: List<Int>,
    val detectedMidis: List<Int> = emptyList(),
    val decision: NoteDecision
)

enum class PracticePhase {
    IDLE,
    FALLING,
    LISTENING,
    WRONG,
    PAUSED,
    COMPLETE
}

data class PracticeConfig(
    val fallDurationMs: Long = 450,
    val advanceDelayMs: Long = 150
)

data class PracticeSnapshot(
    val phase: PracticePhase,
    val stepIndex: Int,
    val totalSteps: Int,
    val expectedMidis: List<Int>,
    val heardMidis: List<Int> = emptyList(),
    val firstTryCorrect: Int = 0,
    val wrongAttempts: Int = 0,
    val completed: Boolean = false
)

interface PracticeEngine {
    val state: StateFlow<PracticeSnapshot>
    fun start()
    fun onDetection(input: DetectionInput)
    fun pause()
    fun resume()
    fun restart()
    fun skip()
}
