package com.keyvee.pianocoach.lab

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.keyvee.chart.Chart
import com.keyvee.chart.ChartNote
import com.keyvee.detector.dsp.Db
import com.keyvee.detector.dsp.DcBlocker
import com.keyvee.detector.dsp.Fft
import com.keyvee.detector.dsp.Spectrum
import com.keyvee.detector.dsp.Window
import com.keyvee.detector.dsp.WindowType
import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectionEvent
import com.keyvee.detector.engine.DetectorConfig
import com.keyvee.detector.note.NoiseFloorTracker
import com.keyvee.pianocoach.audio.AudioBlock
import com.keyvee.pianocoach.audio.AudioCapture
import com.keyvee.pianocoach.audio.AudioCaptureError
import com.keyvee.pianocoach.audio.AudioCaptureFactory
import com.keyvee.pianocoach.audio.AudioFormatInfo
import com.keyvee.pianocoach.audio.DetectorSession
import com.keyvee.pianocoach.audio.DetectorSessionFactory
import com.keyvee.pianocoach.data.AppSettings
import com.keyvee.pianocoach.data.BuiltInSongCatalog
import com.keyvee.pianocoach.data.SettingsRepository
import com.keyvee.pianocoach.data.SongEntity
import com.keyvee.pianocoach.data.SongRepository
import com.keyvee.practice.DetectionInput
import com.keyvee.practice.NoteDecision
import com.keyvee.practice.PracticeConfig
import com.keyvee.practice.PracticeEngine
import com.keyvee.practice.PracticePhase
import com.keyvee.practice.PracticeSnapshot
import com.keyvee.practice.WaitModePracticeEngine
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class LabSequence(val label: String) {
    C_MAJOR("C major scale"),
    CHROMATIC("Chromatic"),
    BLACK_KEYS("Black keys"),
    REPEATED_NOTES("Repeated notes"),
    OCTAVE_PAIRS("Octave pairs"),
    C_MAJOR_CHORD("C major triad"),
    G_MAJOR_CHORD("G major triad"),
    A_MINOR_CHORD("A minor triad"),
    REGISTER_CHORDS("Register chords"),
    FIRST_20_OF_SONG("First 20 of song")
}

internal enum class LabMonitorStatus {
    STOPPED,
    STARTING,
    RUNNING,
    ERROR
}

internal enum class LabCalibrationStage {
    IDLE,
    MEASURING_SILENCE,
    CHECKS,
    COMPLETE,
    ERROR
}

internal data class LabSongSummary(
    val id: String,
    val title: String
)

internal data class LabAnalysisUi(
    val id: Long,
    val timestampMs: Long,
    val expectedMidis: List<Int>,
    val detectedMidis: List<Int>,
    val bestMidi: Int?,
    val decision: String,
    val expectedScoreDb: Double,
    val bestScoreDb: Double,
    val noiseFloorDb: Double,
    val onset: Boolean,
    val latencyMs: Double,
    val missingMidis: List<Int> = emptyList(),
    val extraMidis: List<Int> = emptyList(),
    val noteCount: Int = detectedMidis.distinct().size,
    val chordSize: Int = expectedMidis.distinct().size
)

internal data class LabGuidedUi(
    val title: String,
    val sequence: LabSequence?,
    val calibration: Boolean,
    val phase: PracticePhase,
    val stepIndex: Int,
    val totalSteps: Int,
    val expectedMidis: List<Int>,
    val firstTryCorrect: Int,
    val wrongAttempts: Int,
    val completed: Boolean,
    val heardMidis: List<Int> = emptyList(),
    val missingMidis: List<Int> = emptyList(),
    val extraMidis: List<Int> = emptyList(),
    val toneCorrect: Int = 0,
    val toneTotal: Int = 0
)

internal data class LabCalibrationCheckUi(
    val midi: Int,
    val noteName: String,
    val scoreDb: Double? = null
)

internal data class LabCalibrationUi(
    val stage: LabCalibrationStage = LabCalibrationStage.IDLE,
    val progress: Float = 0f,
    val silenceLevelDb: Double? = null,
    val noiseFloorDb: Double? = null,
    val checks: List<LabCalibrationCheckUi> = defaultCalibrationChecks(),
    val suggestedThresholdDb: Float? = null,
    val savedThresholdDb: Float? = null,
    val message: String? = null
)

internal data class LabExportUi(
    val inProgress: Boolean = false,
    val file: File? = null,
    val fileName: String? = null,
    val status: String? = null,
    val error: String? = null
)

internal data class LabUiState(
    val monitorStatus: LabMonitorStatus = LabMonitorStatus.STOPPED,
    val sampleRate: Int = 0,
    val audioSource: String = "",
    val inputLevelDb: Double = -120.0,
    val monitorExpectedMidi: Int = 60,
    val noiseFloorDb: Double? = null,
    val expectedMidis: List<Int> = listOf(60),
    val bestMidi: Int? = null,
    val expectedScoreDb: Double? = null,
    val bestScoreDb: Double? = null,
    val onset: Boolean = false,
    val analyses: List<LabAnalysisUi> = emptyList(),
    val lastEvent: LabEventRecord? = null,
    val lastLabel: LabLabel? = null,
    val eventCount: Int = 0,
    val clipCount: Int = 0,
    val audioRecordingEnabled: Boolean = false,
    val recorderActive: Boolean = false,
    val sessionId: String? = null,
    val songs: List<LabSongSummary> = emptyList(),
    val selectedSongId: String? = null,
    val guided: LabGuidedUi? = null,
    val calibration: LabCalibrationUi = LabCalibrationUi(),
    val currentInputGain: Float = AppSettings.DEFAULT_INPUT_GAIN,
    val currentNoteThresholdDb: Float = AppSettings.DEFAULT_NOTE_THRESHOLD_DB,
    val export: LabExportUi = LabExportUi(),
    val permissionDenied: Boolean = false,
    val errorMessage: String? = null,
    val routeMessage: String? = null,
    val actionMessage: String? = null,
    val detectedMidis: List<Int> = emptyList(),
    val missingMidis: List<Int> = emptyList(),
    val extraMidis: List<Int> = emptyList(),
    val noteCount: Int = detectedMidis.distinct().size,
    val chordSize: Int = expectedMidis.distinct().size
) {
    val isMonitoring: Boolean
        get() = monitorStatus == LabMonitorStatus.STARTING ||
            monitorStatus == LabMonitorStatus.RUNNING

    val canLabel: Boolean
        get() = recorderActive && lastEvent != null

    val canExport: Boolean
        get() = sessionId != null
}

internal data class LabActions(
    val onToggleMonitoring: () -> Unit = {},
    val onRequestMicrophonePermission: () -> Unit = {},
    val onStartGuided: (LabSequence) -> Unit = {},
    val onRestartGuided: () -> Unit = {},
    val onStopGuided: () -> Unit = {},
    val onSelectSong: (String) -> Unit = {},
    val onRecordAudioChange: (Boolean) -> Unit = {},
    val onLabel: (LabLabel) -> Unit = {},
    val onStartCalibration: () -> Unit = {},
    val onRetryCalibrationChecks: () -> Unit = {},
    val onSaveThreshold: () -> Unit = {},
    val onExport: () -> Unit = {},
    val onShare: (File) -> Unit = {},
    val onClearLabData: () -> Unit = {}
)

internal interface LabSongSource {
    val songs: Flow<List<LabSongSummary>>
    suspend fun chartFor(songId: String): Chart?
}

internal class RepositoryLabSongSource(
    private val repository: SongRepository
) : LabSongSource {
    override val songs: Flow<List<LabSongSummary>> = repository.songs.map { songs ->
        BuiltInSongCatalog.songs.map { song ->
            LabSongSummary(id = song.id, title = song.title)
        } + songs.map { it.toLabSongSummary() }
    }

    override suspend fun chartFor(songId: String): Chart? =
        BuiltInSongCatalog.chart(songId) ?: repository.getChart(songId)
}

/**
 * Recorder surface needed by the lab screen.
 *
 * The production implementation delegates to [LabRecorderImpl] and additionally
 * exposes the finalized clip files for ZIP export.
 */
internal interface LabRecorderSession : LabRecorder {
    val audioFiles: List<File>
    val audioIsRecording: Boolean
    val audioWriteError: Throwable?
}

internal fun interface LabRecorderSessionFactory {
    fun create(config: LabRecorderConfig): LabRecorderSession
}

private class ImplLabRecorderSession(
    private val delegate: LabRecorderImpl
) : LabRecorderSession {
    override val audioFiles: List<File>
        get() = delegate.audioFiles

    override val audioIsRecording: Boolean
        get() = delegate.audioIsRecording

    override val audioWriteError: Throwable?
        get() = delegate.audioWriteError

    override fun start(sessionId: String) = delegate.start(sessionId)

    override fun onBlock(block: AudioBlock) = delegate.onBlock(block)

    override fun onDetection(event: DetectionEvent) = delegate.onDetection(event)

    override fun labelLast(label: LabLabel) = delegate.labelLast(label)

    override fun setAudioRecordingEnabled(enabled: Boolean) =
        delegate.setAudioRecordingEnabled(enabled)

    override fun stop(): LabLog = delegate.stop()
}

internal fun defaultLabRecorderSessionFactory(
    context: Context
): LabRecorderSessionFactory {
    val appContext = context.applicationContext
    return labRecorderSessionFactoryFrom { config ->
        LabRecorderImpl(appContext, config)
    }
}

internal fun labRecorderSessionFactoryFrom(
    createRecorder: (LabRecorderConfig) -> LabRecorderImpl
): LabRecorderSessionFactory = LabRecorderSessionFactory { config ->
    ImplLabRecorderSession(createRecorder(config))
}

/**
 * Lab mode view model.
 *
 * Dependencies are explicitly injected so the main AppContainer can share the
 * single process-wide [AudioCaptureFactory] with practice, and so tests can
 * replace every platform edge with fakes.
 */
internal class LabViewModel(
    private val audioCaptureFactory: AudioCaptureFactory,
    private val detectorSessionFactory: DetectorSessionFactory,
    private val settingsRepository: SettingsRepository,
    private val songSource: LabSongSource,
    private val recorderSessionFactory: LabRecorderSessionFactory,
    private val exporter: LabExporter,
    private val deviceModel: String,
    private val androidVersion: String,
    private val detectorConfig: DetectorConfig = DetectorConfig(),
    private val analysisDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val sessionIdGenerator: () -> String = {
        "lab-" + UUID.randomUUID().toString().take(8)
    }
) : ViewModel() {
    private val mutableState = MutableStateFlow(LabUiState())
    val state: StateFlow<LabUiState> = mutableState.asStateFlow()

    private val analysisIds = AtomicLong()
    private val silenceLock = Any()

    @Volatile
    private var capture: AudioCapture? = null

    @Volatile
    private var detector: DetectorSession? = null

    @Volatile
    private var recorder: LabRecorderSession? = null

    @Volatile
    private var recorderActive = false

    @Volatile
    private var guided: GuidedRun? = null

    private var guidedJob: Job? = null
    private var monitorDesired = false
    private var foreground = false
    private var recordAudioDesired = false
    private var finishedLog: LabLog? = null
    private var finishedAudioFiles: List<File> = emptyList()
    private var lastLevelUpdateNanos = 0L
    private var silenceBuffer: FloatArray? = null
    private var silenceFilled = 0
    private var silenceSampleRate = 0
    private var calibrationGeneration = 0L

    init {
        viewModelScope.launch {
            try {
                settingsRepository.settings.collect { settings ->
                    mutableState.update {
                        it.copy(
                            currentInputGain = settings.inputGain,
                            currentNoteThresholdDb = settings.noteThresholdDb
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // Defaults are already present; a settings read failure must not
                // take the lab screen down.
            }
        }
        viewModelScope.launch {
            try {
                songSource.songs.collect { songs ->
                    mutableState.update { current ->
                        val selected = current.selectedSongId
                            ?.takeIf { id -> songs.any { it.id == id } }
                            ?: songs.firstOrNull()?.id
                        current.copy(songs = songs, selectedSongId = selected)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                mutableState.update { it.copy(songs = emptyList()) }
            }
        }
    }

    fun onLifecycleStart() {
        foreground = true
        if (monitorDesired) {
            startCaptureIfNeeded()
            val run = guided
            if (run != null && run.engine.state.value.phase == PracticePhase.PAUSED) {
                run.engine.resume()
            }
        }
    }

    fun onLifecycleStop() {
        foreground = false
        stopCapture()
        guided?.let { run ->
            val phase = run.engine.state.value.phase
            if (
                phase != PracticePhase.PAUSED &&
                phase != PracticePhase.COMPLETE &&
                phase != PracticePhase.IDLE
            ) {
                run.engine.pause()
            }
        }
        abortCalibration(
            message = "Calibration paused; measure again when the app is active.",
            includeChecks = false
        )
    }

    fun startMonitoring() {
        monitorDesired = true
        mutableState.update {
            it.copy(
                errorMessage = null,
                permissionDenied = false,
                routeMessage = null,
                actionMessage = null
            )
        }
        startCaptureIfNeeded()
        resumeGuidedIfPaused()
    }

    fun stopMonitoring() {
        monitorDesired = false
        endGuided(pause = false)
        stopCapture()
        abortCalibration(
            message = "Calibration stopped; measure again while monitoring.",
            includeChecks = true
        )
        mutableState.update {
            it.copy(
                monitorStatus = LabMonitorStatus.STOPPED,
                inputLevelDb = -120.0
            )
        }
    }

    fun onMicrophonePermissionResult(granted: Boolean) {
        if (!granted) {
            mutableState.update {
                it.copy(
                    permissionDenied = true,
                    errorMessage = "Microphone permission is required for live monitoring."
                )
            }
            return
        }
        mutableState.update {
            it.copy(permissionDenied = false, errorMessage = null)
        }
        if (monitorDesired && foreground) {
            startCaptureIfNeeded()
            resumeGuidedIfPaused()
        }
    }

    fun setAudioRecordingEnabled(enabled: Boolean) {
        recordAudioDesired = enabled
        mutableState.update { it.copy(audioRecordingEnabled = enabled) }
        recorder?.setAudioRecordingEnabled(enabled)
    }

    fun selectSong(songId: String) {
        mutableState.update { it.copy(selectedSongId = songId) }
    }

    fun startGuidedSequence(sequence: LabSequence) {
        if (sequence == LabSequence.FIRST_20_OF_SONG) {
            val songId = mutableState.value.selectedSongId
            if (songId == null) {
                mutableState.update {
                    it.copy(actionMessage = "Import a song before running this test.")
                }
                return
            }
            viewModelScope.launch {
                mutableState.update { it.copy(actionMessage = "Loading song\u2026") }
                val chart = try {
                    songSource.chartFor(songId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (chart == null) {
                    mutableState.update {
                        it.copy(actionMessage = "That song could not be loaded.")
                    }
                    return@launch
                }
                val notes = chart.notes.take(20).mapIndexed { index, note ->
                    note.copy(index = index)
                }
                if (notes.isEmpty()) {
                    mutableState.update {
                        it.copy(actionMessage = "That song has no playable notes.")
                    }
                    return@launch
                }
                val limitedChart = chart.copy(
                    songId = "lab-song-" + chart.songId,
                    notes = notes
                )
                beginGuidedSequence(
                    sequence = sequence,
                    chart = limitedChart,
                    title = "First 20 \u00b7 ${limitedChart.title}"
                )
            }
        } else {
            beginGuidedSequence(
                sequence = sequence,
                chart = buildSequenceChart(sequence),
                title = sequence.label
            )
        }
    }

    fun restartGuided() {
        val run = guided ?: return
        detector?.reset()
        run.engine.restart()
        mutableState.update { it.copy(actionMessage = null) }
        applyDetectorSelection()
    }

    fun stopGuided() {
        endGuided(pause = true)
        applyDetectorSelection()
        mutableState.update { it.copy(actionMessage = null) }
    }

    fun labelLast(label: LabLabel) {
        val activeRecorder = recorder
        if (!recorderActive || activeRecorder == null || mutableState.value.lastEvent == null) {
            mutableState.update {
                it.copy(actionMessage = "Start monitoring and detect an event before labeling.")
            }
            return
        }
        activeRecorder.labelLast(label)
        mutableState.update {
            it.copy(
                lastLabel = label,
                lastEvent = it.lastEvent?.copy(label = label),
                actionMessage = null
            )
        }
    }

    fun startCalibration() {
        if (!mutableState.value.isMonitoring) {
            startMonitoring()
        }
        if (!mutableState.value.isMonitoring) {
            mutableState.update {
                it.copy(
                    calibration = it.calibration.copy(
                        stage = LabCalibrationStage.ERROR,
                        message = "Start monitoring before calibrating."
                    )
                )
            }
            return
        }

        endGuided(pause = false)
        calibrationGeneration++
        val sampleRate = mutableState.value.sampleRate
        if (sampleRate <= 0) {
            mutableState.update {
                it.copy(
                    calibration = it.calibration.copy(
                        stage = LabCalibrationStage.ERROR,
                        message = "The microphone did not report a usable sample rate."
                    )
                )
            }
            return
        }

        synchronized(silenceLock) {
            silenceBuffer = FloatArray(sampleRate * CALIBRATION_SECONDS)
            silenceFilled = 0
            silenceSampleRate = sampleRate
        }
        detector?.setArmed(false)
        mutableState.update {
            it.copy(
                calibration = LabCalibrationUi(
                    stage = LabCalibrationStage.MEASURING_SILENCE,
                    progress = 0f,
                    message = "Stay quiet for 2 seconds\u2026"
                ),
                errorMessage = null,
                routeMessage = null,
                actionMessage = null
            )
        }
    }

    fun retryCalibrationChecks() {
        if (!mutableState.value.isMonitoring) {
            startCalibration()
            return
        }
        val sampleRate = mutableState.value.sampleRate
        if (sampleRate <= 0) {
            startCalibration()
            return
        }
        calibrationGeneration++
        mutableState.update {
            it.copy(
                calibration = it.calibration.copy(
                    stage = LabCalibrationStage.CHECKS,
                    progress = 1f,
                    checks = defaultCalibrationChecks(),
                    suggestedThresholdDb = null,
                    savedThresholdDb = null,
                    message = "Play C4, E4, G4 and C5 in order."
                )
            )
        }
        val run = beginGuidedChart(
            sequence = null,
            chart = calibrationChart(),
            title = "Calibration checks",
            isCalibration = true
        )
        if (run == null) {
            mutableState.update {
                it.copy(
                    calibration = it.calibration.copy(
                        stage = LabCalibrationStage.ERROR,
                        message = "Could not start the calibration checks."
                    )
                )
            }
        }
    }

    fun saveCalibrationThreshold() {
        val suggested = mutableState.value.calibration.suggestedThresholdDb ?: return
        viewModelScope.launch {
            try {
                settingsRepository.setNoteThresholdDb(suggested)
                mutableState.update {
                    it.copy(
                        currentNoteThresholdDb = suggested,
                        calibration = it.calibration.copy(
                            savedThresholdDb = suggested,
                            message = "Saved T_NOTE = " + formatDb(suggested.toDouble()) + " dB."
                        )
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                mutableState.update {
                    it.copy(
                        calibration = it.calibration.copy(
                            message = "Could not save T_NOTE: " +
                                (error.message ?: "unknown error")
                        )
                    )
                }
            }
        }
    }

    fun exportZip() {
        if (mutableState.value.export.inProgress) return
        viewModelScope.launch {
            mutableState.update {
                it.copy(export = LabExportUi(inProgress = true, status = "Preparing ZIP\u2026"))
            }
            try {
                monitorDesired = false
                endGuided(pause = false)
                stopCapture()
                abortCalibration(
                    message = "Calibration stopped for export.",
                    includeChecks = true
                )
                val log = if (recorderActive) {
                    withContext(ioDispatcher) { stopRecorderQuietly() }
                } else {
                    finishedLog
                }
                if (log == null) {
                    mutableState.update {
                        it.copy(
                            export = LabExportUi(
                                error = "Start monitoring before exporting."
                            )
                        )
                    }
                    return@launch
                }

                val audioFiles = finishedAudioFiles
                val zip = withContext(ioDispatcher) { exporter.export(log, audioFiles) }
                mutableState.update {
                    it.copy(
                        eventCount = log.events.size,
                        clipCount = audioFiles.size,
                        export = LabExportUi(
                            file = zip,
                            fileName = zip.name,
                            status = "Exported " + log.events.size + " events and " +
                                audioFiles.size + " audio clips."
                        )
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                mutableState.update {
                    it.copy(
                        export = LabExportUi(
                            error = "Export failed: " +
                                (error.message ?: "unknown error")
                        )
                    )
                }
            }
        }
    }

    fun clearLabData() {
        viewModelScope.launch {
            monitorDesired = false
            endGuided(pause = false)
            stopCapture()
            calibrationGeneration++
            synchronized(silenceLock) {
                silenceBuffer = null
                silenceFilled = 0
            }
            if (recorderActive) {
                withContext(ioDispatcher) { stopRecorderQuietly() }
            }
            recorder = null
            recorderActive = false
            finishedLog = null
            finishedAudioFiles = emptyList()
            try {
                withContext(ioDispatcher) { exporter.clear() }
                mutableState.value = LabUiState(
                    monitorStatus = LabMonitorStatus.STOPPED,
                    inputLevelDb = -120.0,
                    audioRecordingEnabled = recordAudioDesired,
                    songs = mutableState.value.songs,
                    selectedSongId = mutableState.value.selectedSongId,
                    currentInputGain = mutableState.value.currentInputGain,
                    currentNoteThresholdDb = mutableState.value.currentNoteThresholdDb,
                    export = LabExportUi(status = "Lab data cleared."),
                    actionMessage = "Lab sessions and exports were deleted from this device."
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                mutableState.update {
                    it.copy(
                        export = LabExportUi(
                            error = "Clear failed: " +
                                (error.message ?: "unknown error")
                        )
                    )
                }
            }
        }
    }

    fun onShareError(message: String) {
        mutableState.update {
            it.copy(export = it.export.copy(error = message))
        }
    }

    override fun onCleared() {
        monitorDesired = false
        endGuided(pause = false)
        stopCapture()
        if (recorderActive) {
            stopRecorderQuietly()
        }
        recorder = null
        recorderActive = false
        super.onCleared()
    }

    private fun startCaptureIfNeeded() {
        if (!monitorDesired) return
        if (capture != null) return

        val newCapture = audioCaptureFactory.create()
        val format = newCapture.format
        lastLevelUpdateNanos = 0L
        mutableState.update {
            it.copy(
                monitorStatus = LabMonitorStatus.STARTING,
                sampleRate = format.sampleRate,
                audioSource = format.sourceName,
                errorMessage = null,
                permissionDenied = false,
                routeMessage = null
            )
        }

        capture = newCapture
        newCapture.setOnBlock(::handleBlock)
        newCapture.setOnError(::handleCaptureError)

        if (format.sampleRate <= 0) {
            // UnavailableAudioCapture reports its PermissionDenied /
            // InitializationFailed error synchronously from start().
            newCapture.start()
            if (capture === newCapture) {
                mutableState.update {
                    it.copy(monitorStatus = LabMonitorStatus.ERROR)
                }
            }
            return
        }

        val newDetector = try {
            detectorSessionFactory.create(format.sampleRate)
        } catch (error: Throwable) {
            capture = null
            runCatching { newCapture.close() }
            mutableState.update {
                it.copy(
                    monitorStatus = LabMonitorStatus.ERROR,
                    errorMessage = "Could not start the detector: " +
                        (error.message ?: error.javaClass.simpleName)
                )
            }
            return
        }

        val newRecorder = ensureRecorder(format)
        if (newRecorder == null) {
            capture = null
            detector = null
            runCatching { newCapture.close() }
            mutableState.update {
                it.copy(
                    monitorStatus = LabMonitorStatus.ERROR,
                    errorMessage = "Could not start the lab recorder."
                )
            }
            return
        }

        detector = newDetector
        applyDetectorSelection()
        newCapture.start()
        if (capture === newCapture && mutableState.value.monitorStatus == LabMonitorStatus.STARTING) {
            mutableState.update { it.copy(monitorStatus = LabMonitorStatus.RUNNING) }
        }
    }

    private fun ensureRecorder(format: AudioFormatInfo): LabRecorderSession? {
        val existing = recorder
        if (existing != null && recorderActive) return existing

        val settings = mutableState.value
        val config = LabRecorderConfig(
            deviceInfo = LabDeviceInfo(
                model = deviceModel,
                android = androidVersion,
                sampleRate = format.sampleRate,
                frameSize = detectorConfig.noteFrameHigh,
                hopSize = detectorConfig.onsetHop,
                audioSource = format.sourceName
            ),
            settings = LabSettingsSnapshot(
                inputGain = currentInputGain(),
                noteThresholdDb = settings.currentNoteThresholdDb,
                candidateRadius = detectorConfig.candidateRadius
            ),
            recordAudioByDefault = recordAudioDesired
        )
        val newRecorder = try {
            recorderSessionFactory.create(config)
        } catch (error: Throwable) {
            mutableState.update {
                it.copy(
                    errorMessage = "Could not create the lab recorder: " +
                        (error.message ?: error.javaClass.simpleName)
                )
            }
            return null
        }

        val sessionId = sessionIdGenerator()
        try {
            newRecorder.start(sessionId)
            newRecorder.setAudioRecordingEnabled(recordAudioDesired)
        } catch (error: Throwable) {
            mutableState.update {
                it.copy(
                    errorMessage = "Could not start the lab recorder: " +
                        (error.message ?: error.javaClass.simpleName)
                )
            }
            runCatching { newRecorder.stop() }
            return null
        }

        recorder = newRecorder
        recorderActive = true
        finishedLog = null
        finishedAudioFiles = emptyList()
        mutableState.update {
            it.copy(
                sessionId = sessionId,
                recorderActive = true,
                eventCount = 0,
                clipCount = 0,
                analyses = emptyList(),
                lastEvent = null,
                lastLabel = null,
                export = LabExportUi()
            )
        }
        return newRecorder
    }

    private fun currentInputGain(): Float {
        return mutableState.value.currentInputGain
    }

    private fun stopCapture() {
        val current = capture
        capture = null
        detector = null
        lastLevelUpdateNanos = 0L
        current?.let {
            runCatching { it.stop() }
            runCatching { it.close() }
        }
        mutableState.update {
            it.copy(
                monitorStatus = LabMonitorStatus.STOPPED,
                inputLevelDb = -120.0
            )
        }
    }

    private fun handleBlock(block: AudioBlock) {
        if (block.samples.isEmpty()) return
        val level = rmsLevelDb(block.samples)
        val guidedAtBlockStart = guided
        val guidedStepAtBlockStart = guidedAtBlockStart
            ?.engine
            ?.state
            ?.value
            ?.stepIndex

        if (recorderActive) {
            recorder?.onBlock(block)
        }

        if (mutableState.value.calibration.stage == LabCalibrationStage.MEASURING_SILENCE) {
            ingestCalibrationSilence(block)
        }

        val activeDetector = detector ?: run {
            updateInputLevel(level, block.tNanos)
            return
        }
        val events = try {
            activeDetector.process(block)
        } catch (error: Throwable) {
            handleDetectionFailure(error)
            return
        }
        val activeRecorder = recorder
        for (event in events) {
            if (recorderActive) {
                activeRecorder?.onDetection(event)
            }
            handleDetectionEvent(
                event = event,
                guidedAtBlockStart = guidedAtBlockStart,
                guidedStepAtBlockStart = guidedStepAtBlockStart
            )
        }
        updateInputLevel(level, block.tNanos)
    }

    private fun handleDetectionFailure(error: Throwable) {
        stopCapture()
        guided?.let { run ->
            if (run.engine.state.value.phase != PracticePhase.PAUSED) {
                run.engine.pause()
            }
        }
        mutableState.update {
            it.copy(
                monitorStatus = LabMonitorStatus.ERROR,
                errorMessage = "Detection stopped: " +
                    (error.message ?: error.javaClass.simpleName)
            )
        }
    }

    private fun handleDetectionEvent(
        event: DetectionEvent,
        guidedAtBlockStart: GuidedRun?,
        guidedStepAtBlockStart: Int?
    ) {
        val record = event.toLabEventRecord()
        val expected = record.expectedMidis
        val detected = record.detectedMidis
        val bestMidi = event.scores.maxByOrNull { it.rank }?.midi
        val analysis = LabAnalysisUi(
            id = analysisIds.incrementAndGet(),
            timestampMs = event.decisionTimeMs.roundToLong(),
            expectedMidis = expected,
            detectedMidis = detected,
            bestMidi = bestMidi,
            decision = event.decision.name,
            expectedScoreDb = event.features.expectedScoreDb.finiteOrZero(),
            bestScoreDb = event.features.bestScoreDb.finiteOrZero(),
            noiseFloorDb = event.features.noiseFloorDb.finiteOrZero(),
            onset = event.features.onsetFlux > 0.0,
            latencyMs = event.latencyMs.finiteOrZero(),
            missingMidis = record.missingMidis,
            extraMidis = record.extraMidis,
            noteCount = record.noteCount,
            chordSize = record.chordSize
        )
        mutableState.update { current ->
            current.copy(
                noiseFloorDb = event.features.noiseFloorDb.finiteOrZero(),
                expectedMidis = expected,
                detectedMidis = detected,
                missingMidis = record.missingMidis,
                extraMidis = record.extraMidis,
                noteCount = record.noteCount,
                chordSize = record.chordSize,
                bestMidi = bestMidi,
                expectedScoreDb = event.features.expectedScoreDb.finiteOrZero(),
                bestScoreDb = event.features.bestScoreDb.finiteOrZero(),
                onset = event.features.onsetFlux > 0.0,
                analyses = (listOf(analysis) + current.analyses).take(MAX_ANALYSES),
                lastEvent = record,
                lastLabel = null,
                eventCount = current.eventCount + 1
            )
        }

        val run = guided ?: return
        // Repeated notes keep the same expected set across consecutive steps.
        // Compare the step captured before analysis as well, so an event from an
        // attack that was already consumed cannot advance the next repeated note.
        if (run !== guidedAtBlockStart) return
        if (
            guidedStepAtBlockStart == null ||
            run.engine.state.value.stepIndex != guidedStepAtBlockStart
        ) {
            return
        }
        val snapshot = run.engine.state.value
        val listening = snapshot.phase == PracticePhase.LISTENING ||
            snapshot.phase == PracticePhase.WRONG
        if (!listening) return
        if (snapshot.expectedMidis.toSet() != expected.toSet()) return

        // Calibration is deliberately single-note only. Guard the score and
        // check engine against a multi-note event even if a detector adapter
        // somehow emits one while calibration is running.
        if (
            run.isCalibration &&
            event.decision == Decision.CORRECT &&
            expected.size == 1
        ) {
            recordCalibrationScore(
                midi = expected.firstOrNull(),
                scoreDb = event.features.expectedScoreDb
            )
        }
        run.engine.onDetection(
            DetectionInput(
                expectedMidis = snapshot.expectedMidis.distinct().sorted(),
                detectedMidis = detected,
                missingMidis = record.missingMidis,
                extraMidis = record.extraMidis,
                decision = event.decision.toNoteDecision()
            )
        )
    }

    private fun beginGuidedSequence(
        sequence: LabSequence?,
        chart: Chart,
        title: String
    ) {
        if (chart.notes.isEmpty()) {
            mutableState.update {
                it.copy(actionMessage = "That test has no playable notes.")
            }
            return
        }
        if (!mutableState.value.isMonitoring) {
            startMonitoring()
        }
        if (!mutableState.value.isMonitoring) {
            mutableState.update {
                it.copy(actionMessage = "Start monitoring before running a guided test.")
            }
            return
        }
        if (mutableState.value.monitorStatus == LabMonitorStatus.ERROR) {
            return
        }
        beginGuidedChart(
            sequence = sequence,
            chart = chart,
            title = title,
            isCalibration = false
        )
    }

    private fun beginGuidedChart(
        sequence: LabSequence?,
        chart: Chart,
        title: String,
        isCalibration: Boolean
    ): GuidedRun? {
        endGuided(pause = false)
        if (!mutableState.value.isMonitoring) {
            startMonitoring()
        }
        if (!mutableState.value.isMonitoring) {
            mutableState.update {
                it.copy(actionMessage = "Start monitoring before running a guided test.")
            }
            return null
        }

        if (!isCalibration) {
            abortCalibration(
                message = "Calibration canceled when a guided test started.",
                includeChecks = true
            )
        }

        val engine = WaitModePracticeEngine(
            chart = chart,
            config = PracticeConfig(
                fallDurationMs = 0L,
                advanceDelayMs = GUIDED_ADVANCE_DELAY_MS
            ),
            scope = viewModelScope
        )
        val run = GuidedRun(
            sequence = sequence,
            chart = chart,
            title = title,
            engine = engine,
            isCalibration = isCalibration
        )
        guided = run
        detector?.reset()
        mutableState.update {
            it.copy(
                guided = run.toUi(engine.state.value),
                actionMessage = null,
                errorMessage = null
            )
        }

        guidedJob?.cancel()
        guidedJob = viewModelScope.launch {
            engine.state.collect { snapshot ->
                if (guided !== run) return@collect
                mutableState.update { current ->
                    current.copy(guided = run.toUi(snapshot))
                }
                applyDetectorSelection()
                if (
                    isCalibration &&
                    (snapshot.completed || snapshot.phase == PracticePhase.COMPLETE)
                ) {
                    finalizeCalibration()
                }
            }
        }
        engine.start()
        applyDetectorSelection()
        return run
    }

    private fun endGuided(pause: Boolean) {
        val run = guided
        guided = null
        guidedJob?.cancel()
        guidedJob = null
        if (run != null && pause) {
            run.engine.pause()
        }
        mutableState.update { it.copy(guided = null) }
    }

    private fun applyDetectorSelection() {
        val activeDetector = detector ?: return
        if (mutableState.value.calibration.stage == LabCalibrationStage.MEASURING_SILENCE) {
            activeDetector.setArmed(false)
            return
        }
        val run = guided
        if (run != null) {
            val snapshot = run.engine.state.value
            val listening = snapshot.phase == PracticePhase.LISTENING ||
                snapshot.phase == PracticePhase.WRONG
            if (listening && snapshot.expectedMidis.isNotEmpty()) {
                activeDetector.setExpected(snapshot.expectedMidis)
                activeDetector.setArmed(true)
            } else {
                activeDetector.setArmed(false)
            }
        } else {
            activeDetector.setExpected(listOf(mutableState.value.monitorExpectedMidi))
            activeDetector.setArmed(true)
        }
    }

    private fun ingestCalibrationSilence(block: AudioBlock) {
        var progress: Float? = null
        var completed: Pair<FloatArray, Int>? = null
        synchronized(silenceLock) {
            val buffer = silenceBuffer ?: return@synchronized
            if (block.sampleRate != silenceSampleRate) {
                silenceBuffer = null
                silenceFilled = 0
                progress = -1f
                return@synchronized
            }
            val remaining = buffer.size - silenceFilled
            if (remaining <= 0) return@synchronized
            val count = minOf(remaining, block.samples.size)
            block.samples.copyInto(buffer, destinationOffset = silenceFilled, endIndex = count)
            silenceFilled += count
            if (silenceFilled >= buffer.size) {
                completed = buffer.copyOf() to silenceSampleRate
                silenceBuffer = null
            } else {
                progress = silenceFilled.toFloat() / buffer.size.toFloat()
            }
        }

        val measured = completed
        if (measured != null) {
            mutableState.update {
                it.copy(
                    calibration = it.calibration.copy(progress = 1f)
                )
            }
            analyzeSilence(measured.first, measured.second)
        } else {
            val newProgress = progress
            if (newProgress != null && newProgress < 0f) {
                calibrationGeneration++
                mutableState.update {
                    it.copy(
                        calibration = it.calibration.copy(
                            stage = LabCalibrationStage.ERROR,
                            message = "The capture sample rate changed; measure again."
                        )
                    )
                }
            } else if (newProgress != null) {
                mutableState.update {
                    it.copy(calibration = it.calibration.copy(progress = newProgress))
                }
            }
        }
    }

    private fun analyzeSilence(samples: FloatArray, sampleRate: Int) {
        val generation = calibrationGeneration
        viewModelScope.launch(analysisDispatcher) {
            val measurement = try {
                LabNoiseCalibration.analyze(
                    samples = samples,
                    sampleRate = sampleRate,
                    config = detectorConfig
                )
            } catch (error: Throwable) {
                withContext(Dispatchers.Main.immediate) {
                    if (generation == calibrationGeneration) {
                        mutableState.update {
                            it.copy(
                                calibration = it.calibration.copy(
                                    stage = LabCalibrationStage.ERROR,
                                    message = "Noise measurement failed: " +
                                        (error.message ?: "unknown error")
                                )
                            )
                        }
                    }
                }
                return@launch
            }
            withContext(Dispatchers.Main.immediate) {
                if (
                    generation != calibrationGeneration ||
                    mutableState.value.calibration.stage !=
                    LabCalibrationStage.MEASURING_SILENCE
                ) {
                    return@withContext
                }
                mutableState.update {
                    it.copy(
                        calibration = it.calibration.copy(
                            stage = LabCalibrationStage.CHECKS,
                            progress = 1f,
                            silenceLevelDb = measurement.silenceLevelDb,
                            noiseFloorDb = measurement.noiseFloorDb,
                            message = "Noise floor measured. Play C4, E4, G4 and C5."
                        )
                    )
                }
                val run = beginGuidedChart(
                    sequence = null,
                    chart = calibrationChart(),
                    title = "Calibration checks",
                    isCalibration = true
                )
                if (run == null) {
                    mutableState.update {
                        it.copy(
                            calibration = it.calibration.copy(
                                stage = LabCalibrationStage.ERROR,
                                message = "Could not start the calibration checks."
                            )
                        )
                    }
                }
            }
        }
    }

    private fun recordCalibrationScore(midi: Int?, scoreDb: Double) {
        if (midi == null || !scoreDb.isFinite()) return
        mutableState.update { current ->
            if (current.calibration.stage != LabCalibrationStage.CHECKS) {
                current
            } else {
                current.copy(
                    calibration = current.calibration.copy(
                        checks = current.calibration.checks.map { check ->
                            if (check.midi == midi && check.scoreDb == null) {
                                check.copy(scoreDb = scoreDb)
                            } else {
                                check
                            }
                        }
                    )
                )
            }
        }
    }

    private fun finalizeCalibration() {
        val current = mutableState.value.calibration
        if (current.stage != LabCalibrationStage.CHECKS) return
        val scores = current.checks.mapNotNull { it.scoreDb }
        val suggested = LabCalibrationSuggestion.suggest(scores)
        val complete = scores.size == current.checks.size
        mutableState.update {
            it.copy(
                calibration = it.calibration.copy(
                    stage = LabCalibrationStage.COMPLETE,
                    suggestedThresholdDb = suggested,
                    message = if (complete) {
                        "Calibration complete. Save the suggested T_NOTE or measure again."
                    } else {
                        "Some checks produced no score. Retry the checks."
                    }
                )
            )
        }
        endGuided(pause = true)
        applyDetectorSelection()
    }

    private fun resumeGuidedIfPaused() {
        val run = guided ?: return
        if (run.engine.state.value.phase == PracticePhase.PAUSED) {
            run.engine.resume()
        }
    }

    private fun abortCalibration(message: String, includeChecks: Boolean) {
        val stage = mutableState.value.calibration.stage
        val shouldAbort = stage == LabCalibrationStage.MEASURING_SILENCE ||
            (includeChecks && stage == LabCalibrationStage.CHECKS)
        if (!shouldAbort) return
        calibrationGeneration++
        synchronized(silenceLock) {
            silenceBuffer = null
            silenceFilled = 0
        }
        mutableState.update {
            it.copy(
                calibration = it.calibration.copy(
                    stage = LabCalibrationStage.IDLE,
                    progress = 0f,
                    message = message
                )
            )
        }
    }

    private fun updateInputLevel(levelDb: Double, tNanos: Long) {
        if (
            lastLevelUpdateNanos != 0L &&
            tNanos - lastLevelUpdateNanos < LEVEL_UPDATE_INTERVAL_NANOS
        ) {
            return
        }
        lastLevelUpdateNanos = tNanos
        val clipCount = if (recorderActive) {
            recorder?.audioFiles?.size ?: 0
        } else {
            mutableState.value.clipCount
        }
        mutableState.update {
            it.copy(
                inputLevelDb = levelDb.coerceIn(-120.0, 0.0),
                clipCount = clipCount
            )
        }
    }

    private fun handleCaptureError(error: AudioCaptureError) {
        stopCapture()
        guided?.let { run ->
            if (run.engine.state.value.phase != PracticePhase.PAUSED) {
                run.engine.pause()
            }
        }
        if (mutableState.value.calibration.stage == LabCalibrationStage.MEASURING_SILENCE) {
            calibrationGeneration++
            synchronized(silenceLock) {
                silenceBuffer = null
                silenceFilled = 0
            }
        }
        val (permissionDenied, message) = when (error) {
            is AudioCaptureError.PermissionDenied -> true to error.message
            is AudioCaptureError.InitializationFailed -> false to error.message
            is AudioCaptureError.ReadFailed -> false to error.message
            is AudioCaptureError.RouteChanged -> false to error.message
        }
        mutableState.update {
            it.copy(
                monitorStatus = LabMonitorStatus.ERROR,
                permissionDenied = permissionDenied,
                errorMessage = if (error is AudioCaptureError.RouteChanged) null else message,
                routeMessage = if (error is AudioCaptureError.RouteChanged) message else null,
                calibration = if (
                    it.calibration.stage == LabCalibrationStage.MEASURING_SILENCE
                ) {
                    it.calibration.copy(
                        stage = LabCalibrationStage.IDLE,
                        progress = 0f,
                        message = "Noise measurement stopped because capture stopped."
                    )
                } else {
                    it.calibration
                }
            )
        }
    }

    private fun stopRecorderQuietly(): LabLog? {
        val activeRecorder = recorder
        if (!recorderActive || activeRecorder == null) return finishedLog
        recorderActive = false
        mutableState.update { it.copy(recorderActive = false) }
        return try {
            val log = activeRecorder.stop()
            finishedLog = log
            finishedAudioFiles = activeRecorder.audioFiles
            log
        } catch (_: Throwable) {
            null
        }
    }

    private fun GuidedRun.toUi(snapshot: PracticeSnapshot): LabGuidedUi =
        LabGuidedUi(
            title = title,
            sequence = sequence,
            calibration = isCalibration,
            phase = snapshot.phase,
            stepIndex = snapshot.stepIndex,
            totalSteps = snapshot.totalSteps,
            expectedMidis = snapshot.expectedMidis.distinct().sorted(),
            firstTryCorrect = snapshot.firstTryCorrect,
            wrongAttempts = snapshot.wrongAttempts,
            completed = snapshot.completed || snapshot.phase == PracticePhase.COMPLETE,
            heardMidis = snapshot.heardMidis.distinct().sorted(),
            missingMidis = snapshot.missingMidis.distinct().sorted(),
            extraMidis = snapshot.extraMidis.distinct().sorted(),
            toneCorrect = snapshot.toneCorrect,
            toneTotal = snapshot.toneTotal
        )

    private class GuidedRun(
        val sequence: LabSequence?,
        val chart: Chart,
        val title: String,
        val engine: PracticeEngine,
        val isCalibration: Boolean
    )

    companion object {
        fun factory(
            audioCaptureFactory: AudioCaptureFactory,
            detectorSessionFactory: DetectorSessionFactory,
            settingsRepository: SettingsRepository,
            songRepository: SongRepository,
            recorderSessionFactory: LabRecorderSessionFactory,
            exporter: LabExporter,
            deviceModel: String,
            androidVersion: String,
            detectorConfig: DetectorConfig = DetectorConfig()
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(LabViewModel::class.java)) {
                        "Unsupported ViewModel class: ${modelClass.name}"
                    }
                    return LabViewModel(
                        audioCaptureFactory = audioCaptureFactory,
                        detectorSessionFactory = detectorSessionFactory,
                        settingsRepository = settingsRepository,
                        songSource = RepositoryLabSongSource(songRepository),
                        recorderSessionFactory = recorderSessionFactory,
                        exporter = exporter,
                        deviceModel = deviceModel,
                        androidVersion = androidVersion,
                        detectorConfig = detectorConfig
                    ) as T
                }
            }
    }
}

/** Pure FFT + NoiseFloorTracker measurement used by lab calibration. */
internal data class LabNoiseMeasurement(
    val silenceLevelDb: Double,
    val noiseFloorDb: Double
)

internal object LabNoiseCalibration {
    private const val FRAME_SIZE = 2048
    private const val HOP_SIZE = FRAME_SIZE / 2

    fun analyze(
        samples: FloatArray,
        sampleRate: Int,
        config: DetectorConfig
    ): LabNoiseMeasurement {
        require(sampleRate > 0) { "sampleRate must be positive" }
        val silenceLevel = amplitudeDb(rms(samples, 0, samples.size))
            .coerceIn(-120.0, 0.0)
        if (samples.size < FRAME_SIZE) {
            return LabNoiseMeasurement(silenceLevel, -120.0)
        }

        val gain = config.inputGain
        val gained = FloatArray(samples.size) { index ->
            (samples[index] * gain).coerceIn(-1.0, 1.0).toFloat()
        }
        DcBlocker(sampleRate.toDouble()).process(gained)

        val window = Window.create(WindowType.HANN, FRAME_SIZE)
        val fft = Fft(FRAME_SIZE)
        val tracker = NoiseFloorTracker(
            config = config.copy(sampleRate = sampleRate),
            frameSize = FRAME_SIZE
        )
        val real = DoubleArray(FRAME_SIZE)
        val imag = DoubleArray(FRAME_SIZE)
        val power = DoubleArray(FRAME_SIZE / 2 + 1)

        var offset = 0
        while (offset + FRAME_SIZE <= samples.size) {
            var sum = 0.0
            for (index in 0 until FRAME_SIZE) {
                val sample = gained[offset + index]
                real[index] = sample * window[index]
                imag[index] = 0.0
                val value = sample.toDouble()
                sum += value * value
            }
            fft.forward(real, imag)
            Spectrum.power(real, imag, power)
            val frameRms = sqrt(sum / FRAME_SIZE)
            tracker.update(power, amplitudeDb(frameRms), frozen = false)
            offset += HOP_SIZE
        }

        val meanFloor = if (tracker.isInitialized) {
            tracker.floor.sum() / tracker.floor.size
        } else {
            Db.EPS
        }
        return LabNoiseMeasurement(
            silenceLevelDb = silenceLevel,
            noiseFloorDb = Db.powerToDb(meanFloor)
        )
    }

    private fun rms(samples: FloatArray, offset: Int, length: Int): Double {
        if (length <= 0) return 0.0
        var sum = 0.0
        for (index in offset until offset + length) {
            val value = samples[index].toDouble()
            sum += value * value
        }
        return sqrt(sum / length)
    }

    private fun amplitudeDb(amplitude: Double): Double =
        Db.amplitudeToDb(amplitude)
}

internal object LabCalibrationSuggestion {
    /**
     * The four guided check scores are harmonic SNRs for real notes. Using the
     * weakest successful note minus a small margin leaves headroom for softer
     * attacks while staying inside the product's T_NOTE range.
     */
    fun suggest(checkScoresDb: List<Double>): Float? {
        val weakest = checkScoresDb
            .filter { it.isFinite() }
            .minOrNull()
            ?: return null
        val suggested = (weakest - CHECK_MARGIN_DB)
            .coerceIn(
                AppSettings.MIN_NOTE_THRESHOLD_DB.toDouble(),
                AppSettings.MAX_NOTE_THRESHOLD_DB.toDouble()
            )
        return ((suggested * 2.0).roundToInt() / 2.0).toFloat()
    }
}

private fun SongEntity.toLabSongSummary(): LabSongSummary =
    LabSongSummary(id = id, title = title)

private fun Decision.toNoteDecision(): NoteDecision = when (this) {
    Decision.CORRECT -> NoteDecision.CORRECT
    Decision.WRONG -> NoteDecision.WRONG
    Decision.NONE -> NoteDecision.NONE
}

private fun Double.finiteOrZero(): Double = if (isFinite()) this else 0.0

private fun formatDb(value: Double): String =
    String.format(java.util.Locale.ROOT, "%.1f", value)

private fun rmsLevelDb(samples: FloatArray): Double {
    if (samples.isEmpty()) return -120.0
    var sum = 0.0
    for (sample in samples) {
        val value = sample.toDouble()
        sum += value * value
    }
    val rms = sqrt(sum / samples.size)
    return (20.0 * log10(rms + 1e-12)).coerceIn(-120.0, 0.0)
}

private fun defaultCalibrationChecks(): List<LabCalibrationCheckUi> =
    CALIBRATION_MIDIS.map { midi ->
        LabCalibrationCheckUi(midi = midi, noteName = labMidiName(midi))
    }

internal fun labMidiName(midi: Int): String {
    val clamped = midi.coerceIn(0, 127)
    return LAB_NOTE_NAMES[clamped % 12] + ((clamped / 12) - 1)
}

internal fun labMidiNames(midis: List<Int>): String =
    if (midis.isEmpty()) {
        "\u2014"
    } else {
        midis.distinct().sorted().joinToString(" / ") { labMidiName(it) }
    }

internal fun buildSequenceChart(sequence: LabSequence): Chart {
    val steps = when (sequence) {
        LabSequence.C_MAJOR -> listOf(60, 62, 64, 65, 67, 69, 71, 72)
            .map(::listOf)
        LabSequence.CHROMATIC -> (60..71).map(::listOf)
        LabSequence.BLACK_KEYS -> listOf(61, 63, 66, 68, 70, 73)
            .map(::listOf)
        LabSequence.REPEATED_NOTES -> listOf(60, 60, 60, 60, 64, 64, 64, 64)
            .map(::listOf)
        LabSequence.OCTAVE_PAIRS -> listOf(48, 60, 57, 69, 60, 72)
            .map(::listOf)
        LabSequence.C_MAJOR_CHORD -> listOf(
            listOf(60, 64, 67),
            listOf(64, 67, 72),
            listOf(67, 72, 76)
        )
        LabSequence.G_MAJOR_CHORD -> listOf(
            listOf(67, 71, 74),
            listOf(71, 74, 79),
            listOf(74, 79, 83)
        )
        LabSequence.A_MINOR_CHORD -> listOf(
            listOf(69, 72, 76),
            listOf(72, 76, 81),
            listOf(76, 81, 84)
        )
        LabSequence.REGISTER_CHORDS -> listOf(
            listOf(48, 52, 55, 60),
            listOf(55, 59, 62, 67),
            listOf(57, 60, 64, 69)
        )
        LabSequence.FIRST_20_OF_SONG ->
            throw IllegalArgumentException("Song tests must supply a chart")
    }
    return chartOfSets(
        songId = "lab-" + sequence.name.lowercase(),
        title = sequence.label,
        steps = steps
    )
}

private fun calibrationChart(): Chart = chartOfSets(
    songId = "lab-calibration",
    title = "Calibration checks",
    steps = CALIBRATION_MIDIS.map(::listOf)
)

private fun chartOfSets(
    songId: String,
    title: String,
    steps: List<List<Int>>
): Chart {
    require(steps.isNotEmpty() && steps.all { it.isNotEmpty() }) {
        "lab charts must contain at least one note per step"
    }
    return Chart(
        songId = songId,
        title = title,
        sourceFile = "lab",
        trackIndex = 0,
        trackName = null,
        notes = steps.mapIndexed { index, rawExpected ->
            val expectedMidis = rawExpected.distinct().sorted()
            ChartNote(
                index = index,
                midi = expectedMidis.last(),
                expectedMidis = expectedMidis,
                startMs = index * 1_000L,
                durationMs = 500L,
                velocity = 90
            )
        }
    )
}

private const val MAX_ANALYSES = 20
private const val CALIBRATION_SECONDS = 2
private const val GUIDED_ADVANCE_DELAY_MS = 120L
private const val CHECK_MARGIN_DB = 3.0
private const val LEVEL_UPDATE_INTERVAL_NANOS = 40_000_000L
private val CALIBRATION_MIDIS = listOf(60, 64, 67, 72)
private val LAB_NOTE_NAMES = arrayOf(
    "C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"
)
