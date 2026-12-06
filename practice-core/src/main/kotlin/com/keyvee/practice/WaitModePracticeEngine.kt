package com.keyvee.practice

import com.keyvee.chart.Chart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Wait-mode practice state machine.
 *
 * State changes are serialized with [lock]. Timed transitions run on [scope], so
 * replacing a phase cancels the old timer and increments a generation token
 * that prevents a stale callback from changing a newer phase.
 */
class WaitModePracticeEngine(
    val chart: Chart,
    config: PracticeConfig = PracticeConfig(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) : PracticeEngine {

    private var fallDurationMs = config.fallDurationMs.coerceAtLeast(0L)
    private val advanceDelayMs = config.advanceDelayMs.coerceAtLeast(0L)

    private val lock = Any()
    private val mutableState = MutableStateFlow(initialSnapshot())
    override val state: StateFlow<PracticeSnapshot> = mutableState.asStateFlow()

    private var transitionJob: Job? = null
    private var transitionGeneration = 0L

    private var advancePending = false
    private val progressByStep = mutableMapOf<Int, StepProgress>()

    override fun start() = onScope {
        if (mutableState.value.phase != PracticePhase.IDLE) return@onScope
        beginFalling(stepIndex = 0)
    }

    override fun onDetection(input: DetectionInput) = onScope {
        when (input.decision) {
            NoteDecision.CORRECT -> handleCorrect(input)
            NoteDecision.WRONG -> handleWrong(input)
            NoteDecision.NONE -> Unit
        }
    }

    override fun pause() = onScope {
        val snapshot = mutableState.value
        if (
            snapshot.phase == PracticePhase.IDLE ||
            snapshot.phase == PracticePhase.PAUSED ||
            snapshot.phase == PracticePhase.COMPLETE
        ) {
            return@onScope
        }

        cancelTransition()
        advancePending = false
        mutableState.value = snapshot.copy(phase = PracticePhase.PAUSED)
    }

    override fun resume() = onScope {
        val snapshot = mutableState.value
        if (snapshot.phase != PracticePhase.PAUSED) return@onScope

        cancelTransition()
        advancePending = false
        mutableState.value = snapshot.copy(
            phase = PracticePhase.LISTENING,
            heardMidis = emptyList()
        )
    }

    override fun restart() = onScope {
        cancelTransition()
        progressByStep.clear()
        beginFalling(
            stepIndex = 0,
            firstTryCorrect = 0,
            wrongAttempts = 0,
            toneCorrect = 0,
            toneTotal = 0,
            furthestStepIndex = 0
        )
    }

    override fun skip() = onScope {
        val snapshot = mutableState.value
        if (
            snapshot.phase != PracticePhase.FALLING &&
            snapshot.phase != PracticePhase.LISTENING &&
            snapshot.phase != PracticePhase.WRONG &&
            snapshot.phase != PracticePhase.PAUSED
        ) {
            return@onScope
        }

        cancelTransition()
        advancePending = false
        if (snapshot.stepIndex >= chart.notes.lastIndex) {
            mutableState.value = snapshot.copy(
                phase = PracticePhase.COMPLETE,
                heardMidis = emptyList(),
                missingMidis = emptyList(),
                extraMidis = emptyList(),
                furthestStepIndex = maxOf(
                    snapshot.furthestStepIndex,
                    chart.notes.lastIndex
                ),
                completed = true
            )
        } else {
            beginFalling(stepIndex = snapshot.stepIndex + 1)
        }
    }

    override fun seekTo(stepIndex: Int) = onScope {
        val snapshot = mutableState.value
        val target = stepIndex.coerceIn(0, chart.notes.lastIndex)
        cancelTransition()
        advancePending = false

        mutableState.value = PracticeSnapshot(
            phase = PracticePhase.LISTENING,
            stepIndex = target,
            totalSteps = chart.notes.size,
            expectedMidis = expectedMidisFor(target),
            firstTryCorrect = snapshot.firstTryCorrect,
            wrongAttempts = snapshot.wrongAttempts,
            toneCorrect = snapshot.toneCorrect,
            toneTotal = snapshot.toneTotal,
            furthestStepIndex = maxOf(snapshot.furthestStepIndex, target)
        )
    }

    override fun updateFallDuration(fallDurationMs: Long) = onScope {
        val duration = fallDurationMs.coerceAtLeast(0L)
        if (this.fallDurationMs == duration) return@onScope

        this.fallDurationMs = duration
        val snapshot = mutableState.value
        if (snapshot.phase == PracticePhase.FALLING) {
            scheduleTransition(duration) {
                val current = mutableState.value
                if (
                    current.phase == PracticePhase.FALLING &&
                    current.stepIndex == snapshot.stepIndex
                ) {
                    mutableState.value = current.copy(phase = PracticePhase.LISTENING)
                }
            }
        }
    }

    private fun handleCorrect(input: DetectionInput) {
        val snapshot = mutableState.value
        if (
            snapshot.phase != PracticePhase.LISTENING &&
            snapshot.phase != PracticePhase.WRONG
        ) {
            return
        }
        if (advancePending) return

        val progress = progressFor(snapshot.stepIndex)
        var updated = countToneTotalOnce(snapshot, progress)
        val expected = normalizedMidis(snapshot.expectedMidis)
        val detected = normalizedMidis(input.detectedMidis)
        val extras = detected.filterNot { it in expected.toSet() }
        if (!progress.firstTryAwarded && !progress.hadWrong) {
            updated = updated.copy(firstTryCorrect = updated.firstTryCorrect + 1)
            progress.firstTryAwarded = true
        }
        val remainingTones = expected.filterNot { it in progress.recognizedTones }
        progress.recognizedTones.addAll(expected)
        if (remainingTones.isNotEmpty()) {
            updated = updated.copy(
                toneCorrect = updated.toneCorrect + remainingTones.size
            )
        }
        advancePending = true
        mutableState.value = updated.copy(
            phase = PracticePhase.LISTENING,
            heardMidis = emptyList(),
            missingMidis = emptyList(),
            extraMidis = extras
        )
        scheduleTransition(advanceDelayMs, ::finishAdvance)
    }

    private fun handleWrong(input: DetectionInput) {
        val snapshot = mutableState.value
        if (
            snapshot.phase != PracticePhase.LISTENING &&
            snapshot.phase != PracticePhase.WRONG
        ) {
            return
        }
        if (advancePending) return

        val progress = progressFor(snapshot.stepIndex)
        val expected = normalizedMidis(snapshot.expectedMidis)
        val detected = normalizedMidis(input.detectedMidis)
        val newlyRecognized = detected
            .filter { it in expected.toSet() && it !in progress.recognizedTones }
        progress.recognizedTones.addAll(newlyRecognized)

        var updated = countToneTotalOnce(snapshot, progress)
        updated = updated.copy(
            toneCorrect = updated.toneCorrect + newlyRecognized.size
        )

        progress.hadWrong = true
        mutableState.value = updated.copy(
            phase = PracticePhase.WRONG,
            heardMidis = detected,
            missingMidis = expected.filterNot { it in detected.toSet() },
            extraMidis = detected.filterNot { it in expected.toSet() },
            wrongAttempts = updated.wrongAttempts + 1
        )
        scheduleTransition(WRONG_HINT_DURATION_MS) {
            val current = mutableState.value
            if (
                current.phase == PracticePhase.WRONG &&
                current.stepIndex == snapshot.stepIndex &&
                !advancePending
            ) {
                mutableState.value = current.copy(phase = PracticePhase.LISTENING)
            }
        }
    }

    private fun finishAdvance() {
        if (!advancePending) return

        advancePending = false
        val snapshot = mutableState.value
        if (snapshot.stepIndex >= chart.notes.lastIndex) {
            mutableState.value = snapshot.copy(
                phase = PracticePhase.COMPLETE,
                heardMidis = emptyList(),
                missingMidis = emptyList(),
                extraMidis = emptyList(),
                furthestStepIndex = maxOf(
                    snapshot.furthestStepIndex,
                    chart.notes.lastIndex
                ),
                completed = true
            )
        } else {
            beginFalling(stepIndex = snapshot.stepIndex + 1)
        }
    }

    private fun beginFalling(
        stepIndex: Int,
        firstTryCorrect: Int = mutableState.value.firstTryCorrect,
        wrongAttempts: Int = mutableState.value.wrongAttempts,
        toneCorrect: Int = mutableState.value.toneCorrect,
        toneTotal: Int = mutableState.value.toneTotal,
        furthestStepIndex: Int = maxOf(
            mutableState.value.furthestStepIndex,
            stepIndex
        )
    ) {
        advancePending = false

        mutableState.value = PracticeSnapshot(
            phase = PracticePhase.FALLING,
            stepIndex = stepIndex,
            totalSteps = chart.notes.size,
            expectedMidis = expectedMidisFor(stepIndex),
            firstTryCorrect = firstTryCorrect,
            wrongAttempts = wrongAttempts,
            toneCorrect = toneCorrect,
            toneTotal = toneTotal,
            furthestStepIndex = furthestStepIndex
        )

        scheduleTransition(fallDurationMs) {
            val current = mutableState.value
            if (
                current.phase == PracticePhase.FALLING &&
                current.stepIndex == stepIndex
            ) {
                mutableState.value = current.copy(phase = PracticePhase.LISTENING)
            }
        }
    }

    private fun scheduleTransition(delayMs: Long, action: () -> Unit) {
        transitionJob?.cancel()
        val generation = ++transitionGeneration
        transitionJob = scope.launch {
            delay(delayMs)
            synchronized(lock) {
                if (generation != transitionGeneration) return@synchronized
                transitionJob = null
                action()
            }
        }
    }

    private fun cancelTransition() {
        ++transitionGeneration
        transitionJob?.cancel()
        transitionJob = null
    }

    private fun expectedMidisFor(stepIndex: Int): List<Int> {
        val note = chart.notes[stepIndex]
        return normalizedMidis(note.expectedMidis.ifEmpty { listOf(note.midi) })
    }

    private fun countToneTotalOnce(
        snapshot: PracticeSnapshot,
        progress: StepProgress
    ): PracticeSnapshot {
        if (progress.toneTotalCounted) return snapshot

        progress.toneTotalCounted = true
        val toneCount = normalizedMidis(snapshot.expectedMidis).size
        return snapshot.copy(toneTotal = snapshot.toneTotal + toneCount)
    }

    private fun progressFor(stepIndex: Int): StepProgress =
        progressByStep.getOrPut(stepIndex) { StepProgress() }

    private fun normalizedMidis(midis: List<Int>): List<Int> =
        midis.distinct().sorted()

    private fun initialSnapshot(): PracticeSnapshot = PracticeSnapshot(
        phase = PracticePhase.IDLE,
        stepIndex = 0,
        totalSteps = chart.notes.size,
        expectedMidis = expectedMidisFor(0)
    )

    private fun onScope(block: () -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            synchronized(lock) {
                block()
            }
        }
    }

    private class StepProgress {
        var firstTryAwarded: Boolean = false
        var hadWrong: Boolean = false
        var toneTotalCounted: Boolean = false
        val recognizedTones: MutableSet<Int> = mutableSetOf()
    }

    private companion object {
        const val WRONG_HINT_DURATION_MS = 1_500L
    }
}
