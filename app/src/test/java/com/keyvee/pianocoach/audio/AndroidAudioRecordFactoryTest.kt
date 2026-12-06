package com.keyvee.pianocoach.audio

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidAudioRecordFactoryTest {
    @Test
    fun `android factory reports missing record permission before opening a stream`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val capture = AudioRecordFactory(context).create()
        val error = AtomicReference<AudioCaptureError?>()
        val latch = CountDownLatch(1)
        capture.setOnError {
            error.set(it)
            latch.countDown()
        }

        capture.start()

        assertTrue(latch.await(1, TimeUnit.SECONDS))
        assertTrue(error.get() is AudioCaptureError.PermissionDenied)
        assertEquals(0, capture.format.sampleRate)
        capture.close()
    }
}
