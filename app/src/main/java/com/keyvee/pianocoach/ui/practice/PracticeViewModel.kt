package com.keyvee.pianocoach.ui.practice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.keyvee.chart.Chart
import com.keyvee.chart.ChartNote
import com.keyvee.practice.DetectionInput
import com.keyvee.practice.NoteDecision
import com.keyvee.practice.PracticeEngine
import com.keyvee.practice.PracticePhase
import com.keyvee.practice.PracticeSnapshot
import com.keyvee.practice.WaitModePracticeEngine
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

internal data class PracticeUiState(
    val chartTitle: String,
    val notes: List<ChartNote>,
    val snapshot: PracticeSnapshot,
    val currentChartIndex: Int,
    val currentNote: ChartNote?,
    val expectedMidis: List<Int>,
    val expectedNoteName: String,
    val totalSteps: Int,
    val stepNumber: Int,
    val firstTryAccuracyPercent: Int?,
    val repeatedNote: Boolean
) {
    val phase: PracticePhase get() = snapshot.phase
    val completed: Boolean get() = snapshot.completed || snapshot.phase == PracticePhase.COMPLETE
    val paused: Boolean get() = snapshot.phase == PracticePhase.PAUSED
    val wrongAttempts: Int get() = snapshot.wrongAttempts
    val progressLabel: String get() = "Note $stepNumber / $totalSteps"
    val firstTryAccuracyLabel: String
        get() = firstTryAccuracyPercent?.let { "$it%" } ?: "—"

    val listeningLabel: String
        get() = when (phase) {
            PracticePhase.IDLE -> "Ready"
            PracticePhase.FALLING -> "Get ready"
            PracticePhase.LISTENING -> "Listening…"
            PracticePhase.WRONG -> "Keep listening…"
            PracticePhase.PAUSED -> "Paused"
            PracticePhase.COMPLETE -> "Complete"
        }
}

internal fun buildPracticeUiState(
    chart: Chart,
    snapshot: PracticeSnapshot
): PracticeUiState {
    val totalSteps = snapshot.totalSteps.takeIf { it > 0 } ?: chart.notes.size
    val completed = snapshot.completed || snapshot.phase == PracticePhase.COMPLETE
    val chartIndex = when {
        chart.notes.isEmpty() -> 0
        completed -> chart.notes.lastIndex
        else -> snapshot.stepIndex.coerceIn(0, chart.notes.lastIndex)
    }
    val currentNote = chart.notes.getOrNull(chartIndex)
    val expectedMidis = when {
        completed -> emptyList()
        snapshot.expectedMidis.isNotEmpty() -> snapshot.expectedMidis
        else -> currentNote?.expectedMidis.orEmpty()
    }
    val completedSteps = if (completed) {
        totalSteps
    } else {
        snapshot.stepIndex.coerceIn(0, totalSteps)
    }
    val accuracy = if (completedSteps == 0) {
        null
    } else {
        ((snapshot.firstTryCorrect.toFloat() / completedSteps.toFloat()) * 100f)
            .roundToInt()
            .coerceIn(0, 100)
    }
    val repeatedNote = !completed &&
        chartIndex > 0 &&
        currentNote != null &&
        currentNote.expectedMidis.toSet() ==
        chart.notes[chartIndex - 1].expectedMidis.toSet()

    return PracticeUiState(
        chartTitle = chart.title,
        notes = chart.notes,
        snapshot = snapshot,
        currentChartIndex = chartIndex,
        currentNote = currentNote,
        expectedMidis = expectedMidis,
        expectedNoteName = midiListToNoteNames(expectedMidis).ifBlank { "—" },
        totalSteps = totalSteps,
        stepNumber = when {
            totalSteps == 0 -> 0
            completed -> totalSteps
            else -> (snapshot.stepIndex + 1).coerceIn(1, totalSteps)
        },
        firstTryAccuracyPercent = accuracy,
        repeatedNote = repeatedNote
    )
}

internal class PracticeViewModel(
    private val chart: Chart,
    initialEngine: PracticeEngine? = null
) : ViewModel() {
    private val engine: PracticeEngine = initialEngine ?: WaitModePracticeEngine(
        chart = chart,
        scope = viewModelScope
    )

    private val initialState = buildPracticeUiState(chart, engine.state.value)

    val uiState: StateFlow<PracticeUiState> = engine.state
        .map { snapshot -> buildPracticeUiState(chart, snapshot) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = initialState
        )

    init {
        engine.start()
    }

    fun onCorrect() {
        submitDetection(
            detectedMidis = currentExpectedMidis(),
            decision = NoteDecision.CORRECT
        )
    }

    fun onWrong() {
        val expected = currentExpectedMidis()
        val wrongMidi = expected.firstOrNull()?.let { midi ->
            when {
                midi < 127 -> midi + 1
                midi > 0 -> midi - 1
                else -> 60
            }
        } ?: 60
        submitDetection(
            detectedMidis = listOf(wrongMidi),
            decision = NoteDecision.WRONG
        )
    }

    fun onNone() {
        submitDetection(
            detectedMidis = emptyList(),
            decision = NoteDecision.NONE
        )
    }

    fun pause() = engine.pause()

    fun resume() = engine.resume()

    fun restart() = engine.restart()

    fun skip() = engine.skip()

    fun quit(onExit: () -> Unit) {
        engine.pause()
        onExit()
    }

    private fun submitDetection(
        detectedMidis: List<Int>,
        decision: NoteDecision
    ) {
        if (engine.state.value.completed) return
        val expected = currentExpectedMidis()
        if (expected.isEmpty()) return

        engine.onDetection(
            DetectionInput(
                expectedMidis = expected,
                detectedMidis = detectedMidis,
                decision = decision
            )
        )
    }

    private fun currentExpectedMidis(): List<Int> {
        val snapshot = engine.state.value
        if (snapshot.expectedMidis.isNotEmpty()) return snapshot.expectedMidis

        val note = chart.notes.getOrNull(
            snapshot.stepIndex.coerceIn(0, chart.notes.lastIndex.coerceAtLeast(0))
        )
        return note?.expectedMidis.orEmpty()
    }

    companion object {
        fun factory(
            chart: Chart = DemoPracticeChart.create(),
            initialEngine: PracticeEngine? = null
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(PracticeViewModel::class.java)) {
                        "Unsupported ViewModel class: ${modelClass.name}"
                    }
                    return PracticeViewModel(chart, initialEngine) as T
                }
            }
    }
}
