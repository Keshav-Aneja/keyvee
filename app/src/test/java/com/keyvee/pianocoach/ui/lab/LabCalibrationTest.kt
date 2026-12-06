package com.keyvee.pianocoach.ui.lab

import com.keyvee.detector.engine.DetectorConfig
import com.keyvee.pianocoach.lab.LabCalibrationSuggestion
import com.keyvee.pianocoach.lab.LabNoiseCalibration
import com.keyvee.pianocoach.lab.LabSequence
import com.keyvee.pianocoach.lab.buildSequenceChart
import com.keyvee.pianocoach.lab.labMidiName
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabCalibrationTest {
    @Test
    fun `noise measurement uses fft floor and reports dbfs`() {
        val quiet = noiseSamples(amplitude = 0.0005f)
        val loud = noiseSamples(amplitude = 0.02f)

        val quietResult = LabNoiseCalibration.analyze(
            samples = quiet,
            sampleRate = 48_000,
            config = DetectorConfig()
        )
        val loudResult = LabNoiseCalibration.analyze(
            samples = loud,
            sampleRate = 48_000,
            config = DetectorConfig()
        )

        assertTrue(quietResult.silenceLevelDb.isFinite())
        assertTrue(quietResult.noiseFloorDb.isFinite())
        assertTrue(quietResult.silenceLevelDb in -100.0..-40.0)
        assertTrue(loudResult.silenceLevelDb > quietResult.silenceLevelDb)
        assertTrue(quietResult.noiseFloorDb in -160.0..-20.0)
    }

    @Test
    fun `dc blocker keeps a constant offset out of the measured floor`() {
        val samples = FloatArray(96_000) { 0.05f }

        val result = LabNoiseCalibration.analyze(
            samples = samples,
            sampleRate = 48_000,
            config = DetectorConfig()
        )

        assertTrue(abs(result.silenceLevelDb - (-32.0)) < 8.0)
        assertTrue(result.noiseFloorDb < -80.0)
    }

    @Test
    fun `suggested threshold uses the weakest check minus margin and range`() {
        assertEquals(15.0f, LabCalibrationSuggestion.suggest(listOf(18.0, 19.0, 20.0, 21.0)))
        assertEquals(8.0f, LabCalibrationSuggestion.suggest(listOf(5.0)))
        assertEquals(20.0f, LabCalibrationSuggestion.suggest(listOf(30.0)))
        assertNull(LabCalibrationSuggestion.suggest(emptyList()))
        assertNull(LabCalibrationSuggestion.suggest(listOf(Double.NaN)))
    }

    @Test
    fun `guided sequence charts contain the expected note material`() {
        val cMajor = buildSequenceChart(LabSequence.C_MAJOR)
        assertEquals(listOf(60, 62, 64, 65, 67, 69, 71, 72), cMajor.notes.map { it.midi })

        val repeated = buildSequenceChart(LabSequence.REPEATED_NOTES)
        assertTrue(
            repeated.notes.zipWithNext().any { (first, second) ->
                first.expectedMidis == second.expectedMidis
            }
        )

        val blackKeys = buildSequenceChart(LabSequence.BLACK_KEYS)
        assertTrue(blackKeys.notes.all { it.midi % 12 in setOf(1, 3, 6, 8, 10) })
        assertEquals("C#4", labMidiName(61))
    }

    @Test
    fun `guided chord charts use sorted expected sets and primary highest note`() {
        val cMajor = buildSequenceChart(LabSequence.C_MAJOR_CHORD)
        assertEquals(listOf(60, 64, 67), cMajor.notes.first().expectedMidis)
        assertEquals(listOf(64, 67, 72), cMajor.notes[1].expectedMidis)

        val gMajor = buildSequenceChart(LabSequence.G_MAJOR_CHORD)
        assertEquals(listOf(67, 71, 74), gMajor.notes.first().expectedMidis)

        val aMinor = buildSequenceChart(LabSequence.A_MINOR_CHORD)
        assertEquals(listOf(69, 72, 76), aMinor.notes.first().expectedMidis)

        val register = buildSequenceChart(LabSequence.REGISTER_CHORDS)
        assertEquals(listOf(48, 52, 55, 60), register.notes.first().expectedMidis)

        listOf(cMajor, gMajor, aMinor, register).forEach { chart ->
            chart.notes.forEach { note ->
                assertEquals(note.expectedMidis.distinct().sorted(), note.expectedMidis)
                assertEquals(note.expectedMidis.maxOrNull(), note.midi)
            }
        }
    }

    private fun noiseSamples(amplitude: Float): FloatArray {
        var seed = 0x1234_5678
        return FloatArray(96_000) {
            seed = seed * 1_664_525 + 1_013_904_223
            val value = ((seed ushr 8) and 0xFFFF) / 32_768.0 - 1.0
            (value * amplitude).toFloat()
        }
    }
}
