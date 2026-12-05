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
    private var expectedNotes: IntArray =
        intArrayOf(60.coerceIn(config.minMidi, config.maxMidi))

    /** Primary/lowest expected note, retained for monophonic callers and logs. */
    val expectedMidi: Int
        get() = expectedNotes[0]

    /** Full expected set, sorted ascending and distinct. */
    val expectedMidis: List<Int>
        get() = expectedNotes.toList()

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
    private var softAcceptedForCurrentExpected = false
    private var softCandidateExpected: IntArray? = null
    private var softCandidateCount = 0
    private var softCandidateFirstPassSample = 0L
    private var softCheckNextSample = 0L
    private var expectedActiveSinceSample = 0L

    private var anchorNanos: Long = 0L
    private var anchorSample: Long = 0L
    private var anchorSet: Boolean = false

    fun setExpected(midi: Int) {
        setExpected(intArrayOf(midi))
    }

    fun setExpected(midis: IntArray) {
        val normalized = midis
            .map { it.coerceIn(config.minMidi, config.maxMidi) }
            .distinct()
            .sorted()
            .toIntArray()
        require(normalized.isNotEmpty()) { "expectedMidis must contain at least one note" }
        require(normalized.size <= config.maxExpectedNotes) {
            "expectedMidis has ${normalized.size} notes; max is ${config.maxExpectedNotes}"
        }
        if (normalized.contentEquals(expectedNotes)) return
        expectedNotes = normalized
        softAcceptedForCurrentExpected = false
        softCandidateExpected = null
        softCandidateCount = 0
        softCandidateFirstPassSample = 0L
        expectedActiveSinceSample = ring.totalWritten
        softCheckNextSample = ring.totalWritten + config.msToSamples(config.softCheckStartDelayMs)
        dropPendingAnalysis()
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

            primeNoiseFloorsIfNeeded()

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

            if (shouldRunSoftCheck()) {
                val soft = trySoftCheck()
                if (soft != null) {
                    if (events == null) events = ArrayList(2)
                    events.add(soft)
                }
                softCheckNextSample = ring.totalWritten + config.msToSamples(config.softCheckPeriodMs)
            }
        }

        if (state == DetectorState.COOLDOWN && ring.totalWritten >= cooldownUntilSample) {
            state = DetectorState.ARMED_IDLE
        }
        return events ?: emptyList()
    }

    /**
     * Prime both note-window noise floors from the first quiet lead-in. Without
     * this, a low-note tracker can remain uninitialized until a low note happens
     * to follow a quiet reference. The soft fallback must be able to score a
     * masked low note even when the onset path never opened a low-note window.
     */
    private fun primeNoiseFloorsIfNeeded() {
        val lowLength = config.noteFrameLow
        val lowTracker = trackerLow
        if (trackerHigh.isInitialized && (lowTracker == null || lowTracker.isInitialized)) return
        if (ring.totalWritten < lowLength) return
        if (!ring.copyRange(0, noteBuffer, 0, lowLength)) return
        val lowRmsDb = rmsDb(noteBuffer, 0, lowLength)
        if (lowRmsDb >= config.rmsGateDb + 10.0) return

        noteBuffer.copyInto(referenceBuffer, 0, 0, lowLength)
        if (!trackerHigh.isInitialized) {
            scorer.analyze(
                note = noteBuffer,
                noteOffset = 0,
                noteLength = config.noteFrameHigh,
                reference = referenceBuffer,
                referenceOffset = 0,
                expectedMidi = 72,
                noiseTracker = trackerHigh,
                rmsDb = rmsDb(noteBuffer, 0, config.noteFrameHigh),
                onsetFlux = 0.0,
                freezeNoise = true
            )
        }
        if (lowTracker != null && !lowTracker.isInitialized) {
            scorer.analyze(
                note = noteBuffer,
                noteOffset = 0,
                noteLength = config.noteFrameLow,
                reference = referenceBuffer,
                referenceOffset = 0,
                expectedMidi = 48,
                noiseTracker = lowTracker,
                rmsDb = lowRmsDb,
                onsetFlux = 0.0,
                freezeNoise = true
            )
        }
    }

    private fun onOnset(onsetSample: Long) {
        if (!armed || state != DetectorState.ARMED_IDLE) return
        if (onsetSample < settleUntilSample) return

        // Bass chord tones need the long window even when the chord's primary note
        // is the lowest expected note.
        val noteLength = config.noteFrameSize(expectedNotes)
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
                    return emitEvent(current, w1.analysis, w1.verification)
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
                val verification = confirm(current, w2)
                pending = null
                return emitEvent(current, w2.analysis, verification)
            }

            else -> {
                pending = null
                state = DetectorState.ARMED_IDLE
                return null
            }
        }
    }

    private fun shouldRunSoftCheck(): Boolean =
        config.softCheckEnabled &&
            armed &&
            state != DetectorState.DISARMED &&
            state != DetectorState.COOLDOWN &&
            expectedNotes.size == 1 &&
            !softAcceptedForCurrentExpected &&
            ring.totalWritten >= settleUntilSample &&
            ring.totalWritten >= softCheckNextSample

    /**
     * Fallback for a masked single-note attack that never produced an onset.
     *
     * A sliding post-onset window is compared with the immediately preceding
     * reference window. Sustained notes cancel in that difference; only new
     * energy in the expected harmonic series remains. Two consecutive strong
     * checks are required, and the event's onset is estimated from the first
     * passing check minus one check period, clamped to when the step became
     * active. This path can only accept; wrong-note attribution stays on the
     * onset path.
     */
    private fun trySoftCheck(): DetectionEvent? {
        val noteLength = config.noteFrameSize(expectedNotes)
        val noteEnd = ring.totalWritten
        val noteStart = noteEnd - noteLength
        val referenceEnd = noteStart - config.msToSamples(config.referenceGapMs)
        val referenceStart = referenceEnd - noteLength
        if (noteStart < 0L || referenceStart < 0L) return null
        if (!ring.copyRange(noteStart, noteBuffer, 0, noteLength)) return null
        if (!ring.copyRange(referenceStart, referenceBuffer, 0, noteLength)) return null

        val tracker = if (trackerLow != null && noteLength == config.noteFrameLow) {
            trackerLow
        } else {
            trackerHigh
        }
        // The soft path deliberately waits for a normal onset to prime the floor.
        // Its targets are masked notes in an already-running performance.
        if (!tracker.isInitialized) return null

        val analysis = scorer.analyze(
            note = noteBuffer,
            noteOffset = 0,
            noteLength = noteLength,
            reference = referenceBuffer,
            referenceOffset = 0,
            expectedMidis = expectedNotes,
            noiseTracker = tracker,
            rmsDb = rmsDb(noteBuffer, 0, noteLength),
            onsetFlux = 0.0,
            freezeNoise = true
        )
        val verification = verifier.verifySoft(expectedNotes, analysis.scores)
        if (verification.decision != Decision.CORRECT) {
            softCandidateExpected = null
            softCandidateCount = 0
            return null
        }

        if (softCandidateExpected?.contentEquals(expectedNotes) != true) {
            softCandidateExpected = expectedNotes.copyOf()
            softCandidateCount = 1
            softCandidateFirstPassSample = noteEnd
            return null
        }

        softCandidateCount++
        if (softCandidateCount < config.softCheckConfirmations) return null

        val estimatedOnsetSample = max(
            expectedActiveSinceSample,
            softCandidateFirstPassSample - config.msToSamples(config.softCheckPeriodMs)
        )
        val current = PendingAnalysis(
            onsetSample = estimatedOnsetSample,
            onsetTimeMs = sampleToTimeMs(estimatedOnsetSample),
            onsetFlux = 0.0,
            noteLength = noteLength,
            w1Start = noteStart,
            w2Start = noteStart + noteLength / 2
        )
        softCandidateExpected = null
        softCandidateCount = 0
        val event = emitEvent(current, analysis, verification)
        // A soft acceptance supersedes any in-flight onset analysis for this step.
        pending = null
        return event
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
            expectedMidis = expectedNotes,
            noiseTracker = tracker,
            rmsDb = rmsDb,
            onsetFlux = current.onsetFlux,
            freezeNoise = true
        )
        val verification = verifier.verify(expectedNotes, analysis.scores, analysis.bestMidi)
        return AnalysisResult(analysis, verification)
    }

    /**
     * Confirm a W1/W2 pair. [w2] won when W1 was NONE, or when W2 agrees with a W1
     * WRONG result (detected set for monophonic, missing set for polyphonic).
     * Conflicting positives survive only when the CORRECT window has overwhelming
     * evidence for every expected note.
     */
    private fun confirm(current: PendingAnalysis, w2: AnalysisResult): Verification {
        val first = current.w1Verification ?: return w2.verification
        val second = w2.verification
        // A polyphonic CORRECT window has already passed every expected-tone gate
        // (harmonic SNR, coverage, chord-aware explained). Do not throw that away
        // because the other window was ambiguous or a transient chord; the
        // monophonic path keeps its stricter strong-evidence conflict rule.
        if (expectedNotes.size > 1 && (first.decision == Decision.CORRECT || second.decision == Decision.CORRECT)) {
            return if (second.decision == Decision.CORRECT) second else first
        }
        return when {
            first.decision == Decision.CORRECT && second.decision == Decision.CORRECT ->
                second

            // W1 NONE is not a contradictory claim; a clean W2 may decide.
            first.decision == Decision.NONE ->
                second

            first.decision == Decision.WRONG && second.decision == Decision.WRONG -> {
                val agrees = if (expectedNotes.size == 1) {
                    first.detectedMidis == second.detectedMidis
                } else {
                    first.missingMidis.toSet() == second.missingMidis.toSet()
                }
                if (agrees) second else Verification.none()
            }

            first.decision == Decision.CORRECT ->
                if (strongExpectedEvidence(current.w1Analysis)) first else Verification.none()

            second.decision == Decision.CORRECT ->
                if (strongExpectedEvidence(w2.analysis)) second else Verification.none()

            else -> Verification.none()
        }
    }

    private fun emitEvent(
        current: PendingAnalysis,
        analysis: FrameAnalysis,
        verification: Verification
    ): DetectionEvent = emitEvent(
        current = current,
        analysis = analysis,
        decision = verification.decision,
        detectedMidis = verification.detectedMidis,
        missingMidis = verification.missingMidis,
        extraMidis = verification.extraMidis
    )

    private fun emitEvent(
        current: PendingAnalysis,
        analysis: FrameAnalysis,
        decision: Decision,
        detectedMidis: List<Int> = emptyList(),
        missingMidis: List<Int> = emptyList(),
        extraMidis: List<Int> = emptyList()
    ): DetectionEvent {
        val decisionTimeMs = sampleToTimeMs(ring.totalWritten)
        val expected = expectedNotes.toList()
        val event = DetectionEvent(
            decision = decision,
            expectedMidi = expected[0],
            detectedMidi = detectedMidis.firstOrNull(),
            scores = analysis.scores,
            onsetTimeMs = current.onsetTimeMs,
            decisionTimeMs = decisionTimeMs,
            latencyMs = decisionTimeMs - current.onsetTimeMs,
            features = analysis.features,
            expectedMidis = expected,
            detectedMidis = detectedMidis,
            missingMidis = missingMidis,
            extraMidis = extraMidis
        )
        if (decision == Decision.CORRECT) {
            softAcceptedForCurrentExpected = true
        }
        softCandidateExpected = null
        softCandidateCount = 0
        when (decision) {
            Decision.CORRECT -> beginCooldown(current.onsetSample, config.cooldownCorrectMs)
            Decision.WRONG -> {
                // A partial chord is a hint, not a fully wrong attempt; a long
                // wrong-note cooldown would block the next several notes in a fast
                // passage. Keep the full cooldown for a wholly wrong chord/note.
                val partialChord = expectedNotes.size > 1 &&
                    (
                        detectedMidis.any { it in expectedNotes } ||
                            hasPartialChordEvidence(analysis.scores)
                        )
                beginCooldown(
                    current.onsetSample,
                    if (partialChord) config.cooldownPartialChordMs else config.cooldownWrongMs
                )
            }
            Decision.NONE -> {
                cooldownUntilSample = 0L
                state = DetectorState.ARMED_IDLE
            }
        }
        // Keep the adaptive onset baseline across decisions. Clearing it after
        // every note made the engine miss onsets that a fresh detector sees
        // (Moonlight arpeggio at ~1.63 s); cooldown/refractory already prevent
        // re-reporting the same attack.
        if (state == DetectorState.COOLDOWN && ring.totalWritten >= cooldownUntilSample) {
            state = DetectorState.ARMED_IDLE
        }
        return event
    }

    private fun dropPendingAnalysis() {
        if (pending == null) return
        pending = null
        if (state == DetectorState.ANALYZING_W1 || state == DetectorState.ANALYZING_W2) {
            state = DetectorState.ARMED_IDLE
        }
    }

    private fun beginCooldown(onsetSample: Long, cooldownMs: Double) {
        // Cooldown protects against re-reporting the same attack, so it is measured
        // from the attack rather than from the decision. Analysis latency otherwise
        // pushes the cooldown past the next note in fast passages (Für Elise is
        // ~160-270 ms between attacks; a decision-time 150 ms cooldown misses them).
        cooldownUntilSample = onsetSample + config.msToSamples(cooldownMs)
        state = if (ring.totalWritten >= cooldownUntilSample) {
            DetectorState.ARMED_IDLE
        } else {
            DetectorState.COOLDOWN
        }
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
        softAcceptedForCurrentExpected = false
        softCandidateExpected = null
        softCandidateCount = 0
        softCandidateFirstPassSample = 0L
        softCheckNextSample = config.msToSamples(config.softCheckStartDelayMs).toLong()
        expectedActiveSinceSample = 0L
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

    private fun strongExpectedEvidence(analysis: FrameAnalysis?): Boolean {
        if (analysis == null) return false
        return expectedNotes.all { midi ->
            val score = analysis.scoreFor(midi) ?: return@all false
            score.coverage >= config.strongExpectedCoverageMin &&
                score.explained >= config.strongExpectedExplainedMin &&
                score.harmonicDb >= config.noteThresholdDb + config.strongExpectedBonusDb
        }
    }

    /**
     * Cooldown classification is deliberately more lenient than verification.
     * A ringing/decaying expected tone can pass the basic coverage and explained
     * gates while failing a stricter register/octave alias guard. The decision is
     * still WRONG, but the attempt is partial, so it must not trigger the long
     * whole-note cooldown and swallow the next notes in a fast passage.
     */
    internal fun hasPartialChordEvidence(scores: List<NoteScore>): Boolean {
        val explainedMin = config.chordExplainedMin(expectedNotes.size)
        return expectedNotes.any { midi ->
            val score = scores.firstOrNull { it.midi == midi } ?: return@any false
            score.harmonicDb >= config.noteThresholdDb &&
                score.coverage >= config.coverageMin &&
                score.explained >= explainedMin
        }
    }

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
