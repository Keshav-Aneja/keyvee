package com.keyvee.cli

import com.keyvee.detector.engine.DetectorConfig
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Explicit parameter setters keep the CLI usable without kotlin-reflect while
 * still covering every numeric DetectorConfig field.
 */
object ConfigSweep {
    private val intFields = setOf(
        "sampleRate",
        "onsetFrame",
        "onsetHop",
        "noteFrameHigh",
        "noteFrameLow",
        "lowNoteBoundaryMidi",
        "harmonics",
        "lowNoteHarmonics",
        "candidateRadius",
        "minMidi",
        "maxMidi",
        "onsetBandsPerOctave",
        "onsetDiffFrames",
        "onsetMedianFrames",
        "maxPeaks"
    )

    private val doubleFields = setOf(
        "inharmonicityB",
        "noteThresholdDb",
        "coverageMin",
        "explainedMin",
        "marginDb",
        "confidentMarginDb",
        "strongExpectedCoverageMin",
        "strongExpectedExplainedMin",
        "strongExpectedBonusDb",
        "clarityMin",
        "tuningCents",
        "inputGain",
        "rmsGateDb",
        "onsetRefractoryMs",
        "cooldownCorrectMs",
        "cooldownWrongMs",
        "settleMs",
        "windowLookbackMs",
        "referenceGapMs",
        "referenceWindowMs",
        "onsetMedianFactor",
        "onsetDelta",
        "onsetMinRmsRiseDb",
        "onsetMinHz",
        "onsetMaxHz",
        "peakFloorDb",
        "rankSnrWeight",
        "rankCoverageWeight",
        "noiseFallAlpha",
        "noiseRiseAlpha",
        "noiseBiasDb"
    )

    val parameterNames: List<String>
        get() = (intFields + doubleFields).sorted()

    fun requireKnown(parameter: String) {
        require(parameter in intFields || parameter in doubleFields) {
            "Unknown DetectorConfig parameter '$parameter'. " +
                "Known parameters: ${parameterNames.joinToString(", ")}"
        }
    }

    fun values(parameter: String, from: Double, to: Double, step: Double): List<Double> {
        requireKnown(parameter)
        require(step.isFinite() && step != 0.0) { "--step must be finite and non-zero" }
        require(from.isFinite() && to.isFinite()) { "--from and --to must be finite" }
        require(if (from <= to) step > 0 else step < 0) {
            "--step must move from --from toward --to"
        }

        val values = ArrayList<Double>()
        if (parameter in intFields) {
            require(from == from.roundToInt().toDouble()) { "--from must be an integer for $parameter" }
            require(to == to.roundToInt().toDouble()) { "--to must be an integer for $parameter" }
            require(step == step.roundToInt().toDouble()) { "--step must be an integer for $parameter" }
            val intStep = step.roundToInt()
            var value = from.roundToInt()
            val end = to.roundToInt()
            while (if (intStep > 0) value <= end else value >= end) {
                values += value.toDouble()
                value += intStep
            }
        } else {
            var value = from
            val tolerance = abs(step) * 1e-9 + 1e-12
            while (if (step > 0) value <= to + tolerance else value >= to - tolerance) {
                values += value
                value += step
            }
        }
        require(values.isNotEmpty()) { "Sweep produced no values" }
        return values
    }

    fun withValue(config: DetectorConfig, parameter: String, value: Double): DetectorConfig =
        when (parameter) {
            "sampleRate" -> config.copy(sampleRate = value.toInt())
            "onsetFrame" -> config.copy(onsetFrame = value.toInt())
            "onsetHop" -> config.copy(onsetHop = value.toInt())
            "noteFrameHigh" -> config.copy(noteFrameHigh = value.toInt())
            "noteFrameLow" -> config.copy(noteFrameLow = value.toInt())
            "lowNoteBoundaryMidi" -> config.copy(lowNoteBoundaryMidi = value.toInt())
            "harmonics" -> config.copy(harmonics = value.toInt())
            "lowNoteHarmonics" -> config.copy(lowNoteHarmonics = value.toInt())
            "candidateRadius" -> config.copy(candidateRadius = value.toInt())
            "minMidi" -> config.copy(minMidi = value.toInt())
            "maxMidi" -> config.copy(maxMidi = value.toInt())
            "onsetBandsPerOctave" -> config.copy(onsetBandsPerOctave = value.toInt())
            "onsetDiffFrames" -> config.copy(onsetDiffFrames = value.toInt())
            "onsetMedianFrames" -> config.copy(onsetMedianFrames = value.toInt())
            "maxPeaks" -> config.copy(maxPeaks = value.toInt())
            "inharmonicityB" -> config.copy(inharmonicityB = value)
            "noteThresholdDb" -> config.copy(noteThresholdDb = value)
            "coverageMin" -> config.copy(coverageMin = value)
            "explainedMin" -> config.copy(explainedMin = value)
            "marginDb" -> config.copy(marginDb = value)
            "confidentMarginDb" -> config.copy(confidentMarginDb = value)
            "strongExpectedCoverageMin" -> config.copy(strongExpectedCoverageMin = value)
            "strongExpectedExplainedMin" -> config.copy(strongExpectedExplainedMin = value)
            "strongExpectedBonusDb" -> config.copy(strongExpectedBonusDb = value)
            "clarityMin" -> config.copy(clarityMin = value)
            "tuningCents" -> config.copy(tuningCents = value)
            "inputGain" -> config.copy(inputGain = value)
            "rmsGateDb" -> config.copy(rmsGateDb = value)
            "onsetRefractoryMs" -> config.copy(onsetRefractoryMs = value)
            "cooldownCorrectMs" -> config.copy(cooldownCorrectMs = value)
            "cooldownWrongMs" -> config.copy(cooldownWrongMs = value)
            "settleMs" -> config.copy(settleMs = value)
            "windowLookbackMs" -> config.copy(windowLookbackMs = value)
            "referenceGapMs" -> config.copy(referenceGapMs = value)
            "referenceWindowMs" -> config.copy(referenceWindowMs = value)
            "onsetMedianFactor" -> config.copy(onsetMedianFactor = value)
            "onsetDelta" -> config.copy(onsetDelta = value)
            "onsetMinRmsRiseDb" -> config.copy(onsetMinRmsRiseDb = value)
            "onsetMinHz" -> config.copy(onsetMinHz = value)
            "onsetMaxHz" -> config.copy(onsetMaxHz = value)
            "peakFloorDb" -> config.copy(peakFloorDb = value)
            "rankSnrWeight" -> config.copy(rankSnrWeight = value)
            "rankCoverageWeight" -> config.copy(rankCoverageWeight = value)
            "noiseFallAlpha" -> config.copy(noiseFallAlpha = value)
            "noiseRiseAlpha" -> config.copy(noiseRiseAlpha = value)
            "noiseBiasDb" -> config.copy(noiseBiasDb = value)
            else -> error("Unhandled DetectorConfig parameter: $parameter")
        }
}
