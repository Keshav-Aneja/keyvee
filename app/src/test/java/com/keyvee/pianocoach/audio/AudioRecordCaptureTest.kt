package com.keyvee.pianocoach.audio

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRecordCaptureTest {
    @Test
    fun `start stop and close are idempotent`() {
        val record = FakeAudioRecordHandle(sampleRate = 48_000)
        val routes = FakeAudioRouteMonitorFactory()
        val capture = capture(record, routes)
        val blockLatch = CountDownLatch(1)
        capture.setOnBlock { blockLatch.countDown() }

        capture.start()
        assertTrue(blockLatch.await(2, TimeUnit.SECONDS))
        capture.start()

        assertEquals(1, record.startCalls.get())
        assertEquals(1, routes.monitors.size)
        assertTrue(routes.monitors.single().started)

        capture.stop()
        capture.stop()
        capture.close()
        capture.close()

        assertEquals(1, record.stopCalls.get())
        assertEquals(1, record.releaseCalls.get())
        assertTrue(routes.monitors.single().stopped)
    }

    @Test
    fun `capture can be restarted after stop`() {
        val record = FakeAudioRecordHandle(sampleRate = 48_000)
        val routes = FakeAudioRouteMonitorFactory()
        val capture = capture(record, routes)
        capture.setOnBlock {}

        capture.start()
        assertTrue(record.awaitFirstBlock())
        capture.stop()

        val readsBeforeRestart = record.readCalls.get()
        capture.start()
        awaitUntil(timeoutMs = 2_000) {
            record.readCalls.get() > readsBeforeRestart
        }

        assertEquals(2, record.startCalls.get())
        assertEquals(2, routes.monitors.size)
        capture.stop()
        capture.close()
        assertEquals(2, record.stopCalls.get())
        assertEquals(1, record.releaseCalls.get())
    }

    @Test
    fun `a second live capture fails with InitializationFailed`() {
        val firstRecord = FakeAudioRecordHandle(sampleRate = 48_000)
        val secondRecord = FakeAudioRecordHandle(sampleRate = 48_000)
        val records = ArrayDeque(listOf(firstRecord, secondRecord))
        val platform = FakeAudioRecordPlatform(
            openRecordProvider = { _, _, _ -> records.removeFirst() }
        )
        val factory = AudioRecordFactory(
            platform = platform,
            routeMonitorFactory = FakeAudioRouteMonitorFactory(),
            clock = { 1_000_000_000L },
            captureLease = AtomicAudioCaptureLease()
        )
        val first = factory.create()
        val second = factory.create()
        first.setOnBlock {}
        val error = AtomicReference<AudioCaptureError?>()
        val errorLatch = CountDownLatch(1)
        second.setOnError {
            error.set(it)
            errorLatch.countDown()
        }

        first.start()
        assertTrue(firstRecord.awaitFirstBlock())
        second.start()

        assertTrue(errorLatch.await(1, TimeUnit.SECONDS))
        assertTrue(error.get() is AudioCaptureError.InitializationFailed)
        assertTrue(
            (error.get() as AudioCaptureError.InitializationFailed)
                .message.contains("Another audio capture")
        )
        assertEquals(0, secondRecord.startCalls.get())
        assertEquals(2, platform.openCalls.size)

        first.stop()
        second.close()
        first.close()
    }

    @Test
    fun `factory does not open another AudioRecord while one is live`() {
        val firstRecord = FakeAudioRecordHandle(sampleRate = 48_000)
        val secondRecord = FakeAudioRecordHandle(sampleRate = 48_000)
        val records = ArrayDeque(listOf(firstRecord, secondRecord))
        val platform = FakeAudioRecordPlatform(
            openRecordProvider = { _, _, _ -> records.removeFirst() }
        )
        val factory = AudioRecordFactory(
            platform = platform,
            routeMonitorFactory = FakeAudioRouteMonitorFactory(),
            clock = { 1_000_000_000L },
            captureLease = AtomicAudioCaptureLease()
        )
        val first = factory.create()
        first.setOnBlock {}
        first.start()
        assertTrue(firstRecord.awaitFirstBlock())

        val second = factory.create()
        val error = AtomicReference<AudioCaptureError?>()
        second.setOnError { error.set(it) }
        second.start()

        assertEquals(1, platform.openCalls.size)
        assertEquals(0, secondRecord.startCalls.get())
        assertTrue(error.get() is AudioCaptureError.InitializationFailed)

        first.stop()
        second.close()
        first.close()
    }

    @Test
    fun `route change stops the reader with RouteChanged`() {
        val record = FakeAudioRecordHandle(sampleRate = 48_000)
        val routes = FakeAudioRouteMonitorFactory()
        val capture = capture(record, routes)
        capture.setOnBlock {}
        val error = AtomicReference<AudioCaptureError?>()
        val errorLatch = CountDownLatch(1)
        capture.setOnError {
            error.set(it)
            errorLatch.countDown()
        }

        capture.start()
        assertTrue(record.awaitFirstBlock())
        routes.monitors.single().routeChanged()

        assertTrue(errorLatch.await(2, TimeUnit.SECONDS))
        assertTrue(error.get() is AudioCaptureError.RouteChanged)
        assertTrue(record.stopCalls.get() >= 1)
        capture.close()
    }

    @Test
    fun `read failures stop capture and are mapped to ReadFailed`() {
        val record = FakeAudioRecordHandle(
            sampleRate = 48_000,
            blocksBeforeFailure = 0
        )
        val routes = FakeAudioRouteMonitorFactory()
        val capture = capture(record, routes)
        capture.setOnBlock {}
        val error = AtomicReference<AudioCaptureError?>()
        val errorLatch = CountDownLatch(1)
        capture.setOnError {
            error.set(it)
            errorLatch.countDown()
        }

        capture.start()

        assertTrue(errorLatch.await(2, TimeUnit.SECONDS))
        assertTrue(error.get() is AudioCaptureError.ReadFailed)
        assertTrue(record.stopCalls.get() >= 1)
        assertTrue(routes.monitors.single().stopped)
        capture.close()
    }

    @Test
    fun `permission loss at start is mapped to PermissionDenied`() {
        val record = FakeAudioRecordHandle(sampleRate = 48_000).apply {
            startFailure = SecurityException("Microphone permission was revoked")
        }
        val routes = FakeAudioRouteMonitorFactory()
        val capture = capture(record, routes)
        val error = AtomicReference<AudioCaptureError?>()
        val errorLatch = CountDownLatch(1)
        capture.setOnError {
            error.set(it)
            errorLatch.countDown()
        }

        capture.start()

        assertTrue(errorLatch.await(1, TimeUnit.SECONDS))
        assertTrue(error.get() is AudioCaptureError.PermissionDenied)
        assertEquals(0, routes.monitors.size)
        capture.close()
    }

    @Test
    fun `block listener failure is reported as ReadFailed without escaping`() {
        val record = FakeAudioRecordHandle(sampleRate = 48_000)
        val capture = capture(record, FakeAudioRouteMonitorFactory())
        val error = AtomicReference<AudioCaptureError?>()
        val errorLatch = CountDownLatch(1)
        capture.setOnBlock { throw IllegalStateException("block boom") }
        capture.setOnError {
            error.set(it)
            errorLatch.countDown()
        }

        capture.start()

        assertTrue(errorLatch.await(2, TimeUnit.SECONDS))
        val failure = error.get() as AudioCaptureError.ReadFailed
        assertTrue(failure.message.contains("block processing failed"))
        assertTrue(record.stopCalls.get() >= 1)
        capture.close()
        assertEquals(1, record.releaseCalls.get())
    }

    @Test
    fun `error listener failure does not escape start`() {
        val record = FakeAudioRecordHandle(sampleRate = 48_000).apply {
            startFailure = SecurityException("Microphone permission was revoked")
        }
        val capture = capture(record, FakeAudioRouteMonitorFactory())
        capture.setOnError { throw IllegalStateException("listener boom") }

        capture.start()

        assertEquals(1, record.startCalls.get())
        assertTrue(record.stopCalls.get() >= 1)
        capture.close()
        assertEquals(1, record.releaseCalls.get())
    }

    @Test
    fun `a block completed after stop is not delivered`() {
        val record = BlockingAudioRecordHandle()
        val capture = capture(record, FakeAudioRouteMonitorFactory())
        val delivered = AtomicInteger()
        capture.setOnBlock { delivered.incrementAndGet() }

        capture.start()
        assertTrue(record.awaitReadStarted())

        capture.stop()

        assertEquals(0, delivered.get())
        capture.close()
    }

    private fun capture(
        record: AudioRecordHandle,
        routes: FakeAudioRouteMonitorFactory
    ): AudioRecordCapture = AudioRecordCapture(
        format = AudioFormatInfo(
            sampleRate = record.sampleRate,
            channels = 1,
            encodingBits = 16,
            sourceName = "TEST"
        ),
        record = record,
        routeMonitorFactory = routes,
        clock = { 1_000_000_000L },
        captureLease = AtomicAudioCaptureLease()
    )

    private fun awaitUntil(timeoutMs: Long, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(5)
        }
        assertTrue("Condition was not met within $timeoutMs ms", condition())
    }

    private class BlockingAudioRecordHandle(
        override val sampleRate: Int = 48_000
    ) : AudioRecordHandle {
        private val readStarted = CountDownLatch(1)
        private val released = CountDownLatch(1)

        override fun startRecording() = Unit

        override fun stop() = released.countDown()

        override fun read(destination: ShortArray, offset: Int, length: Int): Int {
            readStarted.countDown()
            released.await(2, TimeUnit.SECONDS)
            destination.fill(0, offset, offset + length)
            return length
        }

        override fun release() {
            released.countDown()
        }

        fun awaitReadStarted(timeoutMs: Long = 2_000): Boolean =
            readStarted.await(timeoutMs, TimeUnit.MILLISECONDS)
    }
}
