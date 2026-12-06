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
                midi = midis.first(),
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
