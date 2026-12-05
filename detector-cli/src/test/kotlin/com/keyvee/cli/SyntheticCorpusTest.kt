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
}
