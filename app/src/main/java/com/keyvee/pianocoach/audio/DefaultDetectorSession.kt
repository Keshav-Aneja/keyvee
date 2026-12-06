package com.keyvee.pianocoach.audio

import com.keyvee.detector.engine.DetectionEvent
import com.keyvee.detector.engine.DetectorEngine

internal interface DetectorEngineAdapter {
    val sampleRate: Int

    fun setExpected(midis: IntArray)
    fun setArmed(armed: Boolean)
    fun process(
        samples: FloatArray,
        offset: Int,
        length: Int,
        tNanos: Long
    ): List<DetectionEvent>

    fun reset()
}

internal class RealDetectorEngineAdapter(
    private val engine: DetectorEngine
) : DetectorEngineAdapter {
    override val sampleRate: Int = engine.config.sampleRate

    override fun setExpected(midis: IntArray) = engine.setExpected(midis)

    override fun setArmed(armed: Boolean) = engine.setArmed(armed)

    override fun process(
        samples: FloatArray,
        offset: Int,
        length: Int,
        tNanos: Long
    ): List<DetectionEvent> = engine.process(samples, offset, length, tNanos)

    override fun reset() = engine.reset()
}

internal class DefaultDetectorSession(
    private val engine: DetectorEngineAdapter,
    override val sampleRate: Int
) : DetectorSession {
    private val lock = Any()
    // DetectorEngine already owns a default expected note, so arming before the
    // first setExpected call keeps the engine's native behavior.
    private var hasExpected = true
    private var armedRequested = false

    init {
        require(sampleRate == engine.sampleRate) {
            "DetectorSession rate $sampleRate does not match engine rate ${engine.sampleRate}"
        }
    }

    override fun setExpected(midis: List<Int>) {
        synchronized(lock) {
            if (midis.isEmpty()) {
                hasExpected = false
                engine.setArmed(false)
                return
            }

            hasExpected = true
            engine.setExpected(midis.toIntArray())
            if (armedRequested) {
                engine.setArmed(true)
            }
        }
    }

    override fun setArmed(armed: Boolean) {
        synchronized(lock) {
            armedRequested = armed
            engine.setArmed(armed && hasExpected)
        }
    }

    override fun process(block: AudioBlock): List<DetectionEvent> {
        require(block.sampleRate == sampleRate) {
            "AudioBlock rate ${block.sampleRate} does not match DetectorSession rate $sampleRate"
        }

        synchronized(lock) {
            if (block.samples.isEmpty()) return emptyList()
            return engine.process(
                samples = block.samples,
                offset = 0,
                length = block.samples.size,
                tNanos = block.tNanos
            )
        }
    }

    override fun reset() {
        synchronized(lock) {
            engine.reset()
            if (!hasExpected && armedRequested) {
                engine.setArmed(false)
            }
        }
    }
}
