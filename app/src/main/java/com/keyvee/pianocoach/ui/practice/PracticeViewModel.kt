package com.keyvee.pianocoach.ui.practice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.keyvee.chart.Chart
import com.keyvee.chart.ChartNote
import com.keyvee.pianocoach.audio.AudioCapture
import com.keyvee.pianocoach.audio.AudioCaptureError
import com.keyvee.pianocoach.audio.AudioCaptureFactory
import com.keyvee.pianocoach.audio.DetectorSessionFactory
import com.keyvee.pianocoach.audio.PracticeAudioCoordinator
import com.keyvee.pianocoach.audio.practiceDetectorSessionFactory
import com.keyvee.pianocoach.data.AppSettings
import com.keyvee.pianocoach.data.PracticeSessionEntity
import com.keyvee.practice.DetectionInput
import com.keyvee.practice.NoteDecision
import com.keyvee.practice.PracticeEngine
import com.keyvee.practice.PracticeConfig
import com.keyvee.practice.PracticePhase
import com.keyvee.practice.PracticeSnapshot
import com.keyvee.practice.WaitModePracticeEngine
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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
    val expectedChordLabel: String,
    val missingMidis: List<Int>,
    val extraMidis: List<Int>,
    val missingNoteLabel: String,
    val extraNoteLabel: String,
    val chordToneRecallPercent: Int?,
    val repeatedNote: Boolean
) {
    val phase: PracticePhase get() = snapshot.phase
    val completed: Boolean get() = snapshot.completed || snapshot.phase == PracticePhase.COMPLETE
    val paused: Boolean get() = snapshot.phase == PracticePhase.PAUSED
    val wrongAttempts: Int get() = snapshot.wrongAttempts
    val progressLabel: String get() = "Note $stepNumber / $totalSteps"
    val firstTryAccuracyLabel: String
        get() = firstTryAccuracyPercent?.let { "$it%" } ?: "—"
    val chordToneRecallLabel: String
        get() = chordToneRecallPercent?.let { "$it%" } ?: "—"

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

internal data class PracticeScrubUiState(
    val active: Boolean = false,
    val targetIndex: Int = 0,
    val originIndex: Int = 0
)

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
        snapshot.furthestStepIndex.coerceIn(0, totalSteps)
    }
    val accuracy = if (completedSteps == 0) {
        null
    } else {
        ((snapshot.firstTryCorrect.toFloat() / completedSteps.toFloat()) * 100f)
            .roundToInt()
            .coerceIn(0, 100)
    }
    val chordToneRecall = if (snapshot.toneTotal <= 0) {
        null
    } else {
        ((snapshot.toneCorrect.toFloat() / snapshot.toneTotal.toFloat()) * 100f)
            .roundToInt()
            .coerceIn(0, 100)
    }
    val missingMidis = snapshot.missingMidis.distinct().sorted()
    val extraMidis = snapshot.extraMidis.distinct().sorted()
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
        expectedChordLabel = expectedMidis
            .joinToString(" + ") { midiToNoteName(it) }
            .ifBlank { "—" },
        missingMidis = missingMidis,
        extraMidis = extraMidis,
        missingNoteLabel = midiListToNoteNames(missingMidis),
        extraNoteLabel = midiListToNoteNames(extraMidis),
        chordToneRecallPercent = chordToneRecall,
        repeatedNote = repeatedNote
    )
}

internal class PracticeViewModel(
    private val chart: Chart,
    initialEngine: PracticeEngine? = null,
    fallDurationMs: Long = PracticeConfig().fallDurationMs,
    private val sessionWriter: (suspend (PracticeSessionEntity) -> Unit)? = null,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val audioCaptureFactory: AudioCaptureFactory? = null,
    detectorSessionFactory: DetectorSessionFactory? = null,
    settingsProvider: () -> AppSettings = { AppSettings() }
) : ViewModel() {
    private val engine: PracticeEngine = initialEngine ?: WaitModePracticeEngine(
        chart = chart,
        config = PracticeConfig(fallDurationMs = fallDurationMs),
        scope = viewModelScope
    )

    internal var fallDurationMs: Long = fallDurationMs.coerceAtLeast(0L)
        private set

    @Volatile
    private var currentSettings: AppSettings = settingsProvider()

    private val activeDetectorSessionFactory: DetectorSessionFactory =
        detectorSessionFactory ?: practiceDetectorSessionFactory { currentSettings }

    private val initialState = buildPracticeUiState(chart, engine.state.value)
    private var activeSessionId = UUID.randomUUID().toString()
    private var activeSessionStartedAt = nowMillis()
    private var recordedSessionId: String? = null
    private var pausedBeforeScrub = false

    private val mutableAudioError = MutableStateFlow<AudioCaptureError?>(null)
    val audioError: StateFlow<AudioCaptureError?> = mutableAudioError.asStateFlow()

    private val mutableScrubState = MutableStateFlow(PracticeScrubUiState())
    val scrubState: StateFlow<PracticeScrubUiState> = mutableScrubState.asStateFlow()

    @Volatile
    private var audioCapture: AudioCapture? = null

    @Volatile
    private var audioCoordinator: PracticeAudioCoordinator? = null

    @Volatile
    private var audioBlocked = false

    @Volatile
    private var audioNeedsRecreate = false

    @Volatile
    private var audioClosed = false

    val uiState: StateFlow<PracticeUiState> = engine.state
        .map { snapshot -> buildPracticeUiState(chart, snapshot) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = initialState
        )

    init {
        viewModelScope.launch {
            engine.state.collect { snapshot ->
                persistCompletedSession(snapshot)
            }
        }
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

    fun pause() {
        deactivateScrub()
        engine.pause()
        stopAudio()
    }

    fun resume() {
        engine.resume()
        startAudio()
    }

    /**
     * Freezes practice and microphone input while the learner scrolls through
     * the chart. Releasing or tapping "Practice here" seeks to the target.
     */
    fun beginScrub() {
        if (mutableScrubState.value.active) return
        val snapshot = engine.state.value
        if (
            snapshot.phase == PracticePhase.IDLE ||
            snapshot.phase == PracticePhase.COMPLETE ||
            chart.notes.isEmpty()
        ) {
            return
        }

        val origin = snapshot.stepIndex.coerceIn(0, chart.notes.lastIndex)
        pausedBeforeScrub = snapshot.phase == PracticePhase.PAUSED
        mutableScrubState.value = PracticeScrubUiState(
            active = true,
            targetIndex = origin,
            originIndex = origin
        )
        stopAudio()
        if (!pausedBeforeScrub) {
            engine.pause()
        }
    }

    fun updateScrubTarget(stepIndex: Int) {
        val current = mutableScrubState.value
        if (!current.active || chart.notes.isEmpty()) return
        val target = stepIndex.coerceIn(0, chart.notes.lastIndex)
        if (target == current.targetIndex) return
        mutableScrubState.value = current.copy(targetIndex = target)
    }

    fun commitScrub() {
        val scrub = mutableScrubState.value
        if (!scrub.active) return
        mutableScrubState.value = PracticeScrubUiState()
        engine.seekTo(scrub.targetIndex)
        startAudio()
    }

    fun cancelScrub() {
        val scrub = mutableScrubState.value
        if (!scrub.active) return
        val shouldRemainPaused = pausedBeforeScrub
        mutableScrubState.value = PracticeScrubUiState()
        engine.seekTo(scrub.originIndex)
        if (shouldRemainPaused) {
            engine.pause()
            stopAudio()
        } else {
            startAudio()
        }
    }

    fun restart() {
        deactivateScrub()
        engine.restart()
        activeSessionId = UUID.randomUUID().toString()
        activeSessionStartedAt = nowMillis()
        recordedSessionId = null
        startAudio()
    }

    fun skip() = engine.skip()

    fun quit(onExit: () -> Unit) {
        deactivateScrub()
        engine.pause()
        stopAudio()
        onExit()
    }

    /**
     * Starts microphone capture if a capture factory was supplied. Reuses the
     * existing capture object after a normal pause; after a capture error the
     * old stream is closed before a new one is created.
     */
    fun startAudio() {
        val factory = audioCaptureFactory ?: return
        if (audioClosed) return
        if (mutableScrubState.value.active) return
        if (audioNeedsRecreate) {
            recreateAudioSession()
        }
        if (audioBlocked) return
        val phase = engine.state.value.phase
        if (phase == PracticePhase.PAUSED || phase == PracticePhase.COMPLETE) return
        if (audioCoordinator?.isRunning?.value == true) return

        val capture = audioCapture ?: try {
            factory.create()
        } catch (failure: Throwable) {
            reportAudioError(
                AudioCaptureError.InitializationFailed(
                    "Unable to open the microphone: " +
                        (failure.message ?: failure.javaClass.simpleName)
                )
            )
            return
        }.also { audioCapture = it }

        val coordinator = audioCoordinator ?: PracticeAudioCoordinator(
            engine = engine,
            capture = capture,
            detectorSessionFactory = activeDetectorSessionFactory,
            scope = viewModelScope,
            onError = ::reportAudioError
        ).also { audioCoordinator = it }

        mutableAudioError.value = null
        coordinator.start()
    }

    /** Stops the capture but keeps the object for a later resume. */
    fun stopAudio() {
        audioCoordinator?.stop()
    }

    /** Lifecycle hook: never leave scrub mode active across a background pause. */
    fun onHostBackgrounded() {
        deactivateScrub()
        stopAudio()
    }

    /** Retries after an initialization, permission, read or route error. */
    fun retryAudio() {
        if (audioClosed || audioCaptureFactory == null) return
        audioBlocked = false
        audioNeedsRecreate = true
        mutableAudioError.value = null
        startAudio()
    }

    /**
     * Updates the snapshot used for the next detector session. Capture is left
     * running; the new gain/threshold pair applies on the next start so a
     * resume after visiting Settings picks up the change.
     */
    fun updateSettings(settings: AppSettings) {
        val updatedFallDuration = settings.fallSpeedMs.toLong().coerceAtLeast(0L)
        if (updatedFallDuration != fallDurationMs) {
            fallDurationMs = updatedFallDuration
            engine.updateFallDuration(updatedFallDuration)
        }
        currentSettings = settings
    }

    private fun recreateAudioSession() {
        val coordinator = audioCoordinator
        audioCoordinator = null
        audioCapture = null
        audioNeedsRecreate = false
        coordinator?.close()
    }

    private fun deactivateScrub() {
        if (mutableScrubState.value.active) {
            mutableScrubState.value = PracticeScrubUiState()
        }
        pausedBeforeScrub = false
    }

    private fun reportAudioError(error: AudioCaptureError) {
        mutableAudioError.value = error
        audioBlocked = true
        audioNeedsRecreate = true
    }

    override fun onCleared() {
        audioClosed = true
        val coordinator = audioCoordinator
        audioCoordinator = null
        audioCapture = null
        coordinator?.close()
        super.onCleared()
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

    private suspend fun persistCompletedSession(snapshot: PracticeSnapshot) {
        if (!snapshot.completed || recordedSessionId == activeSessionId) return
        val writer = sessionWriter ?: return
        val sessionId = activeSessionId
        recordedSessionId = sessionId
        try {
            writer(
                PracticeSessionEntity(
                    id = sessionId,
                    songId = chart.songId,
                    startedAt = activeSessionStartedAt,
                    completedAt = nowMillis(),
                    totalNotes = snapshot.totalSteps,
                    firstTryCorrect = snapshot.firstTryCorrect,
                    wrongAttempts = snapshot.wrongAttempts,
                    toneCorrect = snapshot.toneCorrect,
                    toneTotal = snapshot.toneTotal
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Practice completion must not fail because local history could not be written.
        }
    }

    companion object {
        fun factory(
            chart: Chart = DemoPracticeChart.create(),
            initialEngine: PracticeEngine? = null,
            fallDurationMs: Long = PracticeConfig().fallDurationMs,
            sessionWriter: (suspend (PracticeSessionEntity) -> Unit)? = null,
            nowMillis: () -> Long = System::currentTimeMillis,
            audioCaptureFactory: AudioCaptureFactory? = null,
            detectorSessionFactory: DetectorSessionFactory? = null,
            settingsProvider: () -> AppSettings = { AppSettings() }
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(PracticeViewModel::class.java)) {
                        "Unsupported ViewModel class: ${modelClass.name}"
                    }
                    return PracticeViewModel(
                        chart = chart,
                        initialEngine = initialEngine,
                        fallDurationMs = fallDurationMs,
                        sessionWriter = sessionWriter,
                        nowMillis = nowMillis,
                        audioCaptureFactory = audioCaptureFactory,
                        detectorSessionFactory = detectorSessionFactory,
                        settingsProvider = settingsProvider
                    ) as T
                }
            }
    }
}
