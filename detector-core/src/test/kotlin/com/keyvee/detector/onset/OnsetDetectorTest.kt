package com.keyvee.detector.onset

import com.keyvee.detector.engine.DetectorConfig
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OnsetDetectorTest {
    private val config = DetectorConfig(
        sampleRate = SAMPLE_RATE,
        onsetFrame = 1024,
        onsetHop = 512
    )

    @Test
    fun noiseBurstAfterSilenceTriggersOneOnsetNearBurst() {
        val burstStart = ms(200.0)
        val audio = FloatArray(ms(500.0))
        addNoiseBurst(audio, burstStart, ms(20.0), 0.7, seed = 1)

        val onsets = collectOnsets(OnsetDetector(config), audio)

        assertEquals(1, onsets.size, "expected one onset, got $onsets")
        assertNear(burstStart, onsets.single())
    }

    @Test
    fun steadyAndDecayingSineDoNotRetriggerAfterAttack() {
        val attack = ms(200.0)

        val steady = FloatArray(ms(1_300.0))
        addSine(steady, attack, ms(1_000.0), frequencyHz = 440.0, amplitude = 0.35)
        val steadyOnsets = collectOnsets(OnsetDetector(config), steady)
        assertNoOnsetsAfterAttack(attack, steadyOnsets, "steady sine")

        val decaying = FloatArray(ms(1_300.0))
        addSine(
            decaying,
            attack,
            ms(1_000.0),
            frequencyHz = 440.0,
            amplitude = 0.35,
            decayTauSeconds = 0.15
        )
        val decayingOnsets = collectOnsets(OnsetDetector(config), decaying)
        assertNoOnsetsAfterAttack(attack, decayingOnsets, "decaying sine")
    }

    @Test
    fun twoBurstsThreeHundredMillisecondsApartTriggerTwoOnsets() {
        val firstBurst = ms(200.0)
        val secondBurst = ms(500.0)
        val audio = FloatArray(ms(850.0))
        addNoiseBurst(audio, firstBurst, ms(20.0), 0.65, seed = 2)
        addNoiseBurst(audio, secondBurst, ms(20.0), 0.65, seed = 3)

        val onsets = collectOnsets(OnsetDetector(config), audio)

        assertEquals(2, onsets.size, "expected two onsets, got $onsets")
        assertNear(firstBurst, onsets[0])
        assertNear(secondBurst, onsets[1])
    }

    @Test
    fun refractorySuppressesTenMillisecondDoubleTrigger() {
        val audio = FloatArray(ms(400.0))
        addNoiseBurst(audio, ms(200.0), ms(5.0), 0.7, seed = 4)
        addNoiseBurst(audio, ms(210.0), ms(5.0), 0.7, seed = 5)

        val onsets = collectOnsets(OnsetDetector(config), audio)

        assertEquals(1, onsets.size, "refractory should suppress the second click, got $onsets")
        assertNear(ms(200.0), onsets.single())
    }

    @Test
    fun lowLevelNoiseBelowRmsGateProducesNoOnsets() {
        val audio = FloatArray(ms(800.0))
        addNoiseBurst(audio, 0, audio.size, 0.001, seed = 6)

        val onsets = collectOnsets(OnsetDetector(config), audio)

        assertTrue(onsets.isEmpty(), "low-level noise must not pass the RMS gate, got $onsets")
    }

    @Test
    fun resetClearsDetectorStateAndAllowsDetectionAgain() {
        val burstStart = ms(200.0)
        val audio = FloatArray(ms(500.0))
        addNoiseBurst(audio, burstStart, ms(20.0), 0.7, seed = 7)
        val detector = OnsetDetector(config)

        val firstOnsets = collectOnsets(detector, audio)
        assertEquals(1, firstOnsets.size, "expected one onset before reset, got $firstOnsets")

        detector.reset()

        assertEquals(0.0, detector.lastFlux, 0.0)
        assertEquals(-120.0, detector.lastRmsDb, 0.0)
        assertEquals(Long.MIN_VALUE, detector.lastOnsetSample)

        val secondOnsets = collectOnsets(detector, audio)
        assertEquals(1, secondOnsets.size, "expected one onset after reset, got $secondOnsets")
        assertNear(burstStart, secondOnsets.single())
    }

    @Test
    fun resetBaselinePreservesLastOnsetAndDoesNotRetriggerImmediately() {
        val burstStart = ms(200.0)
        val audio = FloatArray(ms(500.0))
        addNoiseBurst(audio, burstStart, ms(20.0), 0.7, seed = 8)
        val detector = OnsetDetector(config)

        val onsets = collectOnsets(detector, audio)
        assertEquals(1, onsets.size, "expected one onset before baseline reset, got $onsets")
        val onsetSample = detector.lastOnsetSample

        detector.resetBaseline()

        assertEquals(onsetSample, detector.lastOnsetSample)

        // Replay an exciter frame from the old attack within the refractory window.
        val replayOffset = burstStart - config.onsetFrame / 2
        val replayCenter = onsetSample + config.onsetHop
        val retriggered = detector.processFrame(audio, replayOffset, replayCenter)

        assertFalse(retriggered, "resetBaseline must not re-arm an old onset immediately")
        assertEquals(onsetSample, detector.lastOnsetSample)
        assertTrue(
            detector.lastFlux > config.onsetDelta,
            "replayed attack should still excite the flux, was ${detector.lastFlux}"
        )
    }

    @Test
    fun heldBeatingNoteDoesNotRetrigger() {
        val attack = ms(300.0)
        val audio = FloatArray(ms(1_800.0))
        addBeatingNote(audio, attack, ms(1_300.0))

        val onsets = collectOnsets(OnsetDetector(config), audio)
        assertEquals(1, onsets.size, "held beating note retriggered: $onsets")
        assertNear(attack, onsets.single())

        // With both guards disabled, the unison beating in this signal does
        // re-trigger; keep that case so the regression stays meaningful.
        val unguarded = collectOnsets(
            OnsetDetector(config.copy(onsetDelta = 0.02, onsetMinRmsRiseDb = -100.0)),
            audio
        )
        assertTrue(
            unguarded.size > 1,
            "test signal should expose unguarded retriggering, got $unguarded"
        )
    }

    private fun assertNoOnsetsAfterAttack(attack: Int, onsets: List<Long>, label: String) {
        assertEquals(1, onsets.size, "$label should only produce its attack onset: $onsets")
        assertNear(attack, onsets.single(), label)
    }

    /**
     * Simulates the engine: 512-sample hops, with a 1024-sample frame ending at
     * each block end.
     */
    private fun collectOnsets(detector: OnsetDetector, audio: FloatArray): List<Long> {
        val onsets = ArrayList<Long>()
        var frameEnd = config.onsetFrame
        while (frameEnd <= audio.size) {
            val frameOffset = frameEnd - config.onsetFrame
            val centerSample = frameEnd.toLong() - config.onsetFrame / 2
            if (detector.processFrame(audio, frameOffset, centerSample)) {
                onsets.add(centerSample)
            }
            frameEnd += config.onsetHop
        }
        return onsets
    }

    private fun assertNear(expectedSample: Int, actualSample: Long, label: String = "onset") {
        val toleranceSamples = ms(30.0).toLong()
        val error = abs(actualSample - expectedSample.toLong())
        assertTrue(
            error <= toleranceSamples,
            "$label at $actualSample is ${error / SAMPLE_RATE.toDouble() * 1_000.0} ms " +
                "from expected $expectedSample"
        )
    }

    private fun addNoiseBurst(
        audio: FloatArray,
        startSample: Int,
        durationSamples: Int,
        amplitude: Double,
        seed: Int
    ) {
        val random = Random(seed.toLong())
        val endSample = minOf(audio.size, startSample + durationSamples)
        for (i in startSample until endSample) {
            audio[i] += (random.nextDouble() * 2.0 - 1.0).times(amplitude).toFloat()
        }
    }

    private fun addSine(
        audio: FloatArray,
        startSample: Int,
        durationSamples: Int,
        frequencyHz: Double,
        amplitude: Double,
        decayTauSeconds: Double? = null
    ) {
        val endSample = minOf(audio.size, startSample + durationSamples)
        val attackRampSeconds = 0.005
        val releaseRampSeconds = 0.020
        val durationSeconds = (endSample - startSample) / SAMPLE_RATE.toDouble()
        for (i in startSample until endSample) {
            val time = (i - startSample) / SAMPLE_RATE.toDouble()
            var envelope = if (decayTauSeconds == null) 1.0 else exp(-time / decayTauSeconds)
            if (time < attackRampSeconds) {
                envelope *= 0.5 - 0.5 * cos(PI * time / attackRampSeconds)
            }
            val timeToEnd = durationSeconds - time
            if (timeToEnd < releaseRampSeconds) {
                envelope *= 0.5 - 0.5 * cos(PI * timeToEnd / releaseRampSeconds)
            }
            audio[i] += (amplitude * envelope * cos(2.0 * PI * frequencyHz * time)).toFloat()
        }
    }

    private fun addBeatingNote(audio: FloatArray, startSample: Int, durationSamples: Int) {
        val fundamental = 261.63
        val detuneHz = 0.7
        val endSample = minOf(audio.size, startSample + durationSamples)
        val attackSamples = ms(5.0)
        val releaseSamples = ms(40.0)
        for (i in startSample until endSample) {
            val local = i - startSample
            val time = local / SAMPLE_RATE.toDouble()
            val attack = if (local < attackSamples) {
                0.5 - 0.5 * cos(PI * local / attackSamples)
            } else {
                1.0
            }
            val release = if (local >= durationSamples - releaseSamples) {
                0.5 + 0.5 * cos(
                    PI * (local - (durationSamples - releaseSamples)) / releaseSamples
                )
            } else {
                1.0
            }
            var sample = 0.0
            for (harmonic in 1..6) {
                val amplitude = 0.16 / harmonic
                val first = sin(2.0 * PI * harmonic * fundamental * time)
                val second = sin(2.0 * PI * harmonic * (fundamental + detuneHz) * time + 0.4)
                sample += amplitude * (first + second)
            }
            audio[i] += (sample * attack * release).toFloat()
        }
    }

    private fun ms(milliseconds: Double): Int =
        Math.round(milliseconds * SAMPLE_RATE / 1_000.0).toInt()

    private companion object {
        const val SAMPLE_RATE = 48_000
    }
}
