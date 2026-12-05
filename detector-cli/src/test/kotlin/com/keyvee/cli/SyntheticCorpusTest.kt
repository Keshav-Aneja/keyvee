package com.keyvee.cli

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class SyntheticCorpusTest {
    @TempDir
    lateinit var tempDir: Path

    private val requiredChords = listOf(
        listOf(60, 64, 67), // C major
        listOf(57, 60, 64), // A minor
        listOf(55, 59, 62), // G major
        listOf(53, 57, 60), // F major
        listOf(50, 53, 57), // D minor
        listOf(52, 56, 59), // E major
        listOf(48, 52, 55), // C3 major
        listOf(72, 76, 79), // C5 major
        listOf(48, 55), // open fifth
        listOf(48, 60) // octave
    )

    @Test
    fun `wrong and silence cases emit schema-valid deterministic corpus`() {
        val firstDir = tempDir.resolve("first")
        val secondDir = tempDir.resolve("second")

        val firstManifest = SyntheticCorpus.generate(
            firstDir,
            cases = setOf("wrong", "silence"),
            seed = 7L
        )
        SyntheticCorpus.generate(
            secondDir,
            cases = setOf("wrong", "silence"),
            seed = 7L
        )

        val parsed = ManifestIo.read(firstDir.resolve("manifest.json"))
        assertEquals(firstManifest, parsed)
        assertEquals(2, parsed.clips.size)
        val wrong = parsed.clips.single { it.kind == "wrong" }
        assertEquals("clean", wrong.condition)
        assertEquals("mf", wrong.dynamics)
        assertEquals(listOf(60, 60, 60), wrong.steps.map { it.expectedMidi })
        assertEquals(listOf(61, 62, 59), wrong.steps.map { it.labelMidi })
        assertEquals(listOf(300.0, 1_200.0, 2_100.0), wrong.steps.map { it.onsetMs })

        val silence = parsed.clips.single { it.kind == "silence" }
        assertEquals("silence", silence.condition)
        val silenceInfo = WavIo.info(firstDir.resolve(silence.path))
        assertEquals(48_000, silenceInfo.sampleRate)
        assertEquals(1, silenceInfo.channels)
        assertEquals(2.0, silenceInfo.durationSeconds, 1e-9)

        val firstManifestBytes = Files.readAllBytes(firstDir.resolve("manifest.json"))
        val secondManifestBytes = Files.readAllBytes(secondDir.resolve("manifest.json"))
        assertArrayEquals(firstManifestBytes, secondManifestBytes)
        for (clip in parsed.clips) {
            assertTrue(Files.isRegularFile(firstDir.resolve(clip.path)))
            assertArrayEquals(
                Files.readAllBytes(firstDir.resolve(clip.path)),
                Files.readAllBytes(secondDir.resolve(clip.path))
            )
        }
    }

    @Test
    fun `chords case emits complete sorted and deterministic chord steps`() {
        assertTrue("chords" in SyntheticCorpus.ALL_CASES)

        val firstDir = tempDir.resolve("chords-first")
        val secondDir = tempDir.resolve("chords-second")
        val firstManifest = SyntheticCorpus.generate(
            firstDir,
            cases = setOf("chords"),
            seed = 123L
        )
        SyntheticCorpus.generate(
            secondDir,
            cases = setOf("chords"),
            seed = 123L
        )

        val parsed = ManifestIo.read(firstDir.resolve("manifest.json"))
        assertEquals(firstManifest, parsed)
        assertTrue(parsed.clips.isNotEmpty(), "chords case must emit clips")
        assertTrue(parsed.clips.size < 40, "chord corpus must stay small: ${parsed.clips.size} clips")

        val chordClips = parsed.clips.filter { it.kind == "chords" }
        assertEquals(parsed.clips.size, chordClips.size, "chords case must emit only chord clips")

        val expectedSets = chordClips
            .flatMap { clip -> clip.steps.map { step -> step.expectedMidis } }
            .toSet()
        assertTrue(
            expectedSets.containsAll(requiredChords),
            "missing chord sets: ${requiredChords.filterNot(expectedSets::contains)}"
        )

        for (clip in chordClips) {
            assertEquals(1, clip.steps.size, "clip ${clip.id} must render one simultaneous chord")
            val step = clip.steps.single()
            assertEquals(300.0, step.onsetMs, 1e-9, "clip ${clip.id} onset")
            assertTrue(step.expectedMidis.size >= 2, "clip ${clip.id} must be polyphonic")
            assertEquals(
                step.expectedMidis.sorted().distinct(),
                step.expectedMidis,
                "clip ${clip.id} expectedMidis must be sorted and unique"
            )
            assertEquals(
                step.labelMidis.sorted().distinct(),
                step.labelMidis,
                "clip ${clip.id} labelMidis must be sorted and unique"
            )
            assertEquals(
                step.expectedMidis,
                step.labelMidis,
                "clip ${clip.id} is a positive attempt"
            )
            assertEquals(
                step.expectedMidis.first(),
                step.expectedMidi,
                "clip ${clip.id} scalar expectedMidi must be the lowest note"
            )
            assertEquals(
                step.labelMidis.first(),
                step.labelMidi,
                "clip ${clip.id} scalar labelMidi must be the lowest note"
            )
            assertTrue(
                step.expectedMidis.all { it in 0..127 },
                "clip ${clip.id} has an out-of-range midi: ${step.expectedMidis}"
            )

            val info = WavIo.info(firstDir.resolve(clip.path))
            assertEquals(SyntheticCorpus.SAMPLE_RATE, info.sampleRate)
            assertTrue(
                info.durationSeconds >= 1.7,
                "clip ${clip.id} is too short for a 1400 ms chord: ${info.durationSeconds}s"
            )
        }

        val mfSets = chordClips
            .filter { it.dynamics == "mf" }
            .flatMap { clip -> clip.steps.map { step -> step.expectedMidis } }
            .toSet()
        assertTrue(
            mfSets.containsAll(requiredChords),
            "missing mf chord sets: ${requiredChords.filterNot(mfSets::contains)}"
        )
        assertTrue(chordClips.any { it.dynamics == "p" }, "corpus must include a p chord")
        assertTrue(chordClips.any { it.dynamics == "f" }, "corpus must include an f chord")
        assertEquals(
            1,
            chordClips.count { it.condition == "noisy" },
            "corpus must include exactly one noisy chord"
        )

        assertArrayEquals(
            Files.readAllBytes(firstDir.resolve("manifest.json")),
            Files.readAllBytes(secondDir.resolve("manifest.json"))
        )
        for (clip in parsed.clips) {
            assertTrue(Files.isRegularFile(firstDir.resolve(clip.path)))
            assertArrayEquals(
                Files.readAllBytes(firstDir.resolve(clip.path)),
                Files.readAllBytes(secondDir.resolve(clip.path)),
                "clip ${clip.id} audio is not deterministic"
            )
        }
    }
}
