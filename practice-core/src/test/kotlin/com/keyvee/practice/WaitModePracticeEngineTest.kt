package com.keyvee.practice

import com.keyvee.chart.Chart
import com.keyvee.chart.ChartNote
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WaitModePracticeEngineTest {

    @Test
    fun `start transitions from idle through falling to listening`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64)),
            scope = this
        )

        assertEquals(PracticePhase.IDLE, engine.state.value.phase)
        assertEquals(0, engine.state.value.stepIndex)
        assertEquals(2, engine.state.value.totalSteps)
        assertEquals(listOf(60), engine.state.value.expectedMidis)

        engine.start()
        engine.start()

        assertEquals(PracticePhase.FALLING, engine.state.value.phase)
        assertEquals(0, engine.state.value.stepIndex)
        assertEquals(listOf(60), engine.state.value.expectedMidis)

        advancePast(FALL_DURATION_MS - 1)
        assertEquals(PracticePhase.FALLING, engine.state.value.phase)

        advancePast(1)
        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)
        assertEquals(0, engine.state.value.stepIndex)
    }

    @Test
    fun `correct advances only after the configured delay`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60))

        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)
        assertEquals(0, engine.state.value.stepIndex)
        assertEquals(1, engine.state.value.firstTryCorrect)

        advancePast(ADVANCE_DELAY_MS - 1)
        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)
        assertEquals(0, engine.state.value.stepIndex)

        advancePast(1)
        assertEquals(PracticePhase.FALLING, engine.state.value.phase)
        assertEquals(1, engine.state.value.stepIndex)
        assertEquals(listOf(64), engine.state.value.expectedMidis)

        advancePast(FALL_DURATION_MS)
        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)
        assertEquals(1, engine.state.value.stepIndex)
    }

    @Test
    fun `wrong keeps the step and exposes the heard notes`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.WRONG, 62))

        assertEquals(PracticePhase.WRONG, engine.state.value.phase)
        assertEquals(0, engine.state.value.stepIndex)
        assertEquals(listOf(60), engine.state.value.expectedMidis)
        assertEquals(listOf(62), engine.state.value.heardMidis)
        assertEquals(1, engine.state.value.wrongAttempts)
        assertEquals(0, engine.state.value.firstTryCorrect)

        engine.onDetection(detection(engine, NoteDecision.WRONG, 63))
        assertEquals(2, engine.state.value.wrongAttempts)
        assertEquals(listOf(63), engine.state.value.heardMidis)
        assertEquals(0, engine.state.value.stepIndex)

        advancePast(WRONG_HINT_DURATION_MS - 1)
        assertEquals(PracticePhase.WRONG, engine.state.value.phase)

        advancePast(1)
        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)
        assertEquals(0, engine.state.value.stepIndex)
        assertEquals(2, engine.state.value.wrongAttempts)
    }

    @Test
    fun `none keeps the same step and counters`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64)),
            scope = this
        )
        startListening(engine)
        val before = engine.state.value

        engine.onDetection(detection(engine, NoteDecision.NONE))

        assertEquals(before, engine.state.value)
        assertEquals(0, engine.state.value.stepIndex)
        assertEquals(0, engine.state.value.firstTryCorrect)
        assertEquals(0, engine.state.value.wrongAttempts)
    }

    @Test
    fun `first try credit is withheld after a wrong attempt`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64), listOf(67)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.WRONG, 61))
        advancePast(WRONG_HINT_DURATION_MS)
        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60))
        advancePast(ADVANCE_DELAY_MS)

        assertEquals(1, engine.state.value.stepIndex)
        assertEquals(0, engine.state.value.firstTryCorrect)
        assertEquals(1, engine.state.value.wrongAttempts)

        advancePast(FALL_DURATION_MS)
        engine.onDetection(detection(engine, NoteDecision.CORRECT, 64))
        advancePast(ADVANCE_DELAY_MS)

        assertEquals(2, engine.state.value.stepIndex)
        assertEquals(1, engine.state.value.firstTryCorrect)
        assertEquals(1, engine.state.value.wrongAttempts)

        advancePast(FALL_DURATION_MS)
    }

    @Test
    fun `repeated same-note steps require a new detection`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(60)),
            scope = this
        )
        startListening(engine)

        val firstAttack = detection(engine, NoteDecision.CORRECT, 60)
        engine.onDetection(firstAttack)
        engine.onDetection(firstAttack)
        advancePast(ADVANCE_DELAY_MS)

        assertEquals(PracticePhase.FALLING, engine.state.value.phase)
        assertEquals(1, engine.state.value.stepIndex)
        assertEquals(1, engine.state.value.firstTryCorrect)
        assertFalse(engine.state.value.completed)

        advancePast(FALL_DURATION_MS)
        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)
        assertEquals(1, engine.state.value.stepIndex)

        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60))
        advancePast(ADVANCE_DELAY_MS)

        assertEquals(PracticePhase.COMPLETE, engine.state.value.phase)
        assertTrue(engine.state.value.completed)
        assertEquals(2, engine.state.value.firstTryCorrect)
    }

    @Test
    fun `pause freezes progression and resume re-arms listening`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64)),
            scope = this
        )
        engine.start()
        advancePast(200)

        engine.pause()
        assertEquals(PracticePhase.PAUSED, engine.state.value.phase)
        assertEquals(0, engine.state.value.stepIndex)

        advanceUntilIdle()
        assertEquals(PracticePhase.PAUSED, engine.state.value.phase)
        assertEquals(0, engine.state.value.stepIndex)

        engine.resume()
        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)
        assertEquals(0, engine.state.value.stepIndex)
        assertEquals(listOf(60), engine.state.value.expectedMidis)
    }

    @Test
    fun `restart resets the step and counters`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64), listOf(67)),
            scope = this
        )
        startListening(engine)
        engine.onDetection(detection(engine, NoteDecision.WRONG, 61))
        advancePast(WRONG_HINT_DURATION_MS)
        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60))
        advancePast(ADVANCE_DELAY_MS)
        assertEquals(1, engine.state.value.stepIndex)

        engine.restart()

        assertEquals(PracticePhase.FALLING, engine.state.value.phase)
        assertEquals(0, engine.state.value.stepIndex)
        assertEquals(listOf(60), engine.state.value.expectedMidis)
        assertEquals(emptyList(), engine.state.value.heardMidis)
        assertEquals(0, engine.state.value.firstTryCorrect)
        assertEquals(0, engine.state.value.wrongAttempts)
        assertFalse(engine.state.value.completed)

        advancePast(FALL_DURATION_MS)
        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)
        assertEquals(0, engine.state.value.stepIndex)
    }

    @Test
    fun `skip works from falling listening and wrong without first-try credit`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64), listOf(67)),
            scope = this
        )

        engine.start()
        assertEquals(PracticePhase.FALLING, engine.state.value.phase)
        engine.skip()
        assertEquals(PracticePhase.FALLING, engine.state.value.phase)
        assertEquals(1, engine.state.value.stepIndex)

        advancePast(FALL_DURATION_MS)
        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)
        engine.skip()
        assertEquals(PracticePhase.FALLING, engine.state.value.phase)
        assertEquals(2, engine.state.value.stepIndex)

        advancePast(FALL_DURATION_MS)
        engine.onDetection(detection(engine, NoteDecision.WRONG, 65))
        assertEquals(PracticePhase.WRONG, engine.state.value.phase)
        engine.skip()

        assertEquals(PracticePhase.COMPLETE, engine.state.value.phase)
        assertTrue(engine.state.value.completed)
        assertEquals(2, engine.state.value.stepIndex)
        assertEquals(0, engine.state.value.firstTryCorrect)
        assertEquals(1, engine.state.value.wrongAttempts)
    }

    @Test
    fun `completion after the last step retains counters`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.WRONG, 62))
        advancePast(WRONG_HINT_DURATION_MS)
        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60))
        advancePast(ADVANCE_DELAY_MS)

        advancePast(FALL_DURATION_MS)
        engine.onDetection(detection(engine, NoteDecision.CORRECT, 64))
        advancePast(ADVANCE_DELAY_MS - 1)

        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)
        assertFalse(engine.state.value.completed)

        advancePast(1)

        assertEquals(PracticePhase.COMPLETE, engine.state.value.phase)
        assertTrue(engine.state.value.completed)
        assertEquals(1, engine.state.value.stepIndex)
        assertEquals(2, engine.state.value.totalSteps)
        assertEquals(listOf(64), engine.state.value.expectedMidis)
        assertEquals(1, engine.state.value.firstTryCorrect)
        assertEquals(1, engine.state.value.wrongAttempts)
    }

    @Test
    fun `seek cancels a pending advance and does not double-count the revisited step`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64), listOf(67)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60))
        assertEquals(1, engine.state.value.firstTryCorrect)

        engine.seekTo(0)
        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)
        assertEquals(0, engine.state.value.stepIndex)
        assertEquals(1, engine.state.value.firstTryCorrect)
        assertEquals(1, engine.state.value.toneCorrect)

        advancePast(ADVANCE_DELAY_MS + 1)
        assertEquals(0, engine.state.value.stepIndex)

        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60))
        assertEquals(1, engine.state.value.firstTryCorrect)
        assertEquals(1, engine.state.value.toneCorrect)
    }

    @Test
    fun `seek from completion resumes the selected step without resetting attempts`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64), listOf(67)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60))
        advancePast(ADVANCE_DELAY_MS)
        advancePast(FALL_DURATION_MS)
        engine.onDetection(detection(engine, NoteDecision.CORRECT, 64))
        advancePast(ADVANCE_DELAY_MS)
        advancePast(FALL_DURATION_MS)
        engine.onDetection(detection(engine, NoteDecision.CORRECT, 67))
        advancePast(ADVANCE_DELAY_MS)
        assertTrue(engine.state.value.completed)
        assertEquals(3, engine.state.value.firstTryCorrect)

        engine.seekTo(1)

        val state = engine.state.value
        assertEquals(PracticePhase.LISTENING, state.phase)
        assertEquals(1, state.stepIndex)
        assertEquals(listOf(64), state.expectedMidis)
        assertEquals(3, state.firstTryCorrect)
        assertEquals(3, state.toneCorrect)
        assertEquals(3, state.toneTotal)
        assertEquals(2, state.furthestStepIndex)
        assertFalse(state.completed)
    }

    @Test
    fun `revisiting a completed chart does not double-count first-try or tones`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60))
        advancePast(ADVANCE_DELAY_MS)
        advancePast(FALL_DURATION_MS)
        engine.onDetection(detection(engine, NoteDecision.CORRECT, 64))
        advancePast(ADVANCE_DELAY_MS)
        assertEquals(2, engine.state.value.firstTryCorrect)
        assertEquals(2, engine.state.value.toneCorrect)
        assertEquals(2, engine.state.value.toneTotal)

        engine.seekTo(0)
        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60))

        assertEquals(2, engine.state.value.firstTryCorrect)
        assertEquals(2, engine.state.value.toneCorrect)
        assertEquals(2, engine.state.value.toneTotal)
        advancePast(ADVANCE_DELAY_MS)
        assertEquals(1, engine.state.value.stepIndex)
    }

    @Test
    fun `seek clamps to chart bounds and keeps furthest progress`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64), listOf(67)),
            scope = this
        )
        startListening(engine)

        engine.seekTo(-10)
        assertEquals(0, engine.state.value.stepIndex)

        engine.seekTo(999)
        assertEquals(2, engine.state.value.stepIndex)
        assertEquals(listOf(67), engine.state.value.expectedMidis)
        assertEquals(2, engine.state.value.furthestStepIndex)
        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)

        engine.seekTo(0)
        assertEquals(0, engine.state.value.stepIndex)
        assertEquals(2, engine.state.value.furthestStepIndex)
    }

    @Test
    fun `multi-note expected sets are preserved between steps`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(
                listOf(60, 64, 67),
                listOf(62, 65)
            ),
            scope = this
        )

        assertEquals(listOf(60, 64, 67), engine.state.value.expectedMidis)
        startListening(engine)
        assertEquals(listOf(60, 64, 67), engine.state.value.expectedMidis)

        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60, 64, 67))
        advancePast(ADVANCE_DELAY_MS)

        assertEquals(1, engine.state.value.stepIndex)
        assertEquals(listOf(62, 65), engine.state.value.expectedMidis)

        advancePast(FALL_DURATION_MS)
        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)
        assertEquals(listOf(62, 65), engine.state.value.expectedMidis)
    }

    @Test
    fun `monophonic steps keep one tone per evaluated step`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60))

        assertEquals(1, engine.state.value.toneCorrect)
        assertEquals(1, engine.state.value.toneTotal)
        advancePast(ADVANCE_DELAY_MS)
        advancePast(FALL_DURATION_MS)

        engine.onDetection(detection(engine, NoteDecision.CORRECT, 64))
        advancePast(ADVANCE_DELAY_MS)

        assertEquals(PracticePhase.COMPLETE, engine.state.value.phase)
        assertEquals(2, engine.state.value.firstTryCorrect)
        assertEquals(2, engine.state.value.toneCorrect)
        assertEquals(2, engine.state.value.toneTotal)
    }

    @Test
    fun `full triad on the first try records every tone`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60, 64, 67)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.CORRECT, 67, 60, 64))

        val state = engine.state.value
        assertEquals(1, state.firstTryCorrect)
        assertEquals(3, state.toneCorrect)
        assertEquals(3, state.toneTotal)
        assertEquals(emptyList(), state.missingMidis)
        assertEquals(emptyList(), state.extraMidis)
    }

    @Test
    fun `partial chord reports missing and extra notes and counts only recognized tones`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60, 64, 67)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.WRONG, 72, 64))

        val state = engine.state.value
        assertEquals(PracticePhase.WRONG, state.phase)
        assertEquals(0, state.firstTryCorrect)
        assertEquals(1, state.wrongAttempts)
        assertEquals(1, state.toneCorrect)
        assertEquals(3, state.toneTotal)
        assertEquals(listOf(64, 72), state.heardMidis)
        assertEquals(listOf(60, 67), state.missingMidis)
        assertEquals(listOf(72), state.extraMidis)
    }

    @Test
    fun `repeated partial attempts accumulate recognized tones without double counting`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60, 64, 67)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.WRONG, 60, 64))
        assertEquals(2, engine.state.value.toneCorrect)
        assertEquals(3, engine.state.value.toneTotal)

        engine.onDetection(detection(engine, NoteDecision.WRONG, 64, 72, 60))
        assertEquals(2, engine.state.value.toneCorrect)
        assertEquals(3, engine.state.value.toneTotal)
        assertEquals(listOf(67), engine.state.value.missingMidis)

        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60, 64, 67))

        assertEquals(3, engine.state.value.toneCorrect)
        assertEquals(3, engine.state.value.toneTotal)
        assertEquals(0, engine.state.value.firstTryCorrect)
        assertEquals(2, engine.state.value.wrongAttempts)
    }

    @Test
    fun `extras do not reject a correct chord and are reported`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60, 64, 67)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60, 64, 67, 72, 72))

        val state = engine.state.value
        assertEquals(PracticePhase.LISTENING, state.phase)
        assertEquals(1, state.firstTryCorrect)
        assertEquals(3, state.toneCorrect)
        assertEquals(3, state.toneTotal)
        assertEquals(emptyList(), state.missingMidis)
        assertEquals(listOf(72), state.extraMidis)

        advancePast(ADVANCE_DELAY_MS)
        assertEquals(PracticePhase.COMPLETE, engine.state.value.phase)
    }

    @Test
    fun `none does not evaluate a chord`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60, 64, 67)),
            scope = this
        )
        startListening(engine)
        val before = engine.state.value

        engine.onDetection(detection(engine, NoteDecision.NONE))

        assertEquals(before, engine.state.value)
        assertEquals(0, engine.state.value.toneCorrect)
        assertEquals(0, engine.state.value.toneTotal)
    }

    @Test
    fun `skip does not count an unevaluated step`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60, 64, 67), listOf(62)),
            scope = this
        )
        engine.start()

        engine.skip()
        assertEquals(1, engine.state.value.stepIndex)
        assertEquals(0, engine.state.value.toneCorrect)
        assertEquals(0, engine.state.value.toneTotal)

        engine.skip()
        assertEquals(PracticePhase.COMPLETE, engine.state.value.phase)
        assertEquals(0, engine.state.value.toneCorrect)
        assertEquals(0, engine.state.value.toneTotal)
    }

    @Test
    fun `skip retains tones recognized before the skip`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60, 64, 67), listOf(62)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.WRONG, 60))
        engine.skip()

        assertEquals(1, engine.state.value.stepIndex)
        assertEquals(1, engine.state.value.toneCorrect)
        assertEquals(3, engine.state.value.toneTotal)
        assertEquals(emptyList(), engine.state.value.missingMidis)
        assertEquals(emptyList(), engine.state.value.extraMidis)
    }

    @Test
    fun `restart resets tone accounting and chord feedback`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60, 64, 67), listOf(62)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.WRONG, 60, 72))
        assertEquals(1, engine.state.value.toneCorrect)
        assertEquals(3, engine.state.value.toneTotal)
        assertEquals(listOf(64, 67), engine.state.value.missingMidis)
        assertEquals(listOf(72), engine.state.value.extraMidis)

        engine.restart()

        val state = engine.state.value
        assertEquals(PracticePhase.FALLING, state.phase)
        assertEquals(0, state.stepIndex)
        assertEquals(0, state.toneCorrect)
        assertEquals(0, state.toneTotal)
        assertEquals(emptyList(), state.missingMidis)
        assertEquals(emptyList(), state.extraMidis)
        assertEquals(listOf(60, 64, 67), state.expectedMidis)
    }

    @Test
    fun `repeated expected chords count on every step`() = runTest {
        val chord = listOf(60, 64, 67)
        val engine = WaitModePracticeEngine(
            chart = chartOf(chord, chord),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60, 64, 67))
        advancePast(ADVANCE_DELAY_MS)
        assertEquals(3, engine.state.value.toneCorrect)
        assertEquals(3, engine.state.value.toneTotal)

        advancePast(FALL_DURATION_MS)
        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60, 64, 67))
        advancePast(ADVANCE_DELAY_MS)

        assertEquals(PracticePhase.COMPLETE, engine.state.value.phase)
        assertEquals(2, engine.state.value.firstTryCorrect)
        assertEquals(6, engine.state.value.toneCorrect)
        assertEquals(6, engine.state.value.toneTotal)
    }

    @Test
    fun `pause and resume preserve chord metrics and expected set`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60, 64, 67), listOf(62)),
            scope = this
        )
        startListening(engine)

        engine.onDetection(detection(engine, NoteDecision.WRONG, 60, 64))
        engine.pause()

        assertEquals(PracticePhase.PAUSED, engine.state.value.phase)
        assertEquals(listOf(60, 64, 67), engine.state.value.expectedMidis)
        assertEquals(2, engine.state.value.toneCorrect)
        assertEquals(3, engine.state.value.toneTotal)

        engine.resume()

        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)
        assertEquals(listOf(60, 64, 67), engine.state.value.expectedMidis)
        assertEquals(2, engine.state.value.toneCorrect)
        assertEquals(3, engine.state.value.toneTotal)
    }

    @Test
    fun `updating fall duration while falling restarts the current fall timer`() = runTest {
        val engine = WaitModePracticeEngine(
            chart = chartOf(listOf(60), listOf(64)),
            scope = this
        )
        engine.start()
        advancePast(200)
        assertEquals(PracticePhase.FALLING, engine.state.value.phase)

        engine.updateFallDuration(100)

        advancePast(99)
        assertEquals(PracticePhase.FALLING, engine.state.value.phase)
        advancePast(1)
        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)

        engine.onDetection(detection(engine, NoteDecision.CORRECT, 60))
        advancePast(ADVANCE_DELAY_MS)
        assertEquals(1, engine.state.value.stepIndex)
        assertEquals(PracticePhase.FALLING, engine.state.value.phase)

        advancePast(99)
        assertEquals(PracticePhase.FALLING, engine.state.value.phase)
        advancePast(1)
        assertEquals(PracticePhase.LISTENING, engine.state.value.phase)
    }

    private fun TestScope.startListening(engine: WaitModePracticeEngine) {
        engine.start()
        advanceTimeBy(FALL_DURATION_MS)
        runCurrent()
    }

    private fun TestScope.advancePast(durationMs: Long) {
        advanceTimeBy(durationMs)
        runCurrent()
    }

    private fun detection(
        engine: WaitModePracticeEngine,
        decision: NoteDecision,
        vararg detectedMidis: Int
    ): DetectionInput = DetectionInput(
        expectedMidis = engine.state.value.expectedMidis,
        detectedMidis = detectedMidis.toList(),
        decision = decision
    )

    private fun chartOf(vararg expectedMidis: List<Int>): Chart = Chart(
        songId = "test-song",
        title = "Test Song",
        sourceFile = "test.mid",
        trackIndex = 0,
        trackName = "Melody",
        notes = expectedMidis.mapIndexed { index, midis ->
            ChartNote(
                index = index,
                midi = midis.max(),
                expectedMidis = midis,
                startMs = index * 500L,
                durationMs = 400L,
                velocity = 90
            )
        }
    )

    private companion object {
        const val FALL_DURATION_MS = 450L
        const val ADVANCE_DELAY_MS = 150L
        const val WRONG_HINT_DURATION_MS = 1_500L
    }
}
