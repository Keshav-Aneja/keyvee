package com.keyvee.pianocoach.ui.practice

import com.keyvee.chart.Chart
import com.keyvee.chart.ChartNote
import com.keyvee.pianocoach.data.AppSettings
import com.keyvee.pianocoach.data.PracticeSessionEntity
import com.keyvee.practice.DetectionInput
import com.keyvee.practice.NoteDecision
import com.keyvee.practice.PracticeConfig
import com.keyvee.practice.PracticeEngine
import com.keyvee.practice.PracticePhase
import com.keyvee.practice.PracticeSnapshot
import com.keyvee.practice.WaitModePracticeEngine
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PracticeViewModelTest {
    @Test
    fun `correct advances through every step and completes`() = runTest {
        withTestMain {
            val chart = testChart(60, 62, 64)
            val engine = DemoPracticeEngine(
                chart = chart,
                config = PracticeConfig(fallDurationMs = 5, advanceDelayMs = 5)
            )
            val viewModel = PracticeViewModel(chart, engine)
            settle()

            assertEquals(PracticePhase.LISTENING, viewModel.uiState.value.phase)
            assertEquals("Note 1 / 3", viewModel.uiState.value.progressLabel)

            chart.notes.forEachIndexed { index, note ->
                assertEquals(index, viewModel.uiState.value.snapshot.stepIndex)
                assertEquals(note.expectedMidis, viewModel.uiState.value.expectedMidis)

                viewModel.onCorrect()
                runCurrent()
                advanceTimeBy(20)
                runCurrent()
            }

            val complete = viewModel.uiState.value
            assertTrue(complete.completed)
            assertEquals(PracticePhase.COMPLETE, complete.phase)
            assertEquals("Note 3 / 3", complete.progressLabel)
            assertEquals(100, complete.firstTryAccuracyPercent)
            assertEquals(0, complete.wrongAttempts)
        }
    }

    @Test
    fun `view model drives the real wait mode engine through completion`() = runTest {
        withTestMain {
            val chart = testChart(60, 62, 64)
            val engine = WaitModePracticeEngine(
                chart = chart,
                config = PracticeConfig(fallDurationMs = 5, advanceDelayMs = 5),
                scope = this
            )
            val viewModel = PracticeViewModel(chart, engine)
            settle()

            repeat(chart.notes.size) {
                assertEquals(PracticePhase.LISTENING, viewModel.uiState.value.phase)
                viewModel.onCorrect()
                runCurrent()
                advanceTimeBy(20)
                runCurrent()
            }

            val complete = viewModel.uiState.value
            assertTrue(complete.completed)
            assertEquals(100, complete.firstTryAccuracyPercent)
            assertEquals("Note 3 / 3", complete.progressLabel)
        }
    }

    @Test
    fun `wrong stays on the same step and exposes heard note`() = runTest {
        withTestMain {
            val chart = testChart(60, 62)
            val engine = DemoPracticeEngine(
                chart = chart,
                config = PracticeConfig(fallDurationMs = 5, advanceDelayMs = 5)
            )
            val viewModel = PracticeViewModel(chart, engine)
            settle()

            viewModel.onWrong()
            runCurrent()

            val wrong = viewModel.uiState.value
            assertEquals(0, wrong.snapshot.stepIndex)
            assertEquals(1, wrong.wrongAttempts)
            assertEquals(listOf(61), wrong.snapshot.heardMidis)
            assertEquals(PracticePhase.WRONG, wrong.phase)
            assertNull(wrong.firstTryAccuracyPercent)

            advanceTimeBy(1_501)
            runCurrent()
            assertEquals(PracticePhase.LISTENING, viewModel.uiState.value.phase)
            assertEquals(0, viewModel.uiState.value.snapshot.stepIndex)
        }
    }

    @Test
    fun `pause blocks input until resume`() = runTest {
        withTestMain {
            val chart = testChart(60, 62)
            val engine = DemoPracticeEngine(
                chart = chart,
                config = PracticeConfig(fallDurationMs = 5, advanceDelayMs = 5)
            )
            val viewModel = PracticeViewModel(chart, engine)
            settle()

            viewModel.pause()
            runCurrent()
            assertEquals(PracticePhase.PAUSED, viewModel.uiState.value.phase)

            viewModel.onCorrect()
            runCurrent()
            assertEquals(0, viewModel.uiState.value.snapshot.stepIndex)

            viewModel.resume()
            runCurrent()
            assertEquals(PracticePhase.LISTENING, viewModel.uiState.value.phase)

            viewModel.onCorrect()
            runCurrent()
            advanceTimeBy(20)
            runCurrent()
            assertEquals(1, viewModel.uiState.value.snapshot.stepIndex)
        }
    }

    @Test
    fun `restart resets counters and chart position`() = runTest {
        withTestMain {
            val chart = testChart(60, 62, 64)
            val engine = DemoPracticeEngine(
                chart = chart,
                config = PracticeConfig(fallDurationMs = 5, advanceDelayMs = 5)
            )
            val viewModel = PracticeViewModel(chart, engine)
            settle()

            viewModel.onWrong()
            runCurrent()
            viewModel.skip()
            runCurrent()
            assertEquals(1, viewModel.uiState.value.snapshot.stepIndex)

            viewModel.restart()
            runCurrent()
            val restarted = viewModel.uiState.value
            assertEquals(0, restarted.snapshot.stepIndex)
            assertEquals(0, restarted.wrongAttempts)
            assertEquals(0, restarted.snapshot.firstTryCorrect)
            assertEquals(PracticePhase.FALLING, restarted.phase)
            assertEquals(chart.notes.first().expectedMidis, restarted.expectedMidis)
            advanceTimeBy(20)
            runCurrent()
        }
    }

    @Test
    fun `skip advances without a first try count`() = runTest {
        withTestMain {
            val chart = testChart(60, 62)
            val engine = DemoPracticeEngine(
                chart = chart,
                config = PracticeConfig(fallDurationMs = 5, advanceDelayMs = 5)
            )
            val viewModel = PracticeViewModel(chart, engine)
            settle()
            viewModel.pause()
            runCurrent()

            viewModel.skip()
            runCurrent()
            val skipped = viewModel.uiState.value
            assertEquals(1, skipped.snapshot.stepIndex)
            assertEquals(0, skipped.snapshot.firstTryCorrect)
            assertEquals(PracticePhase.FALLING, skipped.phase)
            assertFalse(skipped.paused)
            advanceTimeBy(20)
            runCurrent()
        }
    }

    @Test
    fun `fake helpers submit the current expected midi and decisions`() = runTest {
        withTestMain {
            val chart = testChart(60, 63)
            val engine = RecordingPracticeEngine(expectedMidi = 60)
            val viewModel = PracticeViewModel(chart, engine)
            runCurrent()

            viewModel.onCorrect()
            viewModel.onWrong()
            viewModel.onNone()

            assertEquals(3, engine.detections.size)
            assertEquals(
                DetectionInput(
                    expectedMidis = listOf(60),
                    detectedMidis = listOf(60),
                    decision = NoteDecision.CORRECT
                ),
                engine.detections[0]
            )
            assertEquals(
                DetectionInput(
                    expectedMidis = listOf(60),
                    detectedMidis = listOf(61),
                    decision = NoteDecision.WRONG
                ),
                engine.detections[1]
            )
            assertEquals(
                DetectionInput(
                    expectedMidis = listOf(60),
                    detectedMidis = emptyList(),
                    decision = NoteDecision.NONE
                ),
                engine.detections[2]
            )
        }
    }

    @Test
    fun `quit pauses the engine and invokes exit`() = runTest {
        withTestMain {
            val chart = testChart(60)
            val engine = RecordingPracticeEngine(expectedMidi = 60)
            val viewModel = PracticeViewModel(chart, engine)
            var exited = false

            viewModel.quit { exited = true }

            assertTrue(engine.pauseCalls > 0)
            assertTrue(exited)
        }
    }

    @Test
    fun `completion persists one stable session and restart starts a new run`() = runTest {
        withTestMain {
            val chart = testChart(60, 62)
            val engine = DemoPracticeEngine(
                chart = chart,
                config = PracticeConfig(fallDurationMs = 5, advanceDelayMs = 5)
            )
            val sessions = mutableListOf<PracticeSessionEntity>()
            val viewModel = PracticeViewModel(
                chart = chart,
                initialEngine = engine,
                sessionWriter = { sessions += it },
                nowMillis = { 5_000L }
            )
            settle()

            repeat(2) {
                viewModel.onCorrect()
                runCurrent()
                advanceTimeBy(20)
                runCurrent()
            }

            assertTrue(viewModel.uiState.value.completed)
            assertEquals(1, sessions.size)
            val first = sessions.single()
            assertEquals(chart.songId, first.songId)
            assertEquals(5_000L, first.startedAt)
            assertEquals(5_000L, first.completedAt)
            assertEquals(2, first.totalNotes)
            assertEquals(2, first.firstTryCorrect)
            assertEquals(0, first.wrongAttempts)

            // Recomposition and repeated state collection must not insert again.
            runCurrent()
            assertEquals(1, sessions.size)

            viewModel.restart()
            runCurrent()
            advanceTimeBy(20)
            runCurrent()
            repeat(2) {
                viewModel.onCorrect()
                runCurrent()
                advanceTimeBy(20)
                runCurrent()
            }

            assertEquals(2, sessions.size)
            assertTrue(sessions[0].id != sessions[1].id)
        }
    }

    @Test
    fun `demo chart is playable and covers the requested range`() {
        val chart = DemoPracticeChart.create()

        assertTrue(chart.notes.size in 10..15)
        assertEquals(chart.notes.sortedBy { it.startMs }, chart.notes)
        assertEquals(48, chart.notes.minOf { it.midi })
        assertEquals(84, chart.notes.maxOf { it.midi })
        assertTrue(chart.notes.all { it.durationMs > 0 })
        assertTrue(chart.notes.all { it.velocity in 1..127 })
        assertTrue(
            chart.notes.zipWithNext().any { (first, second) ->
                first.expectedMidis.toSet() == second.expectedMidis.toSet()
            }
        )
    }

    @Test
    fun `default viewmodel uses the product wait mode engine`() = runTest {
        withTestMain {
            val viewModel = PracticeViewModel(testChart(60, 62))

            runCurrent()
            advanceTimeBy(500)
            runCurrent()
            assertEquals(PracticePhase.LISTENING, viewModel.uiState.value.phase)

            viewModel.onCorrect()
            advanceTimeBy(200)
            runCurrent()

            assertEquals(1, viewModel.uiState.value.snapshot.stepIndex)
            viewModel.viewModelScope.cancel()
            runCurrent()
        }
    }

    @Test
    fun `saved fall duration is applied to the product practice engine`() = runTest {
        withTestMain {
            val viewModel = PracticeViewModel(
                chart = testChart(60, 62),
                fallDurationMs = 100
            )

            runCurrent()
            assertEquals(PracticePhase.FALLING, viewModel.uiState.value.phase)

            advanceTimeBy(50)
            runCurrent()
            assertEquals(PracticePhase.FALLING, viewModel.uiState.value.phase)

            advanceTimeBy(60)
            runCurrent()
            assertEquals(PracticePhase.LISTENING, viewModel.uiState.value.phase)

            viewModel.viewModelScope.cancel()
            runCurrent()
        }
    }

    @Test
    fun `reviewing a prior note does not duplicate its first-try credit or session`() = runTest {
        withTestMain {
            val chart = testChart(60, 62)
            val engine = WaitModePracticeEngine(
                chart = chart,
                config = PracticeConfig(fallDurationMs = 5, advanceDelayMs = 5),
                scope = this
            )
            val sessions = mutableListOf<PracticeSessionEntity>()
            val viewModel = PracticeViewModel(
                chart = chart,
                initialEngine = engine,
                sessionWriter = { sessions += it },
                nowMillis = { 8_000L }
            )
            settle()

            viewModel.onCorrect()
            runCurrent()
            advanceTimeBy(20)
            runCurrent()
            assertEquals(1, viewModel.uiState.value.snapshot.stepIndex)
            assertEquals(1, viewModel.uiState.value.snapshot.firstTryCorrect)

            viewModel.beginScrub()
            viewModel.updateScrubTarget(0)
            viewModel.commitScrub()
            runCurrent()
            assertEquals(0, viewModel.uiState.value.snapshot.stepIndex)

            viewModel.onCorrect()
            runCurrent()
            advanceTimeBy(20)
            runCurrent()
            assertEquals(1, viewModel.uiState.value.snapshot.stepIndex)
            assertEquals(1, viewModel.uiState.value.snapshot.firstTryCorrect)

            viewModel.onCorrect()
            runCurrent()
            advanceTimeBy(20)
            runCurrent()

            assertTrue(viewModel.uiState.value.completed)
            assertEquals(2, viewModel.uiState.value.snapshot.firstTryCorrect)
            assertEquals(1, sessions.size)
            assertEquals(2, sessions.single().firstTryCorrect)
            assertEquals(2, sessions.single().totalNotes)
        }
    }

    @Test
    fun `updated fall speed applies to an already-open wait mode practice`() = runTest {
        withTestMain {
            val chart = testChart(60, 62)
            val engine = WaitModePracticeEngine(
                chart = chart,
                config = PracticeConfig(fallDurationMs = 450, advanceDelayMs = 5),
                scope = this
            )
            val viewModel = PracticeViewModel(chart, engine)
            settle()
            advanceTimeBy(450)
            runCurrent()
            assertEquals(PracticePhase.LISTENING, viewModel.uiState.value.phase)

            viewModel.onCorrect()
            runCurrent()
            advanceTimeBy(6)
            runCurrent()
            assertEquals(1, viewModel.uiState.value.snapshot.stepIndex)
            assertEquals(PracticePhase.FALLING, viewModel.uiState.value.phase)

            viewModel.updateSettings(AppSettings(fallSpeedMs = 100))

            assertEquals(100L, viewModel.fallDurationMs)
            advanceTimeBy(99)
            runCurrent()
            assertEquals(PracticePhase.FALLING, viewModel.uiState.value.phase)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(PracticePhase.LISTENING, viewModel.uiState.value.phase)

            viewModel.viewModelScope.cancel()
            runCurrent()
        }
    }

    @Test
    fun `chord completion persists tone totals and exposes recall`() = runTest {
        withTestMain {
            val chart = chordChart(
                listOf(60, 64, 67),
                listOf(65, 69, 72)
            )
            val engine = WaitModePracticeEngine(
                chart = chart,
                config = PracticeConfig(fallDurationMs = 5, advanceDelayMs = 5),
                scope = this
            )
            val sessions = mutableListOf<PracticeSessionEntity>()
            val viewModel = PracticeViewModel(
                chart = chart,
                initialEngine = engine,
                sessionWriter = { sessions += it },
                nowMillis = { 5_000L }
            )
            settle()

            engine.onDetection(
                DetectionInput(
                    expectedMidis = chart.notes[0].expectedMidis,
                    detectedMidis = listOf(60, 64, 72),
                    decision = NoteDecision.WRONG
                )
            )
            runCurrent()

            val wrong = viewModel.uiState.value
            assertEquals("C4 + E4 + G4", wrong.expectedChordLabel)
            assertEquals(listOf(67), wrong.missingMidis)
            assertEquals(listOf(72), wrong.extraMidis)
            assertEquals("G4", wrong.missingNoteLabel)
            assertEquals("C5", wrong.extraNoteLabel)
            assertEquals(2, wrong.snapshot.toneCorrect)
            assertEquals(3, wrong.snapshot.toneTotal)
            assertEquals(67, wrong.chordToneRecallPercent)
            assertEquals("67%", wrong.chordToneRecallLabel)

            advanceTimeBy(1_501)
            runCurrent()
            viewModel.onCorrect()
            runCurrent()
            advanceTimeBy(20)
            runCurrent()
            assertEquals(1, viewModel.uiState.value.snapshot.stepIndex)

            viewModel.onCorrect()
            runCurrent()
            advanceTimeBy(20)
            runCurrent()

            val complete = viewModel.uiState.value
            assertTrue(complete.completed)
            assertEquals(50, complete.firstTryAccuracyPercent)
            assertEquals(100, complete.chordToneRecallPercent)
            assertEquals("100%", complete.chordToneRecallLabel)

            val session = sessions.single()
            assertEquals(1, session.firstTryCorrect)
            assertEquals(1, session.wrongAttempts)
            assertEquals(6, session.toneCorrect)
            assertEquals(6, session.toneTotal)
        }
    }

    @Test
    fun `skipped partial chord keeps partial tone recall in completion and session`() = runTest {
        withTestMain {
            val chart = chordChart(listOf(60, 64, 67))
            val engine = WaitModePracticeEngine(
                chart = chart,
                config = PracticeConfig(fallDurationMs = 5, advanceDelayMs = 5),
                scope = this
            )
            val sessions = mutableListOf<PracticeSessionEntity>()
            val viewModel = PracticeViewModel(
                chart = chart,
                initialEngine = engine,
                sessionWriter = { sessions += it },
                nowMillis = { 5_000L }
            )
            settle()

            engine.onDetection(
                DetectionInput(
                    expectedMidis = chart.notes[0].expectedMidis,
                    detectedMidis = listOf(60, 64),
                    decision = NoteDecision.WRONG
                )
            )
            runCurrent()
            assertEquals(2, viewModel.uiState.value.snapshot.toneCorrect)
            assertEquals(3, viewModel.uiState.value.snapshot.toneTotal)

            viewModel.skip()
            runCurrent()

            val complete = viewModel.uiState.value
            assertTrue(complete.completed)
            assertEquals(0, complete.firstTryAccuracyPercent)
            assertEquals(67, complete.chordToneRecallPercent)
            assertEquals("67%", complete.chordToneRecallLabel)
            val session = sessions.single()
            assertEquals(2, session.toneCorrect)
            assertEquals(3, session.toneTotal)
        }
    }

    private fun TestScope.withTestMain(block: TestScope.() -> Unit) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            block()
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(20)
        runCurrent()
    }

    private fun testChart(vararg midis: Int): Chart = Chart(
        songId = "test",
        title = "Test chart",
        sourceFile = "test.mid",
        trackIndex = 0,
        trackName = "Melody",
        notes = midis.mapIndexed { index, midi ->
            ChartNote(
                index = index,
                midi = midi,
                expectedMidis = listOf(midi),
                startMs = index * 500L,
                durationMs = 350,
                velocity = 90
            )
        }
    )

    private fun chordChart(vararg chords: List<Int>): Chart = Chart(
        songId = "chord-test",
        title = "Chord test chart",
        sourceFile = "chord-test.mid",
        trackIndex = 0,
        trackName = "Piano",
        notes = chords.mapIndexed { index, midis ->
            ChartNote(
                index = index,
                midi = midis.max(),
                expectedMidis = midis,
                startMs = index * 500L,
                durationMs = 350,
                velocity = 90
            )
        }
    )

    private class RecordingPracticeEngine(expectedMidi: Int) : PracticeEngine {
        private val mutableState = MutableStateFlow(
            PracticeSnapshot(
                phase = PracticePhase.LISTENING,
                stepIndex = 0,
                totalSteps = 2,
                expectedMidis = listOf(expectedMidi)
            )
        )
        override val state: StateFlow<PracticeSnapshot> = mutableState
        val detections = mutableListOf<DetectionInput>()
        var pauseCalls = 0
        val seekCalls = mutableListOf<Int>()

        override fun start() = Unit

        override fun onDetection(input: DetectionInput) {
            detections += input
        }

        override fun pause() {
            pauseCalls++
            mutableState.value = mutableState.value.copy(phase = PracticePhase.PAUSED)
        }

        override fun resume() {
            mutableState.value = mutableState.value.copy(phase = PracticePhase.LISTENING)
        }

        override fun restart() = Unit

        override fun skip() = Unit

        override fun seekTo(stepIndex: Int) {
            seekCalls += stepIndex
            mutableState.value = mutableState.value.copy(
                phase = PracticePhase.LISTENING,
                stepIndex = stepIndex,
                expectedMidis = listOf(
                    mutableState.value.expectedMidis.firstOrNull() ?: 60
                )
            )
        }
    }
}
