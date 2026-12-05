package com.keyvee.detector.note

import com.keyvee.detector.engine.DetectorConfig
import com.keyvee.detector.engine.FrameFeatures
import com.keyvee.detector.engine.NoteScore
import com.keyvee.detector.dsp.Db
import com.keyvee.detector.dsp.Fft
import com.keyvee.detector.dsp.Spectrum
import com.keyvee.detector.dsp.Window
import com.keyvee.detector.dsp.WindowType
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

class CandidateScorer(private val config: DetectorConfig) {
    private val model = HarmonicModel(config)
    private val workspaces: Map<Int, Workspace> = buildMap {
        put(config.noteFrameHigh, Workspace(config.noteFrameHigh))
        put(config.noteFrameLow, Workspace(config.noteFrameLow))
    }

    fun reset() {
        workspaces.values.forEach { it.clear() }
    }

    /**
     * Analyze one post-onset window and its pre-onset reference window.
     * [reference] must contain at least [noteLength] samples starting at [referenceOffset];
     * all-zero reference means "no reference" (D = P).
     */
    fun analyze(
        note: FloatArray,
        noteOffset: Int,
        noteLength: Int,
        reference: FloatArray,
        referenceOffset: Int,
        expectedMidi: Int,
        noiseTracker: NoiseFloorTracker,
        rmsDb: Double,
        onsetFlux: Double,
        freezeNoise: Boolean
    ): FrameAnalysis = analyze(
        note = note,
        noteOffset = noteOffset,
        noteLength = noteLength,
        reference = reference,
        referenceOffset = referenceOffset,
        expectedMidis = intArrayOf(expectedMidi),
        noiseTracker = noiseTracker,
        rmsDb = rmsDb,
        onsetFlux = onsetFlux,
        freezeNoise = freezeNoise
    )

    /**
     * Score the union of candidate windows around every expected note.
     *
     * The frame size follows the lowest expected note so bass chord tones keep
     * the long window. Scores still describe every candidate independently; the
     * verifier decides which of them actually passed the per-note gates.
     */
    fun analyze(
        note: FloatArray,
        noteOffset: Int,
        noteLength: Int,
        reference: FloatArray,
        referenceOffset: Int,
        expectedMidis: IntArray,
        noiseTracker: NoiseFloorTracker,
        rmsDb: Double,
        onsetFlux: Double,
        freezeNoise: Boolean
    ): FrameAnalysis {
        val expected = normalizeExpected(expectedMidis)
        val primary = expected.first()
        val frameSize = model.noteFrameSize(expected.toIntArray())
        require(noteLength == frameSize) {
            "noteLength $noteLength does not match configured frame size $frameSize for MIDI $primary"
        }
        val workspace = requireNotNull(workspaces[frameSize]) {
            "no scratch workspace for frame size $frameSize"
        }

        Window.apply(note, noteOffset, frameSize, workspace.window, workspace.noteReal)
        Window.apply(reference, referenceOffset, frameSize, workspace.window, workspace.referenceReal)
        workspace.noteImag.fill(0.0)
        workspace.referenceImag.fill(0.0)

        workspace.fft.forward(workspace.noteReal, workspace.noteImag)
        Spectrum.power(workspace.noteReal, workspace.noteImag, workspace.notePower)

        workspace.fft.forward(workspace.referenceReal, workspace.referenceImag)
        Spectrum.power(workspace.referenceReal, workspace.referenceImag, workspace.referencePower)

        val referenceRmsDb = Db.powerToDb(meanPower(reference, referenceOffset, frameSize))
        // Initialize the floor once from the first genuinely quiet pre-onset reference,
        // then freeze it for the session. Updating from later references is unsafe: a
        // decaying previous note can have low overall RMS but strong residual partials,
        // which raises the per-bin floor and hides the next note's harmonics. Per-device
        // calibration (D8) is the correct way to adapt to a changing room.
        // If the first reference is loud (late onset estimate or no lead-in silence),
        // leave the floor at zero and wait for a genuinely quiet reference.
        val quietReference = referenceRmsDb < config.rmsGateDb + 10.0
        if (!noiseTracker.isInitialized && quietReference) {
            noiseTracker.update(workspace.referencePower, referenceRmsDb, frozen = false)
        }
        noiseTracker.update(workspace.notePower, rmsDb, frozen = freezeNoise)

        for (bin in workspace.excessPower.indices) {
            workspace.excessPower[bin] = max(
                0.0,
                workspace.notePower[bin] - workspace.referencePower[bin]
            )
        }

        val peaks = workspace.peakExtractor.extract(workspace.excessPower, noiseTracker)
        var totalPeakPower = 0.0
        for (peak in peaks) totalPeakPower += peak.power

        val noiseAt: (Double) -> Double = { frequencyHz ->
            noiseTracker.noiseAt(frequencyHz)
        }

        val scores = ArrayList<NoteScore>()
        val candidateSet = sortedSetOf<Int>()
        for (expectedMidi in expected) {
            model.candidates(expectedMidi).forEach { candidateSet.add(it) }
        }
        // A high monophonic melody note over bass accompaniment cannot be
        // verified if the lower note is outside the +/-12 attribution set. Add
        // low probes so the verifier can see that the expected high note covers
        // its series while a lower note is also sounding. Probes are only scored,
        // never used for wrong-note attribution.
        if (expected.size == 1) {
            val expectedMidi = expected.first()
            for (offset in config.accompanimentProbeMinSemitones..config.accompanimentProbeMaxSemitones) {
                val probe = expectedMidi - offset
                if (probe in config.minMidi..config.maxMidi) candidateSet.add(probe)
            }
        }
        val candidates = candidateSet.toList()
        for (midi in candidates) {
            val candidate = workspace.assignment.score(
                midi = midi,
                peaks = peaks,
                totalPeakPower = totalPeakPower,
                noiseAt = noiseAt
            )
            scores += NoteScore(
                midi = candidate.midi,
                harmonicDb = candidate.harmonicDb,
                coverage = candidate.coverage,
                explained = candidate.explained,
                rank = candidate.rank,
                earlyCoverage = candidate.earlyCoverage
            )
        }

        val best = chooseBest(scores, expected)
        val expectedScore = scores.first { it.midi == primary }
        val secondRank = scores
            .asSequence()
            .map { it.rank }
            .filter { it < best.rank - RANK_TIE_EPSILON }
            .maxOrNull()
            ?: best.rank

        val meanNoiseFloor = noiseTracker.floor.sum() / noiseTracker.floor.size
        val features = FrameFeatures(
            frameSize = frameSize,
            rmsDb = rmsDb,
            noiseFloorDb = 10.0 * log10(meanNoiseFloor + Db.EPS),
            onsetFlux = onsetFlux,
            expectedScoreDb = expectedScore.harmonicDb,
            bestScoreDb = best.harmonicDb,
            expectedCoverage = expectedScore.coverage,
            bestCoverage = best.coverage,
            expectedExplained = expectedScore.explained,
            bestExplained = best.explained,
            expectedRank = expectedScore.rank,
            bestRank = best.rank,
            tuningCents = config.tuningCents,
            inharmonicityB = config.inharmonicityB,
            expectedMidis = expected
        )

        return FrameAnalysis(
            expectedMidis = expected,
            scores = scores,
            bestMidi = best.midi,
            bestRank = best.rank,
            secondRank = secondRank,
            features = features
        )
    }

    private fun normalizeExpected(expectedMidis: IntArray): List<Int> {
        require(expectedMidis.isNotEmpty()) { "expectedMidis must not be empty" }
        val expected = expectedMidis.sorted().distinct()
        require(expected.size <= config.maxExpectedNotes) {
            "expectedMidis has ${expected.size} unique notes, limit is ${config.maxExpectedNotes}"
        }
        return expected
    }

    private fun chooseBest(scores: List<NoteScore>, expectedMidis: List<Int>): NoteScore {
        require(scores.isNotEmpty()) { "candidate score list must not be empty" }

        var best = scores.first()
        for (score in scores) {
            val rankDelta = score.rank - best.rank
            if (rankDelta > RANK_TIE_EPSILON) {
                best = score
                continue
            }
            if (abs(rankDelta) <= RANK_TIE_EPSILON) {
                val scoreExpected = score.midi in expectedMidis
                val bestExpected = best.midi in expectedMidis
                if (scoreExpected && (!bestExpected || score.midi < best.midi)) {
                    best = score
                }
            }
        }
        return best
    }

    private fun meanPower(samples: FloatArray, offset: Int, length: Int): Double {
        if (length == 0) return 0.0
        var sum = 0.0
        for (index in offset until offset + length) {
            val sample = samples[index].toDouble()
            sum += sample * sample
        }
        return sum / length
    }

    private inner class Workspace(val frameSize: Int) {
        val window = Window.create(WindowType.HANN, frameSize)
        val fft = Fft(frameSize)
        val noteReal = DoubleArray(frameSize)
        val noteImag = DoubleArray(frameSize)
        val referenceReal = DoubleArray(frameSize)
        val referenceImag = DoubleArray(frameSize)
        val notePower = DoubleArray(frameSize / 2 + 1)
        val referencePower = DoubleArray(frameSize / 2 + 1)
        val excessPower = DoubleArray(frameSize / 2 + 1)
        val peakExtractor = PeakExtractor(config)
        val assignment = HarmonicAssignment(config, model)

        fun clear() {
            noteReal.fill(0.0)
            noteImag.fill(0.0)
            referenceReal.fill(0.0)
            referenceImag.fill(0.0)
            notePower.fill(0.0)
            referencePower.fill(0.0)
            excessPower.fill(0.0)
        }
    }

    private companion object {
        const val RANK_TIE_EPSILON = 1e-9
    }
}
