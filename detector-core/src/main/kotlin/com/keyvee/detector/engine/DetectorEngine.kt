package com.keyvee.detector.engine

import com.keyvee.detector.dsp.DcBlocker
import com.keyvee.detector.note.CandidateScorer
import com.keyvee.detector.note.FrameAnalysis
import com.keyvee.detector.note.NoiseFloorTracker
import com.keyvee.detector.note.NoteVerifier
import com.keyvee.detector.note.Verification
import com.keyvee.detector.onset.OnsetDetector
import com.keyvee.detector.util.RingBuffer
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Streaming microphone-to-decision engine. Pure Kotlin/JVM, no Android imports.
 *
 * Feed blocks of captured mono audio with a monotonic timestamp of the block start.
 * The engine applies gain + DC blocking, writes to its ring buffer, runs the onset
 * detector every hop, and extracts/analyzes post-onset windows on demand.
 *
 * [process] returns zero or more events; it may emit a NONE event when evidence was
 * ambiguous. All work is on the calling thread.
 */
class DetectorEngine(val config: DetectorConfig) {
    var expectedMidi: Int = 60
        private set
    var armed: Boolean = false
        private set
    var state: DetectorState = DetectorState.DISARMED
        private set

    private val ring = RingBuffer(maxOf(config.sampleRate * 2, config.noteFrameLow * 3))
    private val dcBlocker = DcBlocker(config.sampleRate.toDouble())
    private val onsetDetector = OnsetDetector(config)
    private val scorer = CandidateScorer(config)
    private val verifier = NoteVerifier(config)

    private val scratch = FloatArray(maxOf(8192, config.onsetFrame))
    private val onsetFrameBuffer = FloatArray(config.onsetFrame)
    private val noteBuffer = FloatArray(maxOf(config.noteFrameHigh, config.noteFrameLow))
    private val referenceBuffer = FloatArray(noteBuffer.size)

    private val trackerHigh = NoiseFloorTracker(config, config.noteFrameHigh)
    private val trackerLow =
        if (config.noteFrameLow != config.noteFrameHigh) NoiseFloorTracker(config, config.noteFrameLow) else null

    private var nextOnsetFrameEnd: Long = config.onsetFrame.toLong()
    private var settleUntilSample: Long = 0L
    private var cooldownUntilSample: Long = 0L
    private var pending: PendingAnalysis? = null

    private var anchorNanos: Long = 0L
    private var anchorSample: Long = 0L
    private var anchorSet: Boolean = false

    fun setExpected(midi: Int) {
        expectedMidi = midi.coerceIn(config.minMidi, config.maxMidi)
        if (pending != null) {
            pending = null
            if (state == DetectorState.ANALYZING_W1 || state == DetectorState.ANALYZING_W2) {
                state = DetectorState.ARMED_IDLE
            }
        }
    }

    fun setArmed(armed: Boolean) {
        if (this.armed == armed) return
        this.armed = armed
        resetInternal()
        state = if (armed) DetectorState.ARMED_IDLE else DetectorState.DISARMED
    }

    fun reset() {
        resetInternal()
        state = if (armed) DetectorState.ARMED_IDLE else DetectorState.DISARMED
    }

    /**
     * @param tNanos monotonic timestamp corresponding to the first sample of the block.
     */
    fun process(block: FloatArray, offset: Int = 0, length: Int = block.size, tNanos: Long): List<DetectionEvent> {
        require(offset >= 0 && length >= 0 && offset + length <= block.size) { "invalid block range" }
        if (!armed || length == 0) return emptyList()

        if (!anchorSet) {
            anchorNanos = tNanos
            anchorSample = ring.totalWritten
            anchorSet = true
        }

        var events: MutableList<DetectionEvent>? = null
        var consumed = 0
        while (consumed < length) {
            val chunk = min(scratch.size, length - consumed)
            for (i in 0 until chunk) {
                val amplified = block[offset + consumed + i] * config.inputGain
                scratch[i] = amplified.coerceIn(-1.0, 1.0).toFloat()
            }
            dcBlocker.process(scratch, 0, chunk)
            ring.write(scratch, 0, chunk)
            consumed += chunk

            // A pending W1/W2 window may become complete with this chunk.
            val completed = tryCompletePending()
            if (completed != null) {
                if (events == null) events = ArrayList(2)
                events.add(completed)
            }

            while (ring.totalWritten >= nextOnsetFrameEnd) {
                if (state == DetectorState.COOLDOWN && ring.totalWritten >= cooldownUntilSample) {
                    state = DetectorState.ARMED_IDLE
                }
                val frameEnd = nextOnsetFrameEnd
                val frameStart = frameEnd - config.onsetFrame
                if (frameStart >= 0 && ring.copyRange(frameStart, onsetFrameBuffer, 0, config.onsetFrame)) {
                    val center = frameStart + config.onsetFrame / 2
                    val detected = onsetDetector.processFrame(onsetFrameBuffer, 0, center)
                    if (detected) onOnset(center)
                }
                nextOnsetFrameEnd += config.onsetHop
            }

            val afterOnset = tryCompletePending()
            if (afterOnset != null) {
                if (events == null) events = ArrayList(2)
                events.add(afterOnset)
            }
        }

        if (state == DetectorState.COOLDOWN && ring.totalWritten >= cooldownUntilSample) {
            state = DetectorState.ARMED_IDLE
        }
        return events ?: emptyList()
    }

    private fun onOnset(onsetSample: Long) {
        if (!armed || state != DetectorState.ARMED_IDLE) return
        if (onsetSample < settleUntilSample) return

        val noteLength = config.noteFrameSize(expectedMidi)
        var windowStart = onsetSample - config.msToSamples(config.windowLookbackMs)
        if (windowStart < 0L) windowStart = 0L
        if (windowStart < ring.totalWritten - ring.capacity) return

        pending = PendingAnalysis(
            onsetSample = onsetSample,
            onsetTimeMs = sampleToTimeMs(onsetSample),
            onsetFlux = onsetDetector.lastFlux,
            noteLength = noteLength,
            w1Start = windowStart,
            w2Start = onsetSample + noteLength / 2
        )
        state = DetectorState.ANALYZING_W1
    }

    private fun tryCompletePending(): DetectionEvent? {
        val current = pending ?: return null
        when (current.stage) {
            1 -> {
                if (ring.totalWritten < current.w1Start + current.noteLength) return null
                val w1 = analyzeWindow(current, current.w1Start)
                if (w1 == null) {
                    pending = null
                    state = DetectorState.ARMED_IDLE
                    return null
                }
                val confident = w1.verification.decision != Decision.NONE &&
                    (w1.analysis.bestRank - w1.analysis.secondRank) >= config.confidentMarginDb
                if (confident) {
                    pending = null
                    return emitEvent(current, w1.analysis, w1.verification.decision, w1.verification.detectedMidi)
                }
                current.w1Analysis = w1.analysis
                current.w1Verification = w1.verification
                current.stage = 2
                state = DetectorState.ANALYZING_W2
                return null
            }

            2 -> {
                if (ring.totalWritten < current.w2Start + current.noteLength) return null
                val w2 = analyzeWindow(current, current.w2Start)
                if (w2 == null) {
                    pending = null
                    state = DetectorState.ARMED_IDLE
                    return null
                }
                val first = current.w1Verification
                val same = first != null &&
                    first.decision == w2.verification.decision &&
                    first.detectedMidi == w2.verification.detectedMidi
                val w1Analysis = current.w1Analysis
                val decision: Decision
                val detected: Int?
                when {
                    // W1 == NONE is not a contradictory claim; a clean W2 may decide.
                    first != null && (first.decision == Decision.NONE || same) -> {
                        decision = w2.verification.decision
                        detected = w2.verification.detectedMidi
                    }

                    // Conflicting positives: do not let a transient window turn a correct
                    // note into NONE, but accept only overwhelming expected-note evidence.
                    first != null && first.decision == Decision.CORRECT &&
                        w1Analysis != null && strongExpected(w1Analysis.features) -> {
                        decision = Decision.CORRECT
                        detected = expectedMidi
                    }

                    w2.verification.decision == Decision.CORRECT &&
                        strongExpected(w2.analysis.features) -> {
                        decision = Decision.CORRECT
                        detected = expectedMidi
                    }

                    else -> {
                        decision = Decision.NONE
                        detected = null
                    }
                }
                pending = null
                return emitEvent(current, w2.analysis, decision, detected)
            }

            else -> {
                pending = null
                state = DetectorState.ARMED_IDLE
                return null
            }
        }
    }

    private fun analyzeWindow(current: PendingAnalysis, startSample: Long): AnalysisResult? {
        val length = current.noteLength
        if (!ring.copyRange(startSample, noteBuffer, 0, length)) return null

        val referenceEnd = current.onsetSample - config.msToSamples(config.referenceGapMs)
        val referenceStart = referenceEnd - length
        referenceBuffer.fill(0f, 0, length)
        if (referenceStart >= 0L) {
            ring.copyRange(referenceStart, referenceBuffer, 0, length)
        }

        val tracker = if (trackerLow != null && length == config.noteFrameLow) trackerLow else trackerHigh
        val rmsDb = rmsDb(noteBuffer, 0, length)
        val analysis = scorer.analyze(
            note = noteBuffer,
            noteOffset = 0,
            noteLength = length,
            reference = referenceBuffer,
            referenceOffset = 0,
            expectedMidi = expectedMidi,
            noiseTracker = tracker,
            rmsDb = rmsDb,
            onsetFlux = current.onsetFlux,
            freezeNoise = true
        )
        val verification = verifier.verify(expectedMidi, analysis.scores, analysis.bestMidi)
        return AnalysisResult(analysis, verification)
    }

    private fun emitEvent(
        current: PendingAnalysis,
        analysis: FrameAnalysis,
        decision: Decision,
        detectedMidi: Int?
    ): DetectionEvent {
        val decisionTimeMs = sampleToTimeMs(ring.totalWritten)
        val event = DetectionEvent(
            decision = decision,
            expectedMidi = expectedMidi,
            detectedMidi = detectedMidi,
            scores = analysis.scores,
            onsetTimeMs = current.onsetTimeMs,
            decisionTimeMs = decisionTimeMs,
            latencyMs = decisionTimeMs - current.onsetTimeMs,
            features = analysis.features
        )
        when (decision) {
            Decision.CORRECT -> beginCooldown(config.cooldownCorrectMs)
            Decision.WRONG -> beginCooldown(config.cooldownWrongMs)
            Decision.NONE -> {
                cooldownUntilSample = 0L
                state = DetectorState.ARMED_IDLE
            }
        }
        onsetDetector.resetBaseline()
        if (state == DetectorState.COOLDOWN && ring.totalWritten >= cooldownUntilSample) {
            state = DetectorState.ARMED_IDLE
        }
        return event
    }

    private fun beginCooldown(cooldownMs: Double) {
        cooldownUntilSample = ring.totalWritten + config.msToSamples(cooldownMs)
        state = DetectorState.COOLDOWN
    }

    private fun resetInternal() {
        ring.reset()
        dcBlocker.reset()
        onsetDetector.reset()
        scorer.reset()
        trackerHigh.reset()
        trackerLow?.reset()
        pending = null
        cooldownUntilSample = 0L
        nextOnsetFrameEnd = config.onsetFrame.toLong()
        anchorSet = false
        anchorNanos = 0L
        anchorSample = 0L
        settleUntilSample = if (armed) config.msToSamples(config.settleMs).toLong() else 0L
    }

    private fun sampleToTimeMs(sample: Long): Double {
        if (!anchorSet) return 0.0
        return anchorNanos / 1_000_000.0 +
            (sample - anchorSample).toDouble() * 1000.0 / config.sampleRate
    }

    private fun strongExpected(features: FrameFeatures): Boolean =
        features.expectedCoverage >= config.strongExpectedCoverageMin &&
            features.expectedExplained >= config.strongExpectedExplainedMin &&
            features.expectedScoreDb >= config.noteThresholdDb + config.strongExpectedBonusDb

    private fun rmsDb(buffer: FloatArray, offset: Int, length: Int): Double {
        var sum = 0.0
        for (i in offset until offset + length) {
            val sample = buffer[i].toDouble()
            sum += sample * sample
        }
        return 20.0 * log10(sqrt(max(sum / length, 0.0)) + 1e-12)
    }

    private class PendingAnalysis(
        val onsetSample: Long,
        val onsetTimeMs: Double,
        val onsetFlux: Double,
        val noteLength: Int,
        val w1Start: Long,
        val w2Start: Long,
        var stage: Int = 1,
        var w1Analysis: FrameAnalysis? = null,
        var w1Verification: Verification? = null
    )

    private data class AnalysisResult(
        val analysis: FrameAnalysis,
        val verification: Verification
    )
}
