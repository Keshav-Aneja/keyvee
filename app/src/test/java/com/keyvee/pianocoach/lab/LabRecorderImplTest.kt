package com.keyvee.pianocoach.lab

import com.keyvee.detector.engine.Decision
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LabRecorderImplTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val fixedClock = Clock.fixed(
        Instant.parse("2026-12-06T10:30:00Z"),
        ZoneOffset.UTC
    )

    @Test
    fun `detection converts to stable log fields`() {
        val event = testDetectionEvent(
            decision = Decision.WRONG,
            expectedMidis = listOf(60, 64),
            detectedMidis = listOf(61),
            decisionTimeMs = 1_234.6,
            latencyMs = 42.25,
            expectedScoreDb = 18.2,
            bestScoreDb = 14.1
        )

        val record = event.toLabEventRecord()

        assertEquals(1_235L, record.tMs)
        assertEquals(listOf(60, 64), record.expectedMidis)
        assertEquals(listOf(61), record.detectedMidis)
        assertEquals("wrong", record.decision)
        assertEquals(18.2, record.expectedScoreDb, 0.0)
        assertEquals(14.1, record.bestScoreDb, 0.0)
        assertTrue(record.onset)
        assertEquals(42.25, record.latencyMs, 0.0)
        assertNull(record.label)
        assertEquals(listOf(60, 64), record.missingMidis)
        assertEquals(listOf(61), record.extraMidis)
        assertEquals(1, record.noteCount)
        assertEquals(2, record.chordSize)
    }

    @Test
    fun `chord event sets are sorted distinct and keep detector missing extra`() {
        val event = testDetectionEvent(
            decision = Decision.WRONG,
            expectedMidis = listOf(67, 60, 64, 60),
            detectedMidis = listOf(72, 60, 60),
            missingMidis = listOf(67, 64, 67),
            extraMidis = listOf(72, 72, 74)
        )

        val record = event.toLabEventRecord()

        assertEquals(listOf(60, 64, 67), record.expectedMidis)
        assertEquals(listOf(60, 72), record.detectedMidis)
        assertEquals(listOf(64, 67), record.missingMidis)
        assertEquals(listOf(72), record.extraMidis)
        assertEquals(2, record.noteCount)
        assertEquals(3, record.chordSize)
    }

    @Test
    fun `soft check events are marked as lacking an onset`() {
        val record = testDetectionEvent(onsetFlux = 0.0).toLabEventRecord()
        assertFalse(record.onset)
    }

    @Test
    fun `records event label and two-sided clip when audio enabled`() {
        val cache = temporaryFolder.newFolder("cache")
        val recorder = LabRecorderImpl(
            cacheRoot = cache,
            config = testConfig(recordAudioByDefault = true),
            clock = fixedClock
        )
        recorder.start("session-1")

        recorder.onBlock(testAudioBlock(100, tNanos = 0L) { 0.1f })
        recorder.onBlock(testAudioBlock(100, tNanos = 100_000_000L) { 0.2f })
        recorder.onDetection(
            testDetectionEvent(
                expectedMidis = listOf(60),
                detectedMidis = listOf(60),
                decisionTimeMs = 900.0
            )
        )
        recorder.labelLast(LabLabel.FALSE_POSITIVE)
        recorder.onBlock(testAudioBlock(100, tNanos = 200_000_000L) { 0.3f })

        assertEquals(1, recorder.audioFiles.size)
        val clip = recorder.audioFiles.single()
        assertEquals(
            File(cache, "lab/session-1/audio/0001.wav").canonicalFile,
            clip.canonicalFile
        )
        assertEquals(listOf("audio/0001.wav"), recorder.audioRelativePaths)
        assertTrue(clip.isFile)
        assertEquals(44 + 200 * 2, clip.length().toInt())

        val log = recorder.stop()
        assertEquals("session-1", log.sessionId)
        assertEquals("2026-12-06T10:30:00Z", log.createdAt)
        assertEquals(TEST_DEVICE, log.device)
        assertEquals(TEST_SETTINGS, log.settings)
        assertEquals(1, log.events.size)
        assertEquals(900L, log.events.single().tMs)
        assertEquals(LabLabel.FALSE_POSITIVE, log.events.single().label)
        assertEquals(listOf("audio/0001.wav"), log.audio)
    }

    @Test
    fun `audio is off by default and events are still logged`() {
        val cache = temporaryFolder.newFolder("cache-default")
        val recorder = LabRecorderImpl(
            cacheRoot = cache,
            config = testConfig(recordAudioByDefault = false),
            clock = fixedClock
        )
        recorder.start("session-default")

        recorder.onBlock(testAudioBlock(100))
        recorder.onDetection(testDetectionEvent())

        assertTrue(recorder.audioFiles.isEmpty())
        val log = recorder.stop()
        assertEquals(1, log.events.size)
        assertTrue(log.audio.isEmpty())
        assertFalse(File(cache, "lab/session-default/audio/0001.wav").exists())
    }

    @Test
    fun `labels apply to the latest event only`() {
        val cache = temporaryFolder.newFolder("cache-labels")
        val recorder = LabRecorderImpl(cache, testConfig(), fixedClock)
        recorder.start("session-labels")

        recorder.onDetection(testDetectionEvent(decisionTimeMs = 100.0))
        recorder.labelLast(LabLabel.CORRECT)
        recorder.onDetection(testDetectionEvent(decisionTimeMs = 200.0))
        recorder.labelLast(LabLabel.FALSE_NEGATIVE)

        val labels = recorder.stop().events.map { it.label }
        assertEquals(listOf(LabLabel.CORRECT, LabLabel.FALSE_NEGATIVE), labels)
    }

    @Test
    fun `label updates a chord event without losing its sets`() {
        val cache = temporaryFolder.newFolder("cache-chord-label")
        val recorder = LabRecorderImpl(cache, testConfig(), fixedClock)
        recorder.start("session-chord-label")

        recorder.onDetection(
            testDetectionEvent(
                decision = Decision.WRONG,
                expectedMidis = listOf(60, 64, 67),
                detectedMidis = listOf(60, 64),
                missingMidis = listOf(67)
            )
        )
        recorder.labelLast(LabLabel.FALSE_NEGATIVE)

        val event = recorder.stop().events.single()
        assertEquals(LabLabel.FALSE_NEGATIVE, event.label)
        assertEquals(listOf(60, 64, 67), event.expectedMidis)
        assertEquals(listOf(60, 64), event.detectedMidis)
        assertEquals(listOf(67), event.missingMidis)
        assertEquals(2, event.noteCount)
        assertEquals(3, event.chordSize)
    }

    @Test
    fun `stopping mid post-roll writes partial clip`() {
        val cache = temporaryFolder.newFolder("cache-partial")
        val recorder = LabRecorderImpl(
            cache,
            testConfig(recordAudioByDefault = true),
            fixedClock
        )
        recorder.start("session-partial")

        recorder.onBlock(testAudioBlock(100))
        recorder.onDetection(testDetectionEvent())
        recorder.onBlock(testAudioBlock(50))

        val log = recorder.stop()

        assertEquals(listOf("audio/0001.wav"), log.audio)
        val clip = recorder.audioFiles.single()
        assertEquals(44 + 150 * 2, clip.length().toInt())
    }

    @Test
    fun `toggling recording controls clip capture without dropping events`() {
        val cache = temporaryFolder.newFolder("cache-toggle")
        val recorder = LabRecorderImpl(cache, testConfig(), fixedClock)
        recorder.start("session-toggle")

        recorder.onBlock(testAudioBlock(100))
        recorder.onDetection(testDetectionEvent(decisionTimeMs = 100.0))
        assertTrue(recorder.audioFiles.isEmpty())

        recorder.setAudioRecordingEnabled(true)
        recorder.onBlock(testAudioBlock(100))
        recorder.onDetection(testDetectionEvent(decisionTimeMs = 200.0))
        recorder.onBlock(testAudioBlock(100))
        recorder.setAudioRecordingEnabled(false)

        val log = recorder.stop()
        assertEquals(2, log.events.size)
        assertEquals(listOf("audio/0001.wav"), log.audio)
    }

    @Test
    fun `recording choice made before start applies to the session`() {
        val cache = temporaryFolder.newFolder("cache-toggle-before-start")
        val recorder = LabRecorderImpl(cache, testConfig(), fixedClock)
        recorder.setAudioRecordingEnabled(true)

        recorder.start("session-pre-toggle")
        recorder.onBlock(testAudioBlock(100))
        recorder.onDetection(testDetectionEvent())
        recorder.onBlock(testAudioBlock(100))

        assertTrue(recorder.audioIsRecording)
        assertEquals(listOf("audio/0001.wav"), recorder.stop().audio)
    }

    @Test
    fun `restarting the same session clears old clips and resets numbering`() {
        val cache = temporaryFolder.newFolder("cache-restart")
        val recorder = LabRecorderImpl(
            cache,
            testConfig(recordAudioByDefault = true),
            fixedClock
        )
        recorder.start("restart")
        recorder.onBlock(testAudioBlock(100))
        recorder.onDetection(testDetectionEvent())
        recorder.onBlock(testAudioBlock(100))
        assertTrue(recorder.audioFiles.single().isFile)

        val oldClip = recorder.audioFiles.single()
        recorder.start("restart")

        assertTrue(recorder.audioFiles.isEmpty())
        assertFalse(oldClip.exists())
        assertTrue(File(cache, "lab/restart/audio").isDirectory)
    }

    private fun testConfig(
        recordAudioByDefault: Boolean = false
    ): LabRecorderConfig = LabRecorderConfig(
        deviceInfo = TEST_DEVICE,
        settings = TEST_SETTINGS,
        preEventMs = 100L,
        postEventMs = 100L,
        recordAudioByDefault = recordAudioByDefault
    )
}
