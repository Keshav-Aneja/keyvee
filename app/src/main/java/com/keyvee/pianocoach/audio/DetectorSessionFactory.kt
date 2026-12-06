package com.keyvee.pianocoach.audio

import com.keyvee.detector.engine.DetectorConfig
import com.keyvee.detector.engine.DetectorEngine

/**
 * Detector settings that may change between capture runs. The session factory
 * reads this at creation time, so a running session keeps one immutable config.
 */
data class DetectorSessionSettings(
    val inputGain: Double = DetectorConfig().inputGain,
    val noteThresholdDb: Double = DetectorConfig().noteThresholdDb
) {
    companion object {
        fun of(inputGain: Float, noteThresholdDb: Float): DetectorSessionSettings =
            DetectorSessionSettings(
                inputGain = inputGain.toDouble(),
                noteThresholdDb = noteThresholdDb.toDouble()
            )
    }
}

fun interface DetectorSessionFactory {
    fun create(sampleRate: Int): DetectorSession
}

/**
 * Builds DetectorSessions at the actual AudioRecord sample rate.
 *
 * [settingsProvider] is evaluated for each new session. Supply it from the app's
 * settings flow after the capture has reported its actual sample rate.
 */
class DefaultDetectorSessionFactory(
    private val baseConfig: DetectorConfig = DetectorConfig(),
    private val settingsProvider: () -> DetectorSessionSettings = {
        DetectorSessionSettings(
            inputGain = baseConfig.inputGain,
            noteThresholdDb = baseConfig.noteThresholdDb
        )
    }
) : DetectorSessionFactory {
    override fun create(sampleRate: Int): DetectorSession {
        val config = configFor(sampleRate)
        return DefaultDetectorSession(
            engine = RealDetectorEngineAdapter(DetectorEngine(config)),
            sampleRate = sampleRate
        )
    }

    internal fun configFor(sampleRate: Int): DetectorConfig {
        require(sampleRate > 0) { "sampleRate must be positive" }
        val settings = settingsProvider()
        return baseConfig.copy(
            sampleRate = sampleRate,
            inputGain = settings.inputGain,
            noteThresholdDb = settings.noteThresholdDb
        )
    }
}
