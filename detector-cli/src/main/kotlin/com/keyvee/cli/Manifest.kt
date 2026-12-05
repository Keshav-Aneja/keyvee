package com.keyvee.cli

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path

@Serializable
data class ManifestFile(
    val version: Int = 1,
    val clips: List<ManifestClip>
)

@Serializable
data class ManifestClip(
    val id: String,
    val path: String,
    val condition: String,
    @SerialName("dynamic")
    val dynamics: String,
    val kind: String,
    val steps: List<ManifestStep>
)

@Serializable
data class ManifestStep(
    val expectedMidi: Int,
    val labelMidi: Int,
    val onsetMs: Double = 100.0,
    val expectedMidis: List<Int> = emptyList(),
    val labelMidis: List<Int> = emptyList()
) {
    fun expectedNotes(): IntArray =
        if (expectedMidis.isNotEmpty()) {
            expectedMidis.toIntArray()
        } else {
            intArrayOf(expectedMidi)
        }

    fun labelNotes(): IntArray =
        if (labelMidis.isNotEmpty()) {
            labelMidis.toIntArray()
        } else {
            intArrayOf(labelMidi)
        }

    companion object {
        const val MAX_NOTES = 12
    }
}

object ManifestIo {
    val json: Json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun read(path: Path): ManifestFile {
        val manifest = Files.newBufferedReader(path).use { reader ->
            json.decodeFromString<ManifestFile>(reader.readText())
        }
        validate(manifest)
        return manifest
    }

    fun write(path: Path, manifest: ManifestFile) {
        validate(manifest)
        path.toAbsolutePath().parent?.let { Files.createDirectories(it) }
        Files.writeString(path, json.encodeToString(manifest))
    }

    fun resolveClipPath(manifestPath: Path, clip: ManifestClip): Path {
        val clipPath = Path.of(clip.path)
        if (clipPath.isAbsolute) return clipPath.normalize()
        val parent = manifestPath.toAbsolutePath().normalize().parent
            ?: Path.of(".").toAbsolutePath().normalize()
        return parent.resolve(clipPath).normalize()
    }

    fun validate(manifest: ManifestFile) {
        require(manifest.version == 1) {
            "Unsupported manifest version ${manifest.version}; expected 1"
        }
        val ids = HashSet<String>()
        for (clip in manifest.clips) {
            require(clip.id.isNotBlank()) { "Manifest clip id must not be blank" }
            require(ids.add(clip.id)) { "Duplicate manifest clip id: ${clip.id}" }
            require(clip.path.isNotBlank()) { "Clip ${clip.id} has a blank path" }
            require(clip.steps.isNotEmpty()) { "Clip ${clip.id} has no steps" }
            var previousOnset = -1.0
            for ((index, step) in clip.steps.withIndex()) {
                require(step.onsetMs >= 0.0) {
                    "Clip ${clip.id} step $index has a negative onset"
                }
                require(step.onsetMs >= previousOnset) {
                    "Clip ${clip.id} steps must be sorted by onsetMs"
                }
                require(step.expectedMidi in 0..127) {
                    "Clip ${clip.id} step $index expectedMidi must be in 0..127"
                }
                require(step.labelMidi in 0..127) {
                    "Clip ${clip.id} step $index labelMidi must be in 0..127"
                }
                validateNotes(
                    clipId = clip.id,
                    stepIndex = index,
                    field = "expectedMidis",
                    notes = step.expectedMidis,
                    scalar = step.expectedMidi
                )
                validateNotes(
                    clipId = clip.id,
                    stepIndex = index,
                    field = "labelMidis",
                    notes = step.labelMidis,
                    scalar = step.labelMidi
                )
                previousOnset = step.onsetMs
            }
        }
    }

    private fun validateNotes(
        clipId: String,
        stepIndex: Int,
        field: String,
        notes: List<Int>,
        scalar: Int
    ) {
        if (notes.isEmpty()) return
        require(notes.size <= ManifestStep.MAX_NOTES) {
            "Clip $clipId step $stepIndex $field may contain at most " +
                "${ManifestStep.MAX_NOTES} notes"
        }
        require(notes.all { it in 0..127 }) {
            "Clip $clipId step $stepIndex $field values must be in 0..127"
        }
        val lowest = notes.min()
        require(scalar == lowest) {
            "Clip $clipId step $stepIndex $field scalar $scalar must equal the lowest note $lowest"
        }
    }
}
