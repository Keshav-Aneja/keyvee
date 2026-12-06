package com.keyvee.pianocoach.lab

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LabLogJsonTest {
    @Test
    fun `new log JSON carries chord sets and explicit counts`() {
        val event = testDetectionEvent(
            expectedMidis = listOf(64, 60, 67, 60),
            detectedMidis = listOf(72, 60, 60),
            missingMidis = listOf(67, 64, 67),
            extraMidis = listOf(72, 72, 74)
        ).toLabEventRecord()
        val log = LabLog(
            sessionId = "lab-chord-json",
            createdAt = "2026-12-06T10:00:00Z",
            device = TEST_DEVICE,
            settings = TEST_SETTINGS,
            events = listOf(event),
            audio = emptyList()
        )

        val json = LabJson.encodeToString(log)

        assertTrue(json.contains("\"missingMidis\": ["))
        assertTrue(json.contains("\"extraMidis\": ["))
        assertTrue(json.contains("\"noteCount\": 2"))
        assertTrue(json.contains("\"chordSize\": 3"))
        val parsed = LabJson.decodeFromString<LabLog>(json).events.single()
        assertEquals(listOf(60, 64, 67), parsed.expectedMidis)
        assertEquals(listOf(60, 72), parsed.detectedMidis)
        assertEquals(listOf(64, 67), parsed.missingMidis)
        assertEquals(listOf(72), parsed.extraMidis)
        assertEquals(2, parsed.noteCount)
        assertEquals(3, parsed.chordSize)
    }

    @Test
    fun `old v1 log without chord fields still decodes with derived defaults`() {
        val oldJson = """
            {
              "version": 1,
              "sessionId": "old-v1-session",
              "createdAt": "2026-12-06T10:00:00Z",
              "device": {
                "model": "Test Tablet",
                "android": "16",
                "sampleRate": 1000,
                "frameSize": 512,
                "hopSize": 256,
                "audioSource": "UNPROCESSED"
              },
              "settings": {
                "inputGain": 1.5,
                "noteThresholdDb": 12.0,
                "candidateRadius": 12
              },
              "events": [
                {
                  "tMs": 100,
                  "expectedMidis": [60, 64],
                  "detectedMidis": [60],
                  "decision": "wrong",
                  "expectedScoreDb": 18.0,
                  "bestScoreDb": 12.0,
                  "onset": true,
                  "latencyMs": 40.0
                }
              ],
              "audio": []
            }
        """.trimIndent()

        val parsed = LabJson.decodeFromString<LabLog>(oldJson)

        assertEquals("old-v1-session", parsed.sessionId)
        assertEquals(1, parsed.version)
        val event = parsed.events.single()
        assertEquals(listOf(60, 64), event.expectedMidis)
        assertEquals(listOf(60), event.detectedMidis)
        assertEquals(listOf(64), event.missingMidis)
        assertEquals(emptyList<Int>(), event.extraMidis)
        assertEquals(1, event.noteCount)
        assertEquals(2, event.chordSize)
    }
}
