package com.keyvee.cli

import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Deterministic additive-piano synthetic corpus described by plan section 9.1.
 */
object SyntheticCorpus {
    const val SAMPLE_RATE = 48_000
    const val DEFAULT_SEED = 42L

    val ALL_CASES: Set<String> = linkedSetOf(
        "scale",
        "chromatic",
        "repeats",
        "octaves",
        "fifths",
        "thirds",
        "chords",
        "wrong",
        "silence",
        "noise",
        "notes"
    )

    private val DYNAMICS = listOf("p", "mf", "f")
    private val CONDITION_CLEAN = "clean"
    private val CONDITION_NOISY = "noisy"
    private val CONDITION_SILENCE = "silence"
    private val CONDITION_NOISE = "noise"

    fun generate(
        outputDirectory: Path,
        cases: Set<String> = ALL_CASES,
        seed: Long = DEFAULT_SEED
    ): ManifestFile {
        val selected = cases.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        require(selected.isNotEmpty()) { "At least one synth case is required" }
        val unknown = selected - ALL_CASES
        require(unknown.isEmpty()) {
            "Unknown synth case(s): ${unknown.joinToString(", ")}. " +
                "Known cases: ${ALL_CASES.joinToString(", ")}"
        }

        Files.createDirectories(outputDirectory)
        Files.createDirectories(outputDirectory.resolve("audio"))
        val generator = Generator(outputDirectory, seed)

        if ("notes" in selected) generator.generateOneNoteClips()
        if ("scale" in selected) generator.generateMajorScale()
        if ("chromatic" in selected) generator.generateChromaticScale()
        if ("repeats" in selected) generator.generateRepeats()
        if ("octaves" in selected) generator.generatePairs("octaves", octavePairs())
        if ("fifths" in selected) generator.generatePairs("fifths", fifthPairs())
        if ("thirds" in selected) generator.generatePairs("thirds", majorThirdPairs())
        if ("chords" in selected) generator.generateChords()
        if ("wrong" in selected) generator.generateWrongNotes()
        if ("silence" in selected) generator.generateSilence()
        if ("noise" in selected) generator.generateNoise()

        val manifest = ManifestFile(
            version = 1,
            clips = generator.clips.sortedBy { it.id }
        )
        ManifestIo.write(outputDirectory.resolve("manifest.json"), manifest)
        return manifest
    }

    private class Generator(
        private val outputDirectory: Path,
        private val seed: Long
    ) {
        val clips = mutableListOf<ManifestClip>()

        fun generateOneNoteClips() {
            for (midi in 48..84) {
                for (dynamic in DYNAMICS) {
                    for (condition in listOf(CONDITION_CLEAN, CONDITION_NOISY)) {
                        val id = "note_${midi.toString().padStart(3, '0')}_${dynamic}_$condition"
                        val onsetMs = 300.0
                        addClip(
                            id = id,
                            condition = condition,
                            dynamic = dynamic,
                            kind = "note",
                            durationMs = 1_500.0,
                            steps = listOf(step(midi, midi, onsetMs))
                        ) { samples, clipSeed ->
                            addNote(
                                samples = samples,
                                onsetMs = onsetMs,
                                midi = midi,
                                dynamic = dynamic,
                                seed = mixSeed(clipSeed, midi.toLong(), 1L)
                            )
                        }
                    }
                }
            }
        }

        fun generateMajorScale() {
            val notes = listOf(60, 62, 64, 65, 67, 69, 71, 72)
            val onsets = notes.indices.map { 300.0 + it * 600.0 }
            addSequence(
                id = "scale_major_c4",
                kind = "scale",
                notes = notes,
                onsets = onsets,
                durationMs = onsets.last() + 1_100.0
            )
        }

        fun generateChromaticScale() {
            val notes = (60..72).toList()
            val onsets = notes.indices.map { 300.0 + it * 500.0 }
            addSequence(
                id = "chromatic_c4_c5",
                kind = "scale",
                notes = notes,
                onsets = onsets,
                durationMs = onsets.last() + 1_000.0
            )
        }

        fun generateRepeats() {
            for (spacingMs in listOf(300, 600, 1_000)) {
                val onsets = (0..3).map { 300.0 + it * spacingMs }
                addSequence(
                    id = "repeats_c4_${spacingMs}ms",
                    kind = "repeats",
                    notes = List(4) { 60 },
                    onsets = onsets,
                    durationMs = onsets.last() + 1_200.0
                )
            }
        }

        fun generatePairs(kind: String, pairs: List<Pair<Int, Int>>) {
            for ((lower, upper) in pairs) {
                val onsets = listOf(300.0, 1_100.0)
                addSequence(
                    id = "${kind}_${lower}_${upper}",
                    kind = kind,
                    notes = listOf(lower, upper),
                    onsets = onsets,
                    durationMs = 2_300.0
                )
            }
        }

        fun generateWrongNotes() {
            val onsets = listOf(300.0, 1_200.0, 2_100.0)
            val expected = 60
            val played = listOf(61, 62, 59) // +1, +2, -1
            addSequence(
                id = "wrong_c4_plus1_plus2_minus1",
                kind = "wrong",
                notes = played,
                onsets = onsets,
                durationMs = 3_400.0,
                expected = List(3) { expected }
            )
        }

        fun generateChords() {
            val chords = listOf(
                ChordSpec("c_major", listOf(60, 64, 67), "mf"),
                ChordSpec("a_minor", listOf(57, 60, 64), "mf"),
                ChordSpec("g_major", listOf(55, 59, 62), "mf"),
                ChordSpec("f_major", listOf(53, 57, 60), "mf"),
                ChordSpec("d_minor", listOf(50, 53, 57), "mf"),
                ChordSpec("e_major", listOf(52, 56, 59), "mf"),
                ChordSpec("c3_major", listOf(48, 52, 55), "mf"),
                ChordSpec("c5_major", listOf(72, 76, 79), "mf"),
                ChordSpec("open_fifth", listOf(48, 55), "mf"),
                ChordSpec("octave", listOf(48, 60), "mf"),
                ChordSpec("c_major", listOf(60, 64, 67), "p"),
                ChordSpec("c_major", listOf(60, 64, 67), "f"),
                ChordSpec("g_major", listOf(55, 59, 62), "p"),
                ChordSpec("g_major", listOf(55, 59, 62), "f"),
                ChordSpec("d_minor", listOf(50, 53, 57), "mf", CONDITION_NOISY)
            )
            for (chord in chords) {
                addChord(chord)
            }
        }

        private fun addChord(chord: ChordSpec) {
            val midis = chord.midis
            addClip(
                id = "chord_${chord.name}_${chord.dynamic}_${chord.condition}",
                condition = chord.condition,
                dynamic = chord.dynamic,
                kind = "chords",
                durationMs = CHORD_CLIP_MS,
                steps = listOf(chordStep(midis, midis, CHORD_ONSET_MS))
            ) { samples, clipSeed ->
                for ((index, midi) in midis.withIndex()) {
                    addNote(
                        samples = samples,
                        onsetMs = CHORD_ONSET_MS,
                        midi = midi,
                        dynamic = chord.dynamic,
                        seed = mixSeed(clipSeed, index.toLong(), midi.toLong()),
                        durationMs = CHORD_DURATION_MS,
                        amplitudeJitterDb = 0.0,
                        randomizePhase = false,
                        harmonicCount = CHORD_HARMONICS,
                        harmonicExponent = CHORD_HARMONIC_EXPONENT
                    )
                }
            }
        }

        fun generateSilence() {
            addClip(
                id = "silence_2s",
                condition = CONDITION_SILENCE,
                dynamic = "mf",
                kind = "silence",
                durationMs = 2_000.0,
                steps = listOf(step(60, 60, 100.0))
            ) { _, _ -> }
        }

        fun generateNoise() {
            addClip(
                id = "noise_only_2s",
                condition = CONDITION_NOISE,
                dynamic = "mf",
                kind = "noise",
                durationMs = 2_000.0,
                steps = listOf(step(60, 60, 100.0))
            ) { samples, _ -> }
        }

        private fun addSequence(
            id: String,
            kind: String,
            notes: List<Int>,
            onsets: List<Double>,
            durationMs: Double,
            expected: List<Int> = notes
        ) {
            require(notes.size == onsets.size && notes.size == expected.size)
            addClip(
                id = id,
                condition = CONDITION_CLEAN,
                dynamic = "mf",
                kind = kind,
                durationMs = durationMs,
                steps = notes.indices.map { step(expected[it], notes[it], onsets[it]) }
            ) { samples, clipSeed ->
                val durations = notes.indices.map { index ->
                    if (index == notes.lastIndex) {
                        900.0
                    } else {
                        max(200.0, onsets[index + 1] - onsets[index] - 120.0)
                    }
                }
                for (index in notes.indices) {
                    addNote(
                        samples = samples,
                        onsetMs = onsets[index],
                        midi = notes[index],
                        dynamic = "mf",
                        seed = mixSeed(clipSeed, index.toLong(), notes[index].toLong()),
                        durationMs = durations[index]
                    )
                }
            }
        }

        private fun addClip(
            id: String,
            condition: String,
            dynamic: String,
            kind: String,
            durationMs: Double,
            steps: List<ManifestStep>,
            render: (FloatArray, Long) -> Unit
        ) {
            val sampleCount = max(1, (durationMs * SAMPLE_RATE / 1_000.0).roundToInt())
            val samples = FloatArray(sampleCount)
            val clipSeed = mixSeed(seed, stableHash(id), 0x5eedL)
            render(samples, clipSeed)

            when (condition) {
                CONDITION_NOISY ->
                    addWhiteNoise(samples, mixSeed(clipSeed, 11L), rms = 0.0015)

                CONDITION_NOISE ->
                    addWhiteNoise(samples, mixSeed(clipSeed, 12L), rms = 0.012)
            }

            WavIo.limitPeak(samples)
            val relativePath = "audio/$id.wav"
            WavIo.write(
                outputDirectory.resolve(relativePath),
                WavData(SAMPLE_RATE, samples)
            )
            clips += ManifestClip(
                id = id,
                path = relativePath,
                condition = condition,
                dynamics = dynamic,
                kind = kind,
                steps = steps
            )
        }
    }

    private fun addNote(
        samples: FloatArray,
        onsetMs: Double,
        midi: Int,
        dynamic: String,
        seed: Long,
        durationMs: Double = 1_000.0,
        amplitudeJitterDb: Double = 3.0,
        randomizePhase: Boolean = true,
        harmonicCount: Int = 20,
        harmonicExponent: Double = 0.8
    ) {
        val onsetSample = (onsetMs * SAMPLE_RATE / 1_000.0).roundToInt()
        if (onsetSample >= samples.size) return
        val noteSampleCount = minOf(
            samples.size - onsetSample,
            max(1, (durationMs * SAMPLE_RATE / 1_000.0).roundToInt())
        )
        if (noteSampleCount <= 0) return

        val note = FloatArray(noteSampleCount)
        val f0 = 440.0 * Math.pow(2.0, (midi - 69) / 12.0)
        val inharmonicity = 5e-4
        val random = Random(seed)
        val attackSamples = max(1, (0.005 * SAMPLE_RATE).roundToInt())
        val releaseSamples = minOf(noteSampleCount / 4, max(1, (0.03 * SAMPLE_RATE).roundToInt()))
        val peakLevel = when (dynamic) {
            "p" -> 0.09
            "f" -> 0.65
            else -> 0.28
        }
        val baseTau = when (dynamic) {
            "p" -> 1.05
            "f" -> 1.70
            else -> 1.40
        }

        for (harmonic in 1..harmonicCount) {
            val frequency = harmonic * f0 * sqrt(1.0 + inharmonicity * harmonic * harmonic)
            if (frequency >= SAMPLE_RATE / 2.0) continue

            val randomDb = if (amplitudeJitterDb > 0.0) {
                random.nextDouble(-amplitudeJitterDb, amplitudeJitterDb)
            } else {
                0.0
            }
            val amplitude = Math.pow(harmonic.toDouble(), -harmonicExponent) *
                Math.pow(10.0, randomDb / 20.0)
            val phase = if (randomizePhase) random.nextDouble(0.0, 2.0 * PI) else 0.0
            val tau = baseTau / (1.0 + 0.28 * (harmonic - 1))
            val decayStep = exp(-1.0 / (tau * SAMPLE_RATE))
            val omega = 2.0 * PI * frequency / SAMPLE_RATE
            val sinStep = sin(omega)
            val cosStep = cos(omega)
            var sinPhase = sin(phase)
            var cosPhase = cos(phase)
            var decay = 1.0

            for (n in 0 until noteSampleCount) {
                val attack = if (n < attackSamples) {
                    0.5 - 0.5 * cos(PI * n / attackSamples)
                } else {
                    1.0
                }
                val release = if (n >= noteSampleCount - releaseSamples) {
                    val position = (n - (noteSampleCount - releaseSamples)).toDouble() /
                        releaseSamples.coerceAtLeast(1)
                    0.5 + 0.5 * cos(PI * position)
                } else {
                    1.0
                }
                note[n] += (amplitude * attack * release * decay * sinPhase).toFloat()

                val nextSin = sinPhase * cosStep + cosPhase * sinStep
                cosPhase = cosPhase * cosStep - sinPhase * sinStep
                sinPhase = nextSin
                decay *= decayStep
            }
        }

        var peak = 0f
        for (sample in note) {
            val magnitude = abs(sample)
            if (magnitude > peak) peak = magnitude
        }
        if (peak <= 0f) return
        val scale = (peakLevel / peak).toFloat()
        for (n in note.indices) note[n] *= scale
        for (n in note.indices) samples[onsetSample + n] += note[n]
    }

    private fun addWhiteNoise(samples: FloatArray, seed: Long, rms: Double) {
        if (samples.isEmpty()) return
        val random = Random(seed)
        val noise = FloatArray(samples.size)
        var energy = 0.0
        for (i in noise.indices) {
            val value = random.nextDouble(-1.0, 1.0)
            noise[i] = value.toFloat()
            energy += value * value
        }
        val currentRms = sqrt(energy / noise.size)
        if (currentRms <= 0.0) return
        val scale = (rms / currentRms).toFloat()
        for (i in samples.indices) samples[i] += noise[i] * scale
    }

    private fun step(expected: Int, label: Int, onsetMs: Double): ManifestStep =
        ManifestStep(expectedMidi = expected, labelMidi = label, onsetMs = onsetMs)

    private class ChordSpec(
        val name: String,
        notes: List<Int>,
        val dynamic: String,
        val condition: String = CONDITION_CLEAN
    ) {
        val midis: List<Int> = notes.sorted().distinct()

        init {
            require(this.midis.size >= 2) { "Chord $name must contain at least two notes" }
        }
    }

    private fun chordStep(expected: List<Int>, label: List<Int>, onsetMs: Double): ManifestStep {
        val expectedNotes = expected.sorted().distinct()
        val labelNotes = label.sorted().distinct()
        require(expectedNotes.isNotEmpty()) { "Chord expected notes must not be empty" }
        require(labelNotes.isNotEmpty()) { "Chord label notes must not be empty" }
        return ManifestStep(
            expectedMidi = expectedNotes.first(),
            labelMidi = labelNotes.first(),
            expectedMidis = expectedNotes,
            labelMidis = labelNotes,
            onsetMs = onsetMs
        )
    }

    private const val CHORD_ONSET_MS = 300.0
    private const val CHORD_DURATION_MS = 1_400.0
    private const val CHORD_CLIP_MS = 1_800.0
    private const val CHORD_HARMONICS = 20
    private const val CHORD_HARMONIC_EXPONENT = 0.8

    private fun octavePairs(): List<Pair<Int, Int>> = listOf(
        48 to 60,
        60 to 72,
        72 to 84
    )

    private fun fifthPairs(): List<Pair<Int, Int>> = listOf(
        60 to 67,
        62 to 69,
        64 to 71
    )

    private fun majorThirdPairs(): List<Pair<Int, Int>> = listOf(
        60 to 64,
        62 to 66,
        64 to 68
    )

    private fun stableHash(value: String): Long {
        var hash = -0x340d631b7bdddcdbL
        for (char in value) {
            hash = hash xor char.code.toLong()
            hash *= 0x100000001b3L
        }
        return hash
    }

    private fun mixSeed(base: Long, vararg values: Long): Long {
        var result = base xor 0x9e3779b97f4a7c15uL.toLong()
        for (value in values) {
            result = result xor value
            result *= 0xbf58476d1ce4e5b9uL.toLong()
            result = result xor (result ushr 27)
            result *= 0x94d049bb133111ebuL.toLong()
            result = result xor (result ushr 31)
        }
        return result
    }
}
