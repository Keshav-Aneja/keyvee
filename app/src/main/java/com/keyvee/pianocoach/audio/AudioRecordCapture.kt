package com.keyvee.pianocoach.audio

import java.util.concurrent.locks.LockSupport

/**
 * Owns one initialized AudioRecord and a dedicated PCM reader thread.
 *
 * Block callbacks run on the capture thread. Start acquires the process-wide
 * microphone lease before AudioRecord.startRecording; stop and close are
 * idempotent and release it. A second live session receives
 * [AudioCaptureError.InitializationFailed] without starting another stream.
 */
class AudioRecordCapture internal constructor(
    override val format: AudioFormatInfo,
    private val record: AudioRecordHandle,
    private val routeMonitorFactory: AudioRouteMonitorFactory,
    private val clock: () -> Long = System::nanoTime,
    private val captureLease: AudioCaptureLease = ProcessAudioCaptureLease
) : AudioCapture {
    private enum class State {
        IDLE,
        RUNNING,
        CLOSED
    }

    private val lock = Any()
    private val reader = Pcm16BlockReader(
        sampleRate = format.sampleRate,
        blockSizeSamples = AUDIO_BLOCK_SIZE_SAMPLES,
        clock = clock
    )

    @Volatile
    private var blockListener: ((AudioBlock) -> Unit)? = null

    @Volatile
    private var errorListener: ((AudioCaptureError) -> Unit)? = null

    private var state = State.IDLE
    private var closing = false
    private var runGeneration = 0L
    private var captureThread: Thread? = null
    private var routeMonitor: AudioRouteMonitor? = null

    override fun start() {
        var startError: AudioCaptureError? = null
        var threadToJoin: Thread? = null

        synchronized(lock) {
            when (state) {
                State.RUNNING -> return
                State.CLOSED -> startError =
                    AudioCaptureError.InitializationFailed("Audio capture is closed")

                State.IDLE -> {
                    if (closing) {
                        startError = AudioCaptureError.InitializationFailed(
                            "Audio capture is closing"
                        )
                    } else if (!captureLease.acquire(this)) {
                        startError = AudioCaptureError.InitializationFailed(
                            "Another audio capture is already running"
                        )
                    } else {
                        try {
                            record.startRecording()
                            reader.reset()
                            runGeneration++
                            val generation = runGeneration
                            state = State.RUNNING

                            val thread = Thread(
                                { readLoop(generation) },
                                "keyvee-audio-capture"
                            ).apply {
                                isDaemon = true
                                priority = Thread.MAX_PRIORITY
                            }
                            captureThread = thread
                            thread.start()

                            routeMonitor = createRouteMonitor(generation)
                        } catch (security: SecurityException) {
                            threadToJoin = rollBackStart()
                            startError = AudioCaptureError.PermissionDenied(
                                security.message ?: "Microphone permission was denied"
                            )
                        } catch (failure: Throwable) {
                            threadToJoin = rollBackStart()
                            startError = AudioCaptureError.InitializationFailed(
                                failure.message ?: failure.javaClass.simpleName
                            )
                        }
                    }
                }
            }
        }

        joinReader(threadToJoin)
        startError?.let(::emitError)
    }

    override fun stop() {
        val threadToJoin = synchronized(lock) {
            if (state != State.RUNNING) return

            state = State.IDLE
            runGeneration++
            val monitor = routeMonitor
            routeMonitor = null
            val thread = captureThread
            captureThread = null

            stopQuietly(monitor)
            stopQuietly(record)
            captureLease.release(this)
            thread
        }

        joinReader(threadToJoin)
    }

    override fun close() {
        synchronized(lock) {
            if (state == State.CLOSED) return
            closing = true
        }
        stop()

        synchronized(lock) {
            if (state == State.CLOSED) return
            state = State.CLOSED
            closing = false
            captureLease.release(this)
            try {
                record.release()
            } catch (_: Throwable) {
                // Releasing twice or after a dead route must remain harmless.
            }
        }
    }

    override fun setOnBlock(listener: (AudioBlock) -> Unit) {
        blockListener = listener
    }

    override fun setOnError(listener: (AudioCaptureError) -> Unit) {
        errorListener = listener
    }

    private fun readLoop(generation: Long) {
        while (true) {
            if (!isRunning(generation)) return

            val block = try {
                reader.read(record)
            } catch (security: SecurityException) {
                fail(
                    generation,
                    AudioCaptureError.PermissionDenied(
                        security.message ?: "Microphone permission was revoked"
                    )
                )
                return
            } catch (readFailure: AudioRecordReadException) {
                fail(
                    generation,
                    AudioCaptureError.ReadFailed(readFailure.message ?: "Audio read failed")
                )
                return
            } catch (failure: Throwable) {
                fail(
                    generation,
                    AudioCaptureError.ReadFailed(
                        failure.message ?: failure.javaClass.simpleName
                    )
                )
                return
            }

            if (block == null) {
                LockSupport.parkNanos(1_000_000L)
                continue
            }

            // stop() may race with a blocking read. A block completed after the
            // run ended must not reach the listener for a later run.
            if (!isRunning(generation)) return

            val listener = blockListener
            if (listener != null) {
                try {
                    listener(block)
                } catch (failure: Throwable) {
                    fail(
                        generation,
                        AudioCaptureError.ReadFailed(
                            "Audio block processing failed: " +
                                (failure.message ?: failure.javaClass.simpleName)
                        )
                    )
                    return
                }
            }
        }
    }

    private fun isRunning(generation: Long): Boolean = synchronized(lock) {
        state == State.RUNNING && generation == runGeneration
    }

    private fun fail(generation: Long, error: AudioCaptureError) {
        val threadToJoin = synchronized(lock) {
            if (state != State.RUNNING || generation != runGeneration) return

            state = State.IDLE
            runGeneration++
            val monitor = routeMonitor
            routeMonitor = null
            val thread = captureThread
            captureThread = null

            stopQuietly(monitor)
            stopQuietly(record)
            captureLease.release(this)
            thread
        }

        joinReader(threadToJoin)
        emitError(error)
    }

    private fun createRouteMonitor(generation: Long): AudioRouteMonitor? {
        return try {
            routeMonitorFactory.create {
                fail(
                    generation,
                    AudioCaptureError.RouteChanged(
                        "Audio input route changed; microphone capture stopped"
                    )
                )
            }.also { it.start() }
        } catch (_: Throwable) {
            // Route observation is best effort and must not make the microphone
            // unusable on devices with a non-standard AudioManager implementation.
            null
        }
    }

    private fun rollBackStart(): Thread? {
        state = State.IDLE
        runGeneration++
        val monitor = routeMonitor
        routeMonitor = null
        val thread = captureThread
        captureThread = null

        stopQuietly(monitor)
        stopQuietly(record)
        captureLease.release(this)
        return thread
    }

    private fun stopQuietly(record: AudioRecordHandle?) {
        try {
            record?.stop()
        } catch (_: Throwable) {
            // stop is best effort; close still releases the native resource.
        }
    }

    private fun stopQuietly(monitor: AudioRouteMonitor?) {
        try {
            monitor?.stop()
        } catch (_: Throwable) {
            // Route callback teardown must not prevent capture teardown.
        }
    }

    private fun joinReader(thread: Thread?) {
        if (thread == null || thread === Thread.currentThread()) return
        try {
            thread.join(READER_JOIN_TIMEOUT_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun emitError(error: AudioCaptureError) {
        try {
            errorListener?.invoke(error)
        } catch (_: Throwable) {
            // A consumer cannot be allowed to take down the capture thread.
        }
    }

    private companion object {
        const val READER_JOIN_TIMEOUT_MS = 1_000L
    }
}

internal class UnavailableAudioCapture(
    private val initializationError: AudioCaptureError
) : AudioCapture {
    override val format = AudioFormatInfo(
        sampleRate = 0,
        channels = 1,
        encodingBits = 16,
        sourceName = "unavailable"
    )

    @Volatile
    private var errorListener: ((AudioCaptureError) -> Unit)? = null

    override fun start() {
        try {
            errorListener?.invoke(initializationError)
        } catch (_: Throwable) {
            // Ignore a failing UI callback; there is no capture to tear down.
        }
    }

    override fun stop() = Unit

    override fun close() = Unit

    override fun setOnBlock(listener: (AudioBlock) -> Unit) = Unit

    override fun setOnError(listener: (AudioCaptureError) -> Unit) {
        errorListener = listener
    }
}
