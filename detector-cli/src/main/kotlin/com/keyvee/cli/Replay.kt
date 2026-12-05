package com.keyvee.cli

import com.keyvee.detector.engine.Decision
import com.keyvee.detector.engine.DetectionEvent
import com.keyvee.detector.engine.DetectorConfig
import com.keyvee.detector.engine.DetectorEngine
import kotlin.math.abs

data class StepOutcome(
    val stepIndex: Int,
    val step: ManifestStep,
    val event: DetectionEvent?
)

data class ReplayResult(
    val events: List<DetectionEvent>,
    val outcomes: List<StepOutcome>,
    val audioDurationMs: Double
)

/**
 * Drives the streaming engine from a WAV file using the same block size and
 * timestamp convention as the Android capture path.
 */
object Replay {
    const val BLOCK_SIZE = 512
    private const val ASSIGNMENT_TOLERANCE_MS = 25.0

    fun replay(
        wav: WavData,
        steps: List<ManifestStep>,
        config: DetectorConfig = DetectorConfig()
    ): ReplayResult {
        require(wav.sampleRate == config.sampleRate) {
            "WAV sample rate ${wav.sampleRate} does not match detector rate ${config.sampleRate}"
        }

        val engine = DetectorEngine(config)
        engine.reset()

        val ordered = steps.withIndex()
            .sortedWith(compareBy({ it.value.onsetMs }, { it.index }))
            .map { IndexedStep(it.index, it.value) }
        val initial = ordered.firstOrNull()
        engine.setExpected(initial?.step?.expectedNotes() ?: intArrayOf(60))
        engine.setArmed(true)

        var nextStep = if (initial == null) 0 else 1
        var samplePosition = 0
        val events = ArrayList<DetectionEvent>()

        while (samplePosition < wav.samples.size) {
            while (
                nextStep < ordered.size &&
                onsetSample(ordered[nextStep].step, wav.sampleRate) <= samplePosition
            ) {
                engine.setExpected(ordered[nextStep].step.expectedNotes())
                nextStep++
            }

            var blockLength = minOf(BLOCK_SIZE, wav.samples.size - samplePosition)
            if (nextStep < ordered.size) {
                val boundary = onsetSample(ordered[nextStep].step, wav.sampleRate)
                val untilBoundary = boundary - samplePosition
                if (untilBoundary in 1 until blockLength) {
                    blockLength = untilBoundary
                }
            }

            val tNanos = Math.round(samplePosition * 1_000_000_000.0 / wav.sampleRate)
            events += engine.process(
                block = wav.samples,
                offset = samplePosition,
                length = blockLength,
                tNanos = tNanos
            )
            samplePosition += blockLength
        }

        val acceptedByStep = assignNonNoneEvents(ordered, events)
        val outcomes = steps.mapIndexed { index, step ->
            StepOutcome(index, step, acceptedByStep[index])
        }
        return ReplayResult(
            events = events,
            outcomes = outcomes,
            audioDurationMs = wav.samples.size * 1_000.0 / wav.sampleRate
        )
    }

    private data class IndexedStep(
        val originalIndex: Int,
        val step: ManifestStep
    )

    private fun onsetSample(step: ManifestStep, sampleRate: Int): Int =
        Math.round(step.onsetMs * sampleRate / 1_000.0).toInt()

    private fun assignNonNoneEvents(
        orderedSteps: List<IndexedStep>,
        events: List<DetectionEvent>
    ): Map<Int, DetectionEvent> {
        if (orderedSteps.isEmpty()) return emptyMap()
        val assigned = HashMap<Int, DetectionEvent>()

        for (event in events) {
            if (event.decision == Decision.NONE) continue
            val latestBeforeOnset = orderedSteps
                .filter { it.step.onsetMs <= event.onsetTimeMs + ASSIGNMENT_TOLERANCE_MS }
                .maxByOrNull { it.step.onsetMs }
            val target = latestBeforeOnset
                ?: orderedSteps
                    .filter { it.step.onsetMs <= event.decisionTimeMs + ASSIGNMENT_TOLERANCE_MS }
                    .maxByOrNull { it.step.onsetMs }
                ?: orderedSteps.minByOrNull { abs(it.step.onsetMs - event.onsetTimeMs) }
                ?: continue

            // A second non-NONE event belongs to the same step; first one wins.
            if (target.originalIndex in assigned) continue
            assigned[target.originalIndex] = event
        }
        return assigned
    }
}
