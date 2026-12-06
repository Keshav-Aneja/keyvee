package com.keyvee.practice

import kotlinx.coroutines.flow.StateFlow

enum class NoteDecision { CORRECT, WRONG, NONE }

data class DetectionInput(
    val expectedMidis: List<Int>,
    val detectedMidis: List<Int> = emptyList(),
    val decision: NoteDecision,
    val missingMidis: List<Int> = emptyList(),
    val extraMidis: List<Int> = emptyList()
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
    val completed: Boolean = false,
    val missingMidis: List<Int> = emptyList(),
    val extraMidis: List<Int> = emptyList(),
    val toneCorrect: Int = 0,
    val toneTotal: Int = 0,
    /**
     * Highest chart step reached in this run. Unlike [stepIndex], this does not
     * move backward when the learner scrubs to review earlier notes.
     */
    val furthestStepIndex: Int = 0
)

interface PracticeEngine {
    val state: StateFlow<PracticeSnapshot>
    fun start()
    fun onDetection(input: DetectionInput)
    fun pause()
    fun resume()
    fun restart()
    fun skip()
    fun seekTo(stepIndex: Int)

    /**
     * Applies a new falling-note duration to an already-created engine.
     *
     * Implementations that do not use timed falling animations may ignore this.
     */
    fun updateFallDuration(fallDurationMs: Long) = Unit
}
