package com.keyvee.pianocoach.ui.lab

import com.keyvee.chart.Chart
import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectionEvent
import com.keyvee.detector.engine.FrameFeatures
import com.keyvee.detector.engine.NoteScore
import com.keyvee.pianocoach.audio.AudioBlock
import com.keyvee.pianocoach.audio.AudioCapture
import com.keyvee.pianocoach.audio.AudioCaptureError
import com.keyvee.pianocoach.audio.AudioCaptureFactory
import com.keyvee.pianocoach.audio.AudioFormatInfo
import com.keyvee.pianocoach.audio.DetectorSession
import com.keyvee.pianocoach.audio.DetectorSessionFactory
import com.keyvee.pianocoach.lab.LabEventRecord
import com.keyvee.pianocoach.lab.LabExporter
import com.keyvee.pianocoach.lab.LabLabel
import com.keyvee.pianocoach.lab.LabLog
import com.keyvee.pianocoach.lab.LabRecorderConfig
import com.keyvee.pianocoach.lab.LabRecorderSession
import com.keyvee.pianocoach.lab.LabRecorderSessionFactory
import com.keyvee.pianocoach.lab.LabSongSource
import com.keyvee.pianocoach.lab.LabSongSummary
import com.keyvee.pianocoach.lab.toLabEventRecord
import java.io.File
import java.util.ArrayDeque
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

internal class FakeLabAudioCapture(
    override val format: AudioFormatInfo = AudioFormatInfo(
        sampleRate = 48_000,
        channels = 1,
        encodingBits = 16,
        sourceName = "UNPROCESSED"
    )
) : AudioCapture {
    private var blockListener: ((AudioBlock) -> Unit)? = null
    private var errorListener: ((AudioCaptureError) -> Unit)? = null

    var startCalls = 0
        private set
    var stopCalls = 0
        private set
    var closeCalls = 0
        private set
    var errorOnStart: AudioCaptureError? = null

    override fun start() {
        startCalls++
        errorOnStart?.let { errorListener?.invoke(it) }
    }

    override fun stop() {
        stopCalls++
    }

    override fun close() {
        closeCalls++
    }

    override fun setOnBlock(listener: (AudioBlock) -> Unit) {
        blockListener = listener
    }

    override fun setOnError(listener: (AudioCaptureError) -> Unit) {
        errorListener = listener
    }

    fun emitBlock(block: AudioBlock) {
        blockListener?.invoke(block)
    }

    fun emitError(error: AudioCaptureError) {
        errorListener?.invoke(error)
    }
}

internal class FakeLabCaptureFactory(
    var format: AudioFormatInfo = AudioFormatInfo(
        sampleRate = 48_000,
        channels = 1,
        encodingBits = 16,
        sourceName = "UNPROCESSED"
    )
) : AudioCaptureFactory {
    val captures = mutableListOf<FakeLabAudioCapture>()
    var errorOnStart: AudioCaptureError? = null

    override fun create(sampleRatePreference: List<Int>): AudioCapture {
        val capture = FakeLabAudioCapture(format)
        capture.errorOnStart = errorOnStart
        captures += capture
        return capture
    }

    val latest: FakeLabAudioCapture
        get() = captures.last()
}

internal class FakeLabDetectorSession(
    override val sampleRate: Int
) : DetectorSession {
    private val queuedEvents = ArrayDeque<List<DetectionEvent>>()

    val expectedHistory = mutableListOf<List<Int>>()
    val armedHistory = mutableListOf<Boolean>()
    var currentExpected: List<Int> = listOf(60)
        private set
    var armed = false
        private set
    var resetCalls = 0
        private set
    var processCalls = 0
        private set
    var onProcess: (() -> Unit)? = null

    override fun setExpected(midis: List<Int>) {
        currentExpected = midis
        expectedHistory += midis
    }

    override fun setArmed(armed: Boolean) {
        this.armed = armed
        armedHistory += armed
    }

    override fun process(block: AudioBlock): List<DetectionEvent> {
        processCalls++
        onProcess?.invoke()
        return queuedEvents.pollFirst().orEmpty()
    }

    override fun reset() {
        resetCalls++
    }

    fun queueEvents(events: List<DetectionEvent>) {
        queuedEvents.addLast(events)
    }

    fun queueEvent(event: DetectionEvent) {
        queueEvents(listOf(event))
    }
}

internal class FakeLabDetectorSessionFactory : DetectorSessionFactory {
    val sessions = mutableListOf<FakeLabDetectorSession>()
    val sampleRates = mutableListOf<Int>()

    override fun create(sampleRate: Int): DetectorSession {
        sampleRates += sampleRate
        return FakeLabDetectorSession(sampleRate).also { sessions += it }
    }

    val latest: FakeLabDetectorSession
        get() = sessions.last()
}

internal class FakeLabRecorderSession(
    val config: LabRecorderConfig
) : LabRecorderSession {
    val blocks = mutableListOf<AudioBlock>()
    val events = mutableListOf<DetectionEvent>()
    val labels = mutableListOf<LabLabel>()
    val audioFileList = mutableListOf<File>()

    var started = false
        private set
    var stopped = false
        private set
    var sessionId: String? = null
        private set
    var audioEnabled = false
        private set
    var stoppedLog: LabLog? = null
        private set

    override val audioFiles: List<File>
        get() = audioFileList.toList()

    override val audioIsRecording: Boolean
        get() = audioEnabled

    override val audioWriteError: Throwable? = null

    override fun start(sessionId: String) {
        started = true
        this.sessionId = sessionId
    }

    override fun onBlock(block: AudioBlock) {
        blocks += block
    }

    override fun onDetection(event: DetectionEvent) {
        events += event
    }

    override fun labelLast(label: LabLabel) {
        labels += label
    }

    override fun setAudioRecordingEnabled(enabled: Boolean) {
        audioEnabled = enabled
    }

    override fun stop(): LabLog {
        stopped = true
        val records = events.mapIndexed { index, event ->
            val label = if (index == events.lastIndex) labels.lastOrNull() else null
            event.toLabEventRecord(label)
        }
        return LabLog(
            sessionId = sessionId ?: "lab-test",
            createdAt = "2026-12-06T10:30:00Z",
            device = config.deviceInfo,
            settings = config.settings,
            events = records,
            audio = audioFileList.map { "audio/${it.name}" }
        ).also { stoppedLog = it }
    }
}

internal class FakeLabRecorderSessionFactory : LabRecorderSessionFactory {
    val sessions = mutableListOf<FakeLabRecorderSession>()
    val configs = mutableListOf<LabRecorderConfig>()

    override fun create(config: LabRecorderConfig): LabRecorderSession {
        configs += config
        return FakeLabRecorderSession(config).also { sessions += it }
    }

    val latest: FakeLabRecorderSession
        get() = sessions.last()
}

internal class FakeLabExporter : LabExporter {
    var exportCalls = 0
        private set
    var clearCalls = 0
        private set
    var lastLog: LabLog? = null
        private set
    var lastAudioFiles: List<File> = emptyList()
        private set
    var nextFile: File = File("build/lab-export-test.zip")
        private set

    fun setNextFile(file: File) {
        nextFile = file
    }

    override fun export(log: LabLog, audioFiles: List<File>): File {
        exportCalls++
        lastLog = log
        lastAudioFiles = audioFiles.toList()
        return nextFile
    }

    override fun clear() {
        clearCalls++
    }
}

internal class FakeLabSongSource(
    initialSongs: List<LabSongSummary> = listOf(
        LabSongSummary(id = "song-1", title = "Test Song")
    )
) : LabSongSource {
    val songsFlow = MutableStateFlow(initialSongs)
    var chart: Chart? = null

    override val songs: Flow<List<LabSongSummary>>
        get() = songsFlow

    override suspend fun chartFor(songId: String): Chart? = chart
}

internal fun labDetectionEvent(
    decision: Decision = Decision.CORRECT,
    expectedMidis: List<Int> = listOf(60),
    detectedMidis: List<Int> = listOf(60),
    missingMidis: List<Int> = emptyList(),
    extraMidis: List<Int> = emptyList(),
    decisionTimeMs: Double = 1_000.0,
    latencyMs: Double = 40.0,
    expectedScoreDb: Double = 18.0,
    bestScoreDb: Double = 18.0,
    onsetFlux: Double = 1.5,
    scores: List<NoteScore> = expectedMidis.map { midi ->
        NoteScore(
            midi = midi,
            harmonicDb = expectedScoreDb,
            coverage = 0.9,
            explained = 0.8,
            rank = 10.0
        )
    }
): DetectionEvent = DetectionEvent(
    decision = decision,
    expectedMidi = expectedMidis.first(),
    detectedMidi = detectedMidis.firstOrNull(),
    scores = scores,
    onsetTimeMs = decisionTimeMs - latencyMs,
    decisionTimeMs = decisionTimeMs,
    latencyMs = latencyMs,
    features = FrameFeatures(
        frameSize = 2048,
        rmsDb = -18.0,
        noiseFloorDb = -90.0,
        onsetFlux = onsetFlux,
        expectedScoreDb = expectedScoreDb,
        bestScoreDb = bestScoreDb,
        expectedCoverage = 0.9,
        bestCoverage = 0.9,
        expectedExplained = 0.8,
        bestExplained = 0.8,
        expectedRank = 10.0,
        bestRank = 10.0,
        tuningCents = 0.0,
        inharmonicityB = 5e-4,
        expectedMidis = expectedMidis
    ),
    expectedMidis = expectedMidis,
    detectedMidis = detectedMidis,
    missingMidis = missingMidis,
    extraMidis = extraMidis
)
internal fun labEventRecord(
    expectedMidis: List<Int> = listOf(60),
    detectedMidis: List<Int> = listOf(60),
    decision: String = "correct",
    missingMidis: List<Int> = emptyList(),
    extraMidis: List<Int> = emptyList()
): LabEventRecord = LabEventRecord(
    tMs = 1_234,
    expectedMidis = expectedMidis,
    detectedMidis = detectedMidis,
    decision = decision,
    expectedScoreDb = 18.0,
    bestScoreDb = 18.0,
    onset = true,
    latencyMs = 42.0,
    missingMidis = missingMidis,
    extraMidis = extraMidis
)
