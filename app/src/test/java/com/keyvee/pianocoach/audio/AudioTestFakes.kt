package com.keyvee.pianocoach.audio

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal data class OpenRecordCall(
    val source: Int,
    val sampleRate: Int,
    val bufferSizeBytes: Int
)

internal class FakeAudioRecordPlatform(
    var hasPermission: Boolean = true,
    var minBufferSizeProvider: (Int) -> Int = { 1_920 },
    var openRecordProvider: (
        source: Int,
        sampleRate: Int,
        bufferSizeBytes: Int
    ) -> AudioRecordHandle? = { _, _, _ -> null }
) : AudioRecordPlatform {
    val minBufferCalls = mutableListOf<Int>()
    val openCalls = mutableListOf<OpenRecordCall>()

    override fun hasRecordPermission(): Boolean = hasPermission

    override fun minBufferSize(
        sampleRate: Int,
        channelMask: Int,
        encoding: Int
    ): Int {
        minBufferCalls += sampleRate
        return minBufferSizeProvider(sampleRate)
    }

    override fun openRecord(
        audioSource: Int,
        sampleRate: Int,
        channelMask: Int,
        encoding: Int,
        bufferSizeBytes: Int
    ): AudioRecordHandle? {
        openCalls += OpenRecordCall(audioSource, sampleRate, bufferSizeBytes)
        return openRecordProvider(audioSource, sampleRate, bufferSizeBytes)
    }
}

internal class FakeAudioRecordHandle(
    override val sampleRate: Int,
    private val sampleValue: Short = 0,
    private val readDelayMs: Long = 2L,
    private val blocksBeforeFailure: Int = Int.MAX_VALUE
) : AudioRecordHandle {
    private val lock = Any()

    @Volatile
    private var recording = false

    val startCalls = AtomicInteger()
    val stopCalls = AtomicInteger()
    val releaseCalls = AtomicInteger()
    val readCalls = AtomicInteger()
    val firstBlock = CountDownLatch(1)

    var startFailure: Throwable? = null

    override fun startRecording() {
        startCalls.incrementAndGet()
        startFailure?.let { throw it }
        recording = true
    }

    override fun stop() {
        stopCalls.incrementAndGet()
        recording = false
    }

    override fun read(destination: ShortArray, offset: Int, length: Int): Int {
        val call = readCalls.incrementAndGet()
        if (!recording) {
            throw AudioRecordReadException("AudioRecord stopped", errorCode = 0)
        }
        if (call > blocksBeforeFailure) {
            throw AudioRecordReadException(
                "scripted read failure",
                errorCode = -3
            )
        }
        if (firstBlock.count > 0) firstBlock.countDown()

        synchronized(lock) {
            if (!recording) {
                throw AudioRecordReadException("AudioRecord stopped", errorCode = 0)
            }
            destination.fill(sampleValue, offset, offset + length)
        }
        if (readDelayMs > 0) Thread.sleep(readDelayMs)
        return length
    }

    override fun release() {
        releaseCalls.incrementAndGet()
        recording = false
    }

    fun awaitFirstBlock(timeoutMs: Long = 2_000): Boolean =
        firstBlock.await(timeoutMs, TimeUnit.MILLISECONDS)
}

internal class FakeAudioRouteMonitorFactory : AudioRouteMonitorFactory {
    val monitors = mutableListOf<FakeAudioRouteMonitor>()

    override fun create(onRouteChanged: () -> Unit): AudioRouteMonitor {
        return FakeAudioRouteMonitor(onRouteChanged).also { monitors += it }
    }
}

internal class FakeAudioRouteMonitor(
    private val onRouteChanged: () -> Unit
) : AudioRouteMonitor {
    @Volatile
    var started = false

    @Volatile
    var stopped = false

    override fun start() {
        started = true
    }

    override fun stop() {
        stopped = true
    }

    fun routeChanged() {
        onRouteChanged()
    }
}
