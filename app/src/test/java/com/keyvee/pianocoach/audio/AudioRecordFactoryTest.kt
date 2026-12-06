package com.keyvee.pianocoach.audio

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRecordFactoryTest {
    @Test
    fun `falls back from unprocessed 48k through mic 44_1k`() {
        val micFallback = FakeAudioRecordHandle(sampleRate = 44_100)
        val platform = FakeAudioRecordPlatform(
            openRecordProvider = { source, sampleRate, _ ->
                if (
                    source == DEFAULT_AUDIO_SOURCES[1].value &&
                    sampleRate == 44_100
                ) {
                    micFallback
                } else {
                    null
                }
            }
        )
        val factory = factory(platform)

        val capture = factory.create()

        assertEquals("MIC", capture.format.sourceName)
        assertEquals(44_100, capture.format.sampleRate)
        assertEquals(
            listOf(
                OpenRecordCall(DEFAULT_AUDIO_SOURCES[0].value, 48_000, 4_096),
                OpenRecordCall(DEFAULT_AUDIO_SOURCES[0].value, 44_100, 4_096),
                OpenRecordCall(DEFAULT_AUDIO_SOURCES[1].value, 48_000, 4_096),
                OpenRecordCall(DEFAULT_AUDIO_SOURCES[1].value, 44_100, 4_096)
            ),
            platform.openCalls
        )

        capture.close()
        assertEquals(1, micFallback.releaseCalls.get())
    }

    @Test
    fun `uses actual AudioRecord sample rate and at least twice minimum buffer`() {
        val record = FakeAudioRecordHandle(sampleRate = 44_100)
        val platform = FakeAudioRecordPlatform(
            minBufferSizeProvider = { 2_048 },
            openRecordProvider = { _, _, _ -> record }
        )
        val factory = factory(platform)

        val capture = factory.create()

        assertEquals(44_100, capture.format.sampleRate)
        assertEquals("UNPROCESSED", capture.format.sourceName)
        assertEquals(4_096, platform.openCalls.single().bufferSizeBytes)
        assertTrue(platform.openCalls.single().bufferSizeBytes >= 2_048 * 2)

        capture.close()
    }

    @Test
    fun `default rate list is used for an empty preference`() {
        val platform = FakeAudioRecordPlatform(
            openRecordProvider = { _, _, _ -> null }
        )

        factory(platform).create(emptyList())

        assertEquals(
            listOf(48_000, 44_100, 48_000, 44_100),
            platform.minBufferCalls
        )
    }

    @Test
    fun `permission denial is reported without opening AudioRecord`() {
        val platform = FakeAudioRecordPlatform(hasPermission = false)
        val capture = factory(platform).create()
        val error = AtomicReference<AudioCaptureError?>()
        val latch = CountDownLatch(1)
        capture.setOnError {
            error.set(it)
            latch.countDown()
        }

        capture.start()

        assertTrue(latch.await(1, TimeUnit.SECONDS))
        assertTrue(error.get() is AudioCaptureError.PermissionDenied)
        assertEquals(emptyList<OpenRecordCall>(), platform.openCalls)
        capture.close()
    }

    @Test
    fun `all initialization failures produce a clear InitializationFailed`() {
        val platform = FakeAudioRecordPlatform(
            minBufferSizeProvider = { -2 },
            openRecordProvider = { _, _, _ -> null }
        )
        val capture = factory(platform).create()
        val error = AtomicReference<AudioCaptureError?>()
        val latch = CountDownLatch(1)
        capture.setOnError {
            error.set(it)
            latch.countDown()
        }

        capture.start()

        assertTrue(latch.await(1, TimeUnit.SECONDS))
        val failure = error.get() as AudioCaptureError.InitializationFailed
        assertTrue(failure.message.contains("Unable to initialize AudioRecord"))
        assertTrue(failure.message.contains("unsupported sample rate"))
        assertEquals(0, capture.format.sampleRate)
        capture.close()
    }

    private fun factory(platform: FakeAudioRecordPlatform): AudioRecordFactory =
        AudioRecordFactory(
            platform = platform,
            routeMonitorFactory = FakeAudioRouteMonitorFactory(),
            clock = { 1_000_000_000L },
            captureLease = AtomicAudioCaptureLease()
        )
}
