package com.keyvee.detector.note

import com.keyvee.detector.engine.DetectorConfig
import com.keyvee.detector.dsp.Db
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

data class CandidateScore(
    val midi: Int,
    val harmonicDb: Double,
    val coverage: Double,
    val explained: Double,
    val rank: Double,
    val assignedHarmonics: Int,
    val earlyCoverage: Double = 0.0
)

class HarmonicAssignment(private val config: DetectorConfig, private val model: HarmonicModel) {
    fun score(
        midi: Int,
        peaks: List<SpectralPeak>,
        totalPeakPower: Double,
        noiseAt: (Double) -> Double
    ): CandidateScore {
        val partials = model.partials(midi)
        val peakAssigned = BooleanArray(peaks.size)

        var totalWeight = 0.0
        var assignedWeight = 0.0
        var weightedExcess = 0.0
        var weightedNoise = 0.0
        var explainedPower = 0.0
        var assignedHarmonics = 0
        var earlyTotalWeight = 0.0
        var earlyAssignedWeight = 0.0

        for (partial in partials) {
            totalWeight += partial.weight
            if (partial.harmonic <= config.earlyHarmonics) earlyTotalWeight += partial.weight
            weightedNoise += partial.weight * noiseAt(partial.frequencyHz)

            val toleranceHz = partial.tolerance * partial.frequencyHz
            var closestIndex = -1
            var closestDistance = Double.POSITIVE_INFINITY
            for (index in peaks.indices) {
                if (peakAssigned[index]) continue
                val distance = abs(peaks[index].frequencyHz - partial.frequencyHz)
                if (distance <= toleranceHz && distance < closestDistance) {
                    closestDistance = distance
                    closestIndex = index
                }
            }

            if (closestIndex >= 0) {
                peakAssigned[closestIndex] = true
                val peakPower = peaks[closestIndex].power
                assignedWeight += partial.weight
                if (partial.harmonic <= config.earlyHarmonics) {
                    earlyAssignedWeight += partial.weight
                }
                weightedExcess += partial.weight * peakPower
                explainedPower += peakPower
                assignedHarmonics++
            }
        }

        val harmonicDb = 10.0 * log10(
            (weightedExcess + Db.EPS) / (weightedNoise + Db.EPS)
        )
        val coverage = if (totalWeight > 0.0) assignedWeight / totalWeight else 0.0
        val earlyCoverage = if (earlyTotalWeight > 0.0) {
            earlyAssignedWeight / earlyTotalWeight
        } else {
            coverage
        }

        val totalPower = max(0.0, totalPeakPower)
        val explainedPowerClamped = explainedPower.coerceIn(0.0, totalPower)
        val explained = if (totalPower > 0.0) {
            (explainedPowerClamped / totalPower).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val unexplainedPower = max(0.0, totalPower - explainedPowerClamped)
        val explainedDb = 10.0 * log10(
            (explainedPowerClamped + Db.EPS) / (unexplainedPower + Db.EPS)
        )
        // Coverage is not just a decision gate: an octave-down candidate can explain
        // almost all peak energy (all upper harmonics belong to its series) while
        // missing its own odd low harmonics. Without a coverage term, explained energy
        // alone ranks that candidate above the true note.
        val rank = explainedDb +
            config.rankSnrWeight * harmonicDb +
            config.rankCoverageWeight * coverage

        return CandidateScore(
            midi = midi,
            harmonicDb = harmonicDb,
            coverage = coverage,
            explained = explained,
            rank = rank,
            assignedHarmonics = assignedHarmonics,
            earlyCoverage = earlyCoverage
        )
    }
}
