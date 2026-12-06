package com.keyvee.pianocoach.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat

internal const val AUDIO_BLOCK_SIZE_SAMPLES = 512

internal val DEFAULT_SAMPLE_RATE_PREFERENCE = listOf(48_000, 44_100)

internal data class AudioSourceOption(
    val value: Int,
    val label: String
)

internal val DEFAULT_AUDIO_SOURCES = listOf(
    AudioSourceOption(MediaRecorder.AudioSource.UNPROCESSED, "UNPROCESSED"),
    AudioSourceOption(MediaRecorder.AudioSource.MIC, "MIC")
)

/**
 * The small slice of AudioRecord used by the capture loop. Keeping it behind an
 * interface makes source/sample-rate fallback and read-loop behavior testable on
 * the JVM without requiring a real microphone.
 */
internal interface AudioRecordHandle {
    val sampleRate: Int

    fun startRecording()
    fun stop()
    fun read(destination: ShortArray, offset: Int, length: Int): Int
    fun release()
}

internal class AudioRecordReadException(
    message: String,
    val errorCode: Int
) : Exception(message)

internal interface AudioRecordPlatform {
    fun hasRecordPermission(): Boolean

    fun minBufferSize(
        sampleRate: Int,
        channelMask: Int,
        encoding: Int
    ): Int

    fun openRecord(
        audioSource: Int,
        sampleRate: Int,
        channelMask: Int,
        encoding: Int,
        bufferSizeBytes: Int
    ): AudioRecordHandle?
}

internal class AndroidAudioRecordPlatform(
    context: Context
) : AudioRecordPlatform {
    private val applicationContext = context.applicationContext

    override fun hasRecordPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            applicationContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    override fun minBufferSize(
        sampleRate: Int,
        channelMask: Int,
        encoding: Int
    ): Int = AudioRecord.getMinBufferSize(sampleRate, channelMask, encoding)

    @SuppressLint("MissingPermission")
    override fun openRecord(
        audioSource: Int,
        sampleRate: Int,
        channelMask: Int,
        encoding: Int,
        bufferSizeBytes: Int
    ): AudioRecordHandle? {
        val record = try {
            AudioRecord.Builder()
                .setAudioSource(audioSource)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(channelMask)
                        .setEncoding(encoding)
                        .build()
                )
                .setBufferSizeInBytes(bufferSizeBytes)
                .build()
        } catch (_: Throwable) {
            return null
        }

        if (record.state != AudioRecord.STATE_INITIALIZED || record.sampleRate <= 0) {
            record.release()
            return null
        }
        return AndroidAudioRecordHandle(record)
    }
}

private class AndroidAudioRecordHandle(
    private val record: AudioRecord
) : AudioRecordHandle {
    override val sampleRate: Int = record.sampleRate

    override fun startRecording() {
        record.startRecording()
        check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
            "AudioRecord did not enter the recording state"
        }
    }

    override fun stop() {
        if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
            record.stop()
        }
    }

    override fun read(destination: ShortArray, offset: Int, length: Int): Int {
        val result = record.read(
            destination,
            offset,
            length,
            AudioRecord.READ_BLOCKING
        )
        if (result < 0) {
            throw AudioRecordReadException(
                message = "AudioRecord.read failed (${readErrorName(result)})",
                errorCode = result
            )
        }
        return result
    }

    override fun release() {
        record.release()
    }

    private fun readErrorName(errorCode: Int): String = when (errorCode) {
        AudioRecord.ERROR_INVALID_OPERATION -> "ERROR_INVALID_OPERATION"
        AudioRecord.ERROR_BAD_VALUE -> "ERROR_BAD_VALUE"
        AudioRecord.ERROR_DEAD_OBJECT -> "ERROR_DEAD_OBJECT"
        else -> "ERROR_$errorCode"
    }
}

internal object AudioRecordFormat {
    const val CHANNEL_MASK = AudioFormat.CHANNEL_IN_MONO
    const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
}
