package com.keyvee.cli

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ManifestIoTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `parses exact schema and resolves paths relative to manifest`() {
        val manifestPath = tempDir.resolve("manifest.json")
        Files.writeString(
            manifestPath,
            """
            {
              "version": 1,
              "clips": [
                {
                  "id": "note_c4",
                  "path": "audio/note_c4.wav",
                  "condition": "clean",
                  "dynamic": "mf",
                  "kind": "note",
                  "steps": [
                    { "expectedMidi": 60, "labelMidi": 60, "onsetMs": 100.0 }
                  ]
                },
                {
                  "id": "sequence",
                  "path": "audio/sequence.wav",
                  "condition": "noisy",
                  "dynamic": "f",
                  "kind": "wrong",
                  "steps": [
                    { "expectedMidi": 60, "labelMidi": 61, "onsetMs": 100.0 },
                    { "expectedMidi": 62, "labelMidi": 62 }
                  ]
                }
              ]
            }
            """.trimIndent()
        )

        val manifest = ManifestIo.read(manifestPath)

        assertEquals(1, manifest.version)
        assertEquals(2, manifest.clips.size)
        assertEquals("mf", manifest.clips[0].dynamics)
        assertEquals(61, manifest.clips[1].steps[0].labelMidi)
        assertEquals(100.0, manifest.clips[1].steps[1].onsetMs)
        assertEquals(
            tempDir.resolve("audio/note_c4.wav").toAbsolutePath().normalize(),
            ManifestIo.resolveClipPath(manifestPath, manifest.clips[0])
        )
    }

    @Test
    fun `write then read keeps schema fields`() {
        val manifest = ManifestFile(
            version = 1,
            clips = listOf(
                ManifestClip(
                    id = "c4",
                    path = "audio/c4.wav",
                    condition = "clean",
                    dynamics = "p",
                    kind = "note",
                    steps = listOf(ManifestStep(60, 60, 100.0))
                )
            )
        )
        val path = tempDir.resolve("out/manifest.json")

        ManifestIo.write(path, manifest)
        val text = Files.readString(path)
        val parsed = ManifestIo.read(path)

        assertTrue(text.contains("\"dynamic\": \"p\""))
        assertTrue(text.contains("\"onsetMs\": 100.0"))
        assertEquals(manifest, parsed)
    }

    @Test
    fun `parses polyphonic note sets with scalar compatibility`() {
        val manifestPath = tempDir.resolve("poly.json")
        Files.writeString(
            manifestPath,
            """
            {
              "version": 1,
              "clips": [
                {
                  "id": "triad",
                  "path": "audio/triad.wav",
                  "condition": "clean",
                  "dynamic": "mf",
                  "kind": "chords",
                  "steps": [
                    {
                      "expectedMidi": 60,
                      "labelMidi": 60,
                      "expectedMidis": [60, 64, 67],
                      "labelMidis": [60, 64, 67]
                    },
                    {
                      "expectedMidi": 48,
                      "labelMidi": 48
                    }
                  ]
                }
              ]
            }
            """.trimIndent()
        )

        val notes = ManifestIo.read(manifestPath).clips.single().steps
        val chord = notes[0]

        assertEquals(listOf(60, 64, 67), chord.expectedMidis)
        assertEquals(listOf(60, 64, 67), chord.labelMidis)
        assertArrayEquals(intArrayOf(60, 64, 67), chord.expectedNotes())
        assertArrayEquals(intArrayOf(60, 64, 67), chord.labelNotes())
        assertArrayEquals(intArrayOf(48), notes[1].expectedNotes())
        assertArrayEquals(intArrayOf(48), notes[1].labelNotes())
    }

    @Test
    fun `rejects incompatible or out-of-range polyphonic note sets`() {
        val wrongScalar = ManifestStep(
            expectedMidi = 60,
            labelMidi = 60,
            expectedMidis = listOf(64, 67)
        )
        val outOfRange = ManifestStep(
            expectedMidi = 60,
            labelMidi = 60,
            expectedMidis = listOf(60, 128)
        )
        val tooMany = ManifestStep(
            expectedMidi = 60,
            labelMidi = 60,
            expectedMidis = (60..72).toList()
        )
        val wrongLabelScalar = ManifestStep(
            expectedMidi = 60,
            labelMidi = 64,
            labelMidis = listOf(65, 67)
        )

        for (step in listOf(wrongScalar, outOfRange, tooMany, wrongLabelScalar)) {
            assertThrows(IllegalArgumentException::class.java) {
                ManifestIo.validate(manifestWith(step))
            }
        }
    }

    private fun manifestWith(step: ManifestStep): ManifestFile =
        ManifestFile(
            clips = listOf(
                ManifestClip(
                    id = "invalid",
                    path = "audio/invalid.wav",
                    condition = "clean",
                    dynamics = "mf",
                    kind = "chords",
                    steps = listOf(step)
                )
            )
        )
}
