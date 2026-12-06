package com.keyvee.pianocoach.audio

data class AudioBlock(
    val samples: FloatArray,
    val tNanos: Long,
    val sampleRate: Int
)

data class AudioFormatInfo(
    val sampleRate: Int,
    val channels: Int,
    val encodingBits: Int,
    val sourceName: String
)

interface AudioCapture {
    val format: AudioFormatInfo
    fun start()
    fun stop()
    fun close()
    fun setOnBlock(listener: (AudioBlock) -> Unit)
    fun setOnError(listener: (AudioCaptureError) -> Unit)
}

sealed interface AudioCaptureError {
    data class PermissionDenied(val message: String) : AudioCaptureError
    data class InitializationFailed(val message: String) : AudioCaptureError
    data class ReadFailed(val message: String) : AudioCaptureError
    data class RouteChanged(val message: String) : AudioCaptureError
}

interface AudioCaptureFactory {
    fun create(sampleRatePreference: List<Int> = listOf(48_000, 44_100)): AudioCapture
}

interface DetectorSession {
    val sampleRate: Int
    fun setExpected(midis: List<Int>)
    fun setArmed(armed: Boolean)
    fun process(block: AudioBlock): List<com.keyvee.detector.engine.DetectionEvent>
    fun reset()
}
