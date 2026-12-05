package com.keyvee.detector.note

import com.keyvee.detector.engine.DetectorConfig
import com.keyvee.detector.dsp.Db
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class HarmonicPartial(
    val harmonic: Int,
    val frequencyHz: Double,
    /** Relative frequency tolerance around this partial. */
    val tolerance: Double,
    val weight: Double
)

class HarmonicModel(private val config: DetectorConfig) {
    /** Expected +/- candidateRadius, clamped to the MIDI range, deduplicated, ascending. */
    fun candidates(expectedMidi: Int): IntArray {
        val first = max(config.minMidi, expectedMidi - config.candidateRadius)
        val last = min(config.maxMidi, expectedMidi + config.candidateRadius)
        if (first > last) return IntArray(0)
        return IntArray(last - first + 1) { first + it }
    }

    fun noteFrameSize(expectedMidi: Int): Int {
        return config.noteFrameSize(expectedMidi)
    }

    fun noteFrameSize(expectedMidis: IntArray): Int {
        return config.noteFrameSize(expectedMidis)
    }

    fun harmonicCount(midi: Int): Int {
        return config.harmonicsFor(midi)
    }

    fun partials(midi: Int): List<HarmonicPartial> {
        val f0 = Db.midiToHz(midi, config.tuningCents)
        val inharmonicity = config.inharmonicityB
        val maxFrequency = 0.45 * config.sampleRate
        val taperStart = 0.40 * config.sampleRate
        val partials = ArrayList<HarmonicPartial>(harmonicCount(midi))

        for (harmonic in 1..harmonicCount(midi)) {
            val harmonicSquared = harmonic.toDouble() * harmonic
            val frequency = harmonic * f0 * sqrt(1.0 + inharmonicity * harmonicSquared)
            if (frequency > maxFrequency) continue

            val taper = when {
                frequency <= taperStart -> 1.0
                frequency >= maxFrequency -> 0.0
                else -> (maxFrequency - frequency) / (maxFrequency - taperStart)
            }
            val weight = (1.0 / sqrt(harmonic.toDouble())) * taper
            val tolerance = max(0.02, 0.75 * inharmonicity * harmonicSquared)

            partials += HarmonicPartial(
                harmonic = harmonic,
                frequencyHz = frequency,
                tolerance = tolerance,
                weight = weight
            )
        }
        return partials
    }
}
