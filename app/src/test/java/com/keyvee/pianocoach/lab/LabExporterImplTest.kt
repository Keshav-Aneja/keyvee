package com.keyvee.pianocoach.lab

import com.keyvee.detector.engine.Decision
import java.io.File
import java.util.zip.ZipFile
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LabExporterImplTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `zip contains normalized audio entries and valid labeled JSON`() {
        val cache = temporaryFolder.newFolder("cache")
        val sessionDir = File(cache, "lab/session-1/audio").apply { mkdirs() }
        val first = File(sessionDir, "first.wav").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val second = File(sessionDir, "second.wav").apply { writeBytes(byteArrayOf(4, 5, 6, 7)) }
        val event = testDetectionEvent(
            decision = Decision.WRONG,
            expectedMidis = listOf(60, 64),
            detectedMidis = listOf(61),
            expectedScoreDb = 18.25,
            bestScoreDb = 14.5
        ).toLabEventRecord(LabLabel.FALSE_POSITIVE)
        val log = LabLog(
            sessionId = "session-1",
            createdAt = "2026-12-06T10:00:00Z",
            device = TEST_DEVICE,
            settings = TEST_SETTINGS,
            events = listOf(event),
            audio = listOf("stale/path.wav")
        )
        val exporter = LabExporterImpl(cache)

        val zipFile = exporter.export(log, listOf(first, second))

        assertTrue(zipFile.isFile)
        assertEquals(exporter.exportsDirectory.canonicalFile, zipFile.parentFile!!.canonicalFile)
        ZIP.newZipFile(zipFile) { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertEquals(
                setOf("session.json", "audio/0001.wav", "audio/0002.wav"),
                names
            )
            assertArrayEquals(
                first.readBytes(),
                zip.getInputStream(zip.getEntry("audio/0001.wav")).use { it.readBytes() }
            )
            assertArrayEquals(
                second.readBytes(),
                zip.getInputStream(zip.getEntry("audio/0002.wav")).use { it.readBytes() }
            )

            val json = zip.getInputStream(zip.getEntry("session.json"))
                .use { it.readBytes().toString(Charsets.UTF_8) }
            val parsed = LabJson.decodeFromString<LabLog>(json)
            assertEquals("session-1", parsed.sessionId)
            assertEquals(
                listOf("audio/0001.wav", "audio/0002.wav"),
                parsed.audio
            )
            assertEquals(1, parsed.events.size)
            assertEquals(listOf(60, 64), parsed.events.single().expectedMidis)
            assertEquals(listOf(61), parsed.events.single().detectedMidis)
            assertEquals(listOf(60, 64), parsed.events.single().missingMidis)
            assertEquals(listOf(61), parsed.events.single().extraMidis)
            assertEquals(1, parsed.events.single().noteCount)
            assertEquals(2, parsed.events.single().chordSize)
            assertEquals("wrong", parsed.events.single().decision)
            assertEquals(18.25, parsed.events.single().expectedScoreDb, 0.0001)
            assertEquals(LabLabel.FALSE_POSITIVE, parsed.events.single().label)
            assertTrue(json.contains("\"false_positive\""))
            assertTrue(json.contains("\"missingMidis\""))
            assertTrue(json.contains("\"extraMidis\""))
            assertTrue(json.contains("\"noteCount\""))
            assertTrue(json.contains("\"chordSize\""))
        }
    }

    @Test
    fun `zip can omit audio clips`() {
        val cache = temporaryFolder.newFolder("cache-no-audio")
        val exporter = LabExporterImpl(cache)
        val log = LabLog(
            sessionId = "session-2",
            createdAt = "2026-12-06T10:00:00Z",
            device = TEST_DEVICE,
            settings = TEST_SETTINGS,
            events = emptyList(),
            audio = emptyList()
        )

        val zipFile = exporter.export(log, emptyList())

        ZIP.newZipFile(zipFile) { zip ->
            assertEquals(listOf("session.json"), zip.entries().asSequence().map { it.name }.toList())
            val parsed = zip.getInputStream(zip.getEntry("session.json"))
                .use { LabJson.decodeFromString<LabLog>(it.readBytes().toString(Charsets.UTF_8)) }
            assertTrue(parsed.audio.isEmpty())
        }
    }

    @Test
    fun `clear deletes only lab and exports cache subtrees`() {
        val cache = temporaryFolder.newFolder("cache-clear")
        val labFile = File(cache, "lab/session/audio/0001.wav").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1))
        }
        val exportFile = File(cache, "exports/lab-export.zip").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(2))
        }
        val unrelated = File(cache, "other/keep.txt").apply {
            parentFile?.mkdirs()
            writeText("keep")
        }

        LabExporterImpl(cache).clear()

        assertFalse(labFile.exists())
        assertFalse(exportFile.exists())
        assertFalse(File(cache, "lab").exists())
        assertFalse(File(cache, "exports").exists())
        assertTrue(unrelated.isFile)
        assertEquals("keep", unrelated.readText())
        assertTrue(cache.isDirectory)
    }

    @Test
    fun `clear tolerates missing lab directories`() {
        val cache = temporaryFolder.newFolder("cache-empty")
        LabExporterImpl(cache).clear()
        assertNotNull(cache)
        assertFalse(File(cache, "lab").exists())
        assertFalse(File(cache, "exports").exists())
    }
}

private object ZIP {
    fun <T> newZipFile(file: File, block: (ZipFile) -> T): T =
        ZipFile(file).use(block)
}
