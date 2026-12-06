package com.keyvee.pianocoach.ui.practice

import com.keyvee.chart.Chart
import com.keyvee.chart.ChartNote
import com.keyvee.practice.DetectionInput
import com.keyvee.practice.NoteDecision
import com.keyvee.practice.PracticeConfig
import com.keyvee.practice.PracticeEngine
import com.keyvee.practice.PracticePhase
import com.keyvee.practice.PracticeSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal object DemoPracticeChart {
    const val DEFAULT_SONG_ID = "demo-practice"

    fun create(songId: String = DEFAULT_SONG_ID): Chart = Chart(
        songId = songId.ifBlank { DEFAULT_SONG_ID },
        title = "C Major Ascent — Demo",
        sourceFile = "demo_c_major_ascent.mid",
        trackIndex = 0,
        trackName = "Demo melody",
        notes = listOf(
            note(0, 48, 0, 420, 72),
            note(1, 52, 650, 380, 76),
            note(2, 55, 1_200, 360, 80),
            note(3, 60, 1_700, 420, 84),
            note(4, 62, 2_300, 360, 82),
            note(5, 64, 2_800, 420, 86),
            note(6, 67, 3_400, 380, 86),
            note(7, 69, 3_900, 420, 88),
            note(8, 72, 4_500, 340, 92),
            note(9, 76, 5_000, 400, 94),
            note(10, 79, 5_600, 360, 96),
            note(11, 79, 6_200, 360, 94),
            note(12, 84, 6_800, 600, 100)
        )
    )

    private fun note(
        index: Int,
        midi: Int,
        startMs: Long,
        durationMs: Long,
        velocity: Int
    ) = ChartNote(
        index = index,
        midi = midi,
        expectedMidis = listOf(midi),
        startMs = startMs,
        durationMs = durationMs,
        velocity = velocity
    )
}

/**
 * A self-contained wait-mode engine used for M2 while the product engine is being built.
 * It deliberately follows the same public contract as the real engine.
 */
internal class DemoPracticeEngine(
    private val chart: Chart,
    private val config: PracticeConfig = PracticeConfig(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
) : PracticeEngine {
    private val _state = MutableStateFlow(initialSnapshot())
    override val state: StateFlow<PracticeSnapshot> = _state.asStateFlow()

    private var firstTryCorrect = 0
    private var wrongAttempts = 0
    private var timerJob: Job? = null
    private var advanceJob: Job? = null
    private var isAdvancing = false
    private var pausedDuringAdvance = false
    private val awardedFirstTrySteps = mutableSetOf<Int>()
    private val wrongSteps = mutableSetOf<Int>()

    override fun start() {
        if (_state.value.phase != PracticePhase.IDLE) return
        beginStep(0)
    }

    override fun onDetection(input: DetectionInput) {
        val current = _state.value
        if (
            current.completed ||
            current.phase == PracticePhase.PAUSED ||
            current.phase == PracticePhase.IDLE ||
            current.phase == PracticePhase.FALLING ||
            isAdvancing
        ) {
            return
        }

        when (input.decision) {
            NoteDecision.CORRECT -> acceptCorrect(current, input)
            NoteDecision.WRONG -> acceptWrong(current, input)
            NoteDecision.NONE -> {
                _state.value = current.copy(heardMidis = emptyList())
            }
        }
    }

    override fun pause() {
        val current = _state.value
        if (
            current.completed ||
            current.phase == PracticePhase.PAUSED ||
            current.phase == PracticePhase.IDLE
        ) {
            return
        }

        pausedDuringAdvance = isAdvancing
        timerJob?.cancel()
        advanceJob?.cancel()
        _state.value = current.copy(phase = PracticePhase.PAUSED)
    }

    override fun resume() {
        if (_state.value.phase != PracticePhase.PAUSED) return

        if (pausedDuringAdvance) {
            isAdvancing = true
            _state.value = _state.value.copy(phase = PracticePhase.LISTENING)
            scheduleAdvance(_state.value.stepIndex)
        } else {
            isAdvancing = false
            _state.value = _state.value.copy(
                phase = PracticePhase.LISTENING,
                heardMidis = emptyList()
            )
        }

        pausedDuringAdvance = false
    }

    override fun restart() {
        cancelPendingWork()
        firstTryCorrect = 0
        wrongAttempts = 0
        awardedFirstTrySteps.clear()
        wrongSteps.clear()
        beginStep(0)
    }

    override fun skip() {
        val current = _state.value
        if (current.completed || current.phase == PracticePhase.IDLE) return

        cancelPendingWork()
        if (current.stepIndex >= chart.notes.lastIndex) {
            complete()
        } else {
            beginStep(current.stepIndex + 1)
        }
    }

    override fun seekTo(stepIndex: Int) {
        val target = stepIndex.coerceIn(0, chart.notes.lastIndex)
        cancelPendingWork()
        val current = _state.value
        _state.value = PracticeSnapshot(
            phase = PracticePhase.LISTENING,
            stepIndex = target,
            totalSteps = chart.notes.size,
            expectedMidis = chart.notes[target].expectedMidis,
            firstTryCorrect = firstTryCorrect,
            wrongAttempts = wrongAttempts,
            furthestStepIndex = maxOf(current.furthestStepIndex, target)
        )
    }

    private fun acceptCorrect(current: PracticeSnapshot, input: DetectionInput) {
        if (current.stepIndex !in awardedFirstTrySteps &&
            current.stepIndex !in wrongSteps
        ) {
            firstTryCorrect++
            awardedFirstTrySteps += current.stepIndex
        }
        isAdvancing = true
        timerJob?.cancel()
        _state.value = current.copy(
            firstTryCorrect = firstTryCorrect,
            heardMidis = input.detectedMidis.ifEmpty { current.expectedMidis }
        )
        scheduleAdvance(current.stepIndex)
    }

    private fun acceptWrong(current: PracticeSnapshot, input: DetectionInput) {
        wrongAttempts++
        wrongSteps += current.stepIndex
        _state.value = current.copy(
            phase = PracticePhase.WRONG,
            heardMidis = input.detectedMidis,
            wrongAttempts = wrongAttempts
        )

        timerJob?.cancel()
        timerJob = scope.launch {
            delay(WRONG_FEEDBACK_DURATION_MS)
            if (
                _state.value.stepIndex == current.stepIndex &&
                _state.value.phase == PracticePhase.WRONG
            ) {
                _state.value = _state.value.copy(
                    phase = PracticePhase.LISTENING,
                    heardMidis = emptyList()
                )
            }
        }
    }

    private fun scheduleAdvance(stepIndex: Int) {
        advanceJob?.cancel()
        advanceJob = scope.launch {
            delay(config.advanceDelayMs)
            if (_state.value.stepIndex != stepIndex || _state.value.phase == PracticePhase.PAUSED) {
                return@launch
            }

            isAdvancing = false
            if (stepIndex >= chart.notes.lastIndex) {
                complete()
            } else {
                beginStep(stepIndex + 1)
            }
        }
    }

    private fun beginStep(index: Int) {
        if (index !in chart.notes.indices) {
            complete()
            return
        }

        timerJob?.cancel()
        advanceJob?.cancel()
        isAdvancing = false
        pausedDuringAdvance = false
        val note = chart.notes[index]
        _state.value = PracticeSnapshot(
            phase = PracticePhase.FALLING,
            stepIndex = index,
            totalSteps = chart.notes.size,
            expectedMidis = note.expectedMidis,
            firstTryCorrect = firstTryCorrect,
            wrongAttempts = wrongAttempts,
            furthestStepIndex = maxOf(_state.value.furthestStepIndex, index)
        )

        timerJob = scope.launch {
            delay(config.fallDurationMs)
            if (
                _state.value.stepIndex == index &&
                _state.value.phase == PracticePhase.FALLING
            ) {
                _state.value = _state.value.copy(phase = PracticePhase.LISTENING)
            }
        }
    }

    private fun complete() {
        cancelPendingWork()
        _state.value = PracticeSnapshot(
            phase = PracticePhase.COMPLETE,
            stepIndex = chart.notes.size,
            totalSteps = chart.notes.size,
            expectedMidis = emptyList(),
            firstTryCorrect = firstTryCorrect,
            wrongAttempts = wrongAttempts,
            furthestStepIndex = chart.notes.lastIndex,
            completed = true
        )
    }

    private fun cancelPendingWork() {
        timerJob?.cancel()
        advanceJob?.cancel()
        timerJob = null
        advanceJob = null
        isAdvancing = false
        pausedDuringAdvance = false
    }

    private fun initialSnapshot(): PracticeSnapshot {
        val note = chart.notes.first()
        return PracticeSnapshot(
            phase = PracticePhase.IDLE,
            stepIndex = 0,
            totalSteps = chart.notes.size,
            expectedMidis = note.expectedMidis
        )
    }

    private companion object {
        const val WRONG_FEEDBACK_DURATION_MS = 1_500L
    }
}

