package com.keyvee.pianocoach.audio

import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectionEvent
import com.keyvee.pianocoach.data.AppSettings
import com.keyvee.practice.DetectionInput
import com.keyvee.practice.NoteDecision
import com.keyvee.practice.PracticeEngine
import com.keyvee.practice.PracticePhase
import com.keyvee.practice.PracticeSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Settings-aware detector factory used when the host does not inject one.
 *
 * The provider is evaluated once per new [DetectorSession], so gain and
 * threshold changes take effect on the next capture start without mutating
 * detector defaults.
 */
internal fun practiceDetectorSessionFactory(
    settingsProvider: () -> AppSettings
): DetectorSessionFactory = DefaultDetectorSessionFactory(
    settingsProvider = {
        val settings = settingsProvider()
        DetectorSessionSettings.of(
            inputGain = settings.inputGain,
            noteThresholdDb = settings.noteThresholdDb
        )
    }
)

/**
 * Bridges one microphone capture and one detector session to a practice engine.
 *
 * Audio block callbacks arrive on the capture thread. Detector state is
 * synchronized with the engine's current snapshot before every block and on
 * every state emission. Events are only forwarded while the engine is waiting
 * for a note, and a correct decision is forwarded at most once per step.
 *
 * A coordinator can be stopped and started again (for pause/resume) while
 * reusing the same [AudioCapture]; [close] releases it permanently.
 */
internal class PracticeAudioCoordinator(
    private val engine: PracticeEngine,
    private val capture: AudioCapture,
    private val detectorSessionFactory: DetectorSessionFactory,
    private val scope: CoroutineScope,
    private val onError: (AudioCaptureError) -> Unit = {}
) {
    private val lock = Any()
    private val mutableRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = mutableRunning.asStateFlow()

    private var detector: DetectorSession? = null
    private var running = false
    private var closed = false
    private var observerJob: Job? = null

    private var lastStepIndex: Int? = null
    private var lastExpected: List<Int>? = null
    private var lastArmed: Boolean? = null
    private var lastPhase: PracticePhase? = null
    private var attemptGeneration = 0L
    private var correctForwardedForStep = false
    private var suppressUntilStepChange = false
    private var errorReported = false

    init {
        observerJob = scope.launch {
            engine.state.collect { snapshot ->
                synchronized(lock) {
                    if (!running) return@synchronized
                    applySnapshotLocked(snapshot)
                }
            }
        }
    }

    /**
     * Starts the capture, reusing the capture object. A fresh detector session
     * is created so current gain/threshold settings and the actual sample rate
     * are applied.
     */
    fun start() {
        var startFailure: AudioCaptureError? = null
        synchronized(lock) {
            if (closed || running) return

            val sampleRate = capture.format.sampleRate
            if (sampleRate > 0) {
                try {
                    detector = detectorSessionFactory.create(sampleRate)
                } catch (failure: Throwable) {
                    detector = null
                    startFailure = AudioCaptureError.InitializationFailed(
                        "Unable to configure the note detector: " +
                            (failure.message ?: failure.javaClass.simpleName)
                    )
                    return@synchronized
                }
            } else {
                // An unavailable capture reports the specific permission or
                // initialization error when it is started.
                detector = null
            }

            running = true
            errorReported = false
            lastStepIndex = null
            lastExpected = null
            lastArmed = null
            lastPhase = null
            attemptGeneration++
            correctForwardedForStep = false
            suppressUntilStepChange = false
            mutableRunning.value = true
        }

        startFailure?.let { failure ->
            onError(failure)
            return
        }
        if (!isRunning.value) return

        capture.setOnBlock(::onAudioBlock)
        capture.setOnError(::onCaptureError)
        synchronized(lock) {
            if (running) applySnapshotLocked(engine.state.value)
        }

        try {
            capture.start()
        } catch (failure: Throwable) {
            onCaptureError(
                AudioCaptureError.InitializationFailed(
                    failure.message ?: failure.javaClass.simpleName
                )
            )
            return
        }

        if (capture.format.sampleRate <= 0 && isRunning.value) {
            onCaptureError(
                AudioCaptureError.InitializationFailed(
                    "Audio capture did not report a usable sample rate"
                )
            )
        }
    }

    /**
     * Stops reading while keeping the capture object alive for a later
     * [start]. Safe to call repeatedly.
     */
    fun stop() {
        synchronized(lock) {
            if (!running) return
            running = false
            mutableRunning.value = false
            correctForwardedForStep = false
            suppressUntilStepChange = false
            val session = detector
            detector = null
            lastArmed = null
            try {
                session?.setArmed(false)
            } catch (_: Throwable) {
                // Teardown must not fail because a detector is already gone.
            }
        }

        capture.setOnBlock { }
        capture.setOnError { }
        try {
            capture.stop()
        } catch (_: Throwable) {
            // The capture may already be stopped after a route change.
        }
    }

    /** Stops and permanently releases the capture. */
    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
        }

        stop()
        observerJob?.cancel()
        observerJob = null
        try {
            capture.close()
        } catch (_: Throwable) {
            // Closing is best effort; the process lease is released by AudioRecordCapture.
        }
    }

    private fun onAudioBlock(block: AudioBlock) {
        var processingFailure: Throwable? = null
        synchronized(lock) {
            if (!running) return
            try {
                applySnapshotLocked(engine.state.value)
                val session = detector ?: return
                if (block.sampleRate != session.sampleRate) return

                val snapshot = engine.state.value
                if (snapshot.phase != PracticePhase.LISTENING &&
                    snapshot.phase != PracticePhase.WRONG
                ) {
                    return
                }
                if (lastArmed != true) return
                val blockStepIndex = snapshot.stepIndex
                val blockExpected = snapshot.expectedMidis
                val blockGeneration = attemptGeneration

                val events = session.process(block)
                for (event in events) {
                    if (!running) return
                    val current = engine.state.value
                    applySnapshotLocked(current)

                    // The engine moved on (skip/restart/advance/expected-set
                    // change) while this block was being analyzed, so the event
                    // belongs to the old attempt. The attempt token also catches
                    // expected-set changes reported at the same step index.
                    if (current.stepIndex != blockStepIndex) continue
                    if (attemptGeneration != blockGeneration) continue
                    if (current.expectedMidis.toSet() != blockExpected.toSet()) continue
                    if (current.phase != PracticePhase.LISTENING &&
                        current.phase != PracticePhase.WRONG
                    ) {
                        continue
                    }
                    if (current.expectedMidis.isEmpty()) continue
                    if (event.expectedMidis.isNotEmpty() &&
                        event.expectedMidis.toSet() != current.expectedMidis.toSet()
                    ) {
                        continue
                    }

                    val decision = event.decision.toPracticeDecision()
                    if (decision == NoteDecision.CORRECT) {
                        if (correctForwardedForStep) continue
                        correctForwardedForStep = true
                        suppressUntilStepChange = true
                        detector?.setArmed(false)
                        lastArmed = false
                    }

                    engine.onDetection(
                        DetectionInput(
                            expectedMidis = current.expectedMidis,
                            detectedMidis = event.detectedMidis,
                            missingMidis = event.missingMidis,
                            extraMidis = event.extraMidis,
                            decision = decision
                        )
                    )
                    // A block is roughly 10 ms of audio. Once a step has been
                    // accepted, remaining decisions from the same block cannot
                    // belong to the next step and must not double-advance it.
                    if (decision == NoteDecision.CORRECT) break
                }
            } catch (failure: Throwable) {
                processingFailure = failure
            }
        }

        processingFailure?.let(::reportProcessingFailure)
    }

    private fun applySnapshotLocked(snapshot: PracticeSnapshot) {
        val session = detector ?: return
        val stepChanged = lastStepIndex != snapshot.stepIndex
        // A restart emits FALLING again for the same step. Treat that as a new
        // attempt so a chord solved just before the restart can be detected
        // again instead of leaving the detector permanently disarmed.
        val restarted = !stepChanged &&
            snapshot.phase == PracticePhase.FALLING &&
            lastPhase != null &&
            lastPhase != PracticePhase.FALLING
        if (stepChanged || restarted) {
            lastStepIndex = snapshot.stepIndex
            correctForwardedForStep = false
            suppressUntilStepChange = false
            attemptGeneration++
        }
        lastPhase = snapshot.phase

        val expected = snapshot.expectedMidis
        val expectedChanged = lastExpected?.toSet() != expected.toSet()
        if (stepChanged || expectedChanged) {
            try {
                session.setExpected(expected)
            } catch (_: Throwable) {
                // A malformed expected set must not crash the capture thread.
                return
            }
            lastExpected = expected
            attemptGeneration++
        }

        val armed = !suppressUntilStepChange &&
            (snapshot.phase == PracticePhase.LISTENING ||
                snapshot.phase == PracticePhase.WRONG) &&
            expected.isNotEmpty()
        if (lastArmed != armed) {
            session.setArmed(armed)
            lastArmed = armed
            attemptGeneration++
        }
    }

    private fun onCaptureError(error: AudioCaptureError) {
        val shouldReport = synchronized(lock) {
            if (!running || errorReported) {
                false
            } else {
                running = false
                mutableRunning.value = false
                errorReported = true
                correctForwardedForStep = false
                suppressUntilStepChange = false
                lastArmed = null
                try {
                    detector?.setArmed(false)
                } catch (_: Throwable) {
                    // Report the original capture error.
                }
                true
            }
        }
        if (!shouldReport) return

        try {
            capture.stop()
        } catch (_: Throwable) {
            // The capture has already stopped itself on most error paths.
        }
        onError(error)
    }

    private fun reportProcessingFailure(failure: Throwable) {
        val shouldReport = synchronized(lock) {
            if (!running || errorReported) {
                false
            } else {
                running = false
                mutableRunning.value = false
                errorReported = true
                lastArmed = null
                try {
                    detector?.setArmed(false)
                } catch (_: Throwable) {
                    // Preserve the processing error.
                }
                true
            }
        }
        if (!shouldReport) return

        try {
            capture.stop()
        } catch (_: Throwable) {
            // The read loop will exit after this callback returns.
        }
        onError(
            AudioCaptureError.ReadFailed(
                "Audio processing failed: " +
                    (failure.message ?: failure.javaClass.simpleName)
            )
        )
    }

    private fun Decision.toPracticeDecision(): NoteDecision = when (this) {
        Decision.CORRECT -> NoteDecision.CORRECT
        Decision.WRONG -> NoteDecision.WRONG
        Decision.NONE -> NoteDecision.NONE
    }
}
