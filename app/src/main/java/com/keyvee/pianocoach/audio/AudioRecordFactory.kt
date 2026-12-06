package com.keyvee.pianocoach.audio

import android.content.Context

/**
 * Creates the Android microphone capture used by both practice and lab.
 *
 * Initialization tries UNPROCESSED before MIC and 48 kHz before 44.1 kHz. The
 * AudioRecord-reported rate is authoritative and is exposed through
 * [AudioCapture.format].
 */
class AudioRecordFactory internal constructor(
    private val platform: AudioRecordPlatform,
    private val routeMonitorFactory: AudioRouteMonitorFactory,
    private val clock: () -> Long,
    private val captureLease: AudioCaptureLease,
    private val sources: List<AudioSourceOption> = DEFAULT_AUDIO_SOURCES
) : AudioCaptureFactory {

    constructor(context: Context) : this(
        platform = AndroidAudioRecordPlatform(context.applicationContext),
        routeMonitorFactory = { onRouteChanged ->
            AndroidAudioRouteMonitor(context.applicationContext, onRouteChanged)
        },
        clock = System::nanoTime,
        captureLease = ProcessAudioCaptureLease
    )

    override fun create(sampleRatePreference: List<Int>): AudioCapture {
        if (!platform.hasRecordPermission()) {
            return UnavailableAudioCapture(
                AudioCaptureError.PermissionDenied(
                    "Microphone permission is required to listen to piano notes"
                )
            )
        }
        if (captureLease.isHeld) {
            return UnavailableAudioCapture(
                AudioCaptureError.InitializationFailed(
                    "Another audio capture is already running"
                )
            )
        }

        val rates = sampleRatePreference
            .asSequence()
            .filter { it > 0 }
            .distinct()
            .toList()
            .ifEmpty { DEFAULT_SAMPLE_RATE_PREFERENCE }
        val failures = ArrayList<String>(sources.size * rates.size)

        for (source in sources) {
            for (requestedRate in rates) {
                val minBufferBytes = try {
                    platform.minBufferSize(
                        requestedRate,
                        AudioRecordFormat.CHANNEL_MASK,
                        AudioRecordFormat.ENCODING
                    )
                } catch (failure: Throwable) {
                    failures += "${source.label}@$requestedRate: " +
                        (failure.message ?: failure.javaClass.simpleName)
                    continue
                }
                if (minBufferBytes <= 0) {
                    failures += "${source.label}@$requestedRate: unsupported sample rate"
                    continue
                }

                val bufferSizeBytes = bufferSizeFor(minBufferBytes)
                val record = try {
                    platform.openRecord(
                        audioSource = source.value,
                        sampleRate = requestedRate,
                        channelMask = AudioRecordFormat.CHANNEL_MASK,
                        encoding = AudioRecordFormat.ENCODING,
                        bufferSizeBytes = bufferSizeBytes
                    )
                } catch (failure: SecurityException) {
                    return UnavailableAudioCapture(
                        AudioCaptureError.PermissionDenied(
                            failure.message ?: "Microphone permission was denied"
                        )
                    )
                } catch (failure: Throwable) {
                    failures += "${source.label}@$requestedRate: " +
                        (failure.message ?: failure.javaClass.simpleName)
                    null
                }

                if (record == null) {
                    failures += "${source.label}@$requestedRate: could not initialize"
                    continue
                }
                if (record.sampleRate <= 0) {
                    try {
                        record.release()
                    } catch (_: Throwable) {
                        // Continue to the next source/rate candidate.
                    }
                    failures += "${source.label}@$requestedRate: invalid actual rate"
                    continue
                }

                return AudioRecordCapture(
                    format = AudioFormatInfo(
                        sampleRate = record.sampleRate,
                        channels = 1,
                        encodingBits = 16,
                        sourceName = source.label
                    ),
                    record = record,
                    routeMonitorFactory = routeMonitorFactory,
                    clock = clock,
                    captureLease = captureLease
                )
            }
        }

        return UnavailableAudioCapture(
            AudioCaptureError.InitializationFailed(
                "Unable to initialize AudioRecord${formatFailures(failures)}"
            )
        )
    }

    private fun bufferSizeFor(minBufferBytes: Int): Int {
        val requiredForDoubleBuffering = minBufferBytes.toLong() * 2L
        val requiredForReads =
            AUDIO_BLOCK_SIZE_SAMPLES.toLong() * 2L * 4L
        return maxOf(requiredForDoubleBuffering, requiredForReads)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
    }

    private fun formatFailures(failures: List<String>): String {
        if (failures.isEmpty()) return ""
        return ": " + failures.take(4).joinToString("; ")
    }
}
