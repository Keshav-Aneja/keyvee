package com.keyvee.pianocoach.lab

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class LabLabel {
    @SerialName("correct")
    CORRECT,

    @SerialName("false_positive")
    FALSE_POSITIVE,

    @SerialName("false_negative")
    FALSE_NEGATIVE,

    @SerialName("wrong_note")
    WRONG_NOTE,

    @SerialName("unsure")
    UNSURE
}

@Serializable
data class LabEventRecord(
    val tMs: Long,
    val expectedMidis: List<Int>,
    val detectedMidis: List<Int>,
    val decision: String,
    val expectedScoreDb: Double,
    val bestScoreDb: Double,
    val onset: Boolean,
    val latencyMs: Double,
    val label: LabLabel? = null,
    /**
     * Expected notes that were not detected.
     *
     * This field is absent from original v1 logs, so its default is derived
     * from the expected/detected sets. New records always contain sorted,
     * distinct MIDI values.
     */
    val missingMidis: List<Int> = expectedMidis
        .distinct()
        .sorted()
        .filterNot { it in detectedMidis },
    /**
     * Detected notes outside the expected set. Optional in v1 logs; new
     * records always contain sorted, distinct MIDI values.
     */
    val extraMidis: List<Int> = detectedMidis
        .distinct()
        .sorted()
        .filterNot { it in expectedMidis },
    /** Number of distinct detected notes. Defaults keep old logs meaningful. */
    val noteCount: Int = detectedMidis.distinct().size,
    /** Number of distinct expected notes (1 for a mono step). */
    val chordSize: Int = expectedMidis.distinct().size
)

@Serializable
data class LabLog(
    val version: Int = 1,
    val sessionId: String,
    val createdAt: String,
    val device: LabDeviceInfo,
    val settings: LabSettingsSnapshot,
    val events: List<LabEventRecord>,
    val audio: List<String>
)

@Serializable
data class LabDeviceInfo(
    val model: String,
    val android: String,
    val sampleRate: Int,
    val frameSize: Int,
    val hopSize: Int,
    val audioSource: String
)

@Serializable
data class LabSettingsSnapshot(
    val inputGain: Float,
    val noteThresholdDb: Float,
    val candidateRadius: Int
)

interface LabRecorder {
    fun start(sessionId: String)
    fun onBlock(block: com.keyvee.pianocoach.audio.AudioBlock)
    fun onDetection(event: com.keyvee.detector.engine.DetectionEvent)
    fun labelLast(label: LabLabel)
    fun setAudioRecordingEnabled(enabled: Boolean)
    fun stop(): LabLog
}

interface LabExporter {
    fun export(log: LabLog, audioFiles: List<java.io.File>): java.io.File
    fun clear()
}
