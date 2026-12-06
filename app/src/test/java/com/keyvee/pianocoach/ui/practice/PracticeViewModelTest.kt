package com.keyvee.pianocoach.ui.practice

import com.keyvee.chart.Chart
import com.keyvee.chart.ChartNote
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
                DetectionInput(listOf(60), listOf(60), NoteDecision.CORRECT),
                engine.detections[0]
            )
            assertEquals(
                DetectionInput(listOf(60), listOf(61), NoteDecision.WRONG),
                engine.detections[1]
            )
            assertEquals(
                DetectionInput(listOf(60), emptyList(), NoteDecision.NONE),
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
    }
}
