package com.keyvee.practice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PracticeContractsTest {
    @Test
    fun `snapshot defaults are silent and incomplete`() {
        val snapshot = PracticeSnapshot(
            phase = PracticePhase.IDLE,
            stepIndex = 0,
            totalSteps = 3,
            expectedMidis = listOf(60)
        )

        assertEquals(emptyList(), snapshot.heardMidis)
        assertEquals(0, snapshot.firstTryCorrect)
        assertEquals(0, snapshot.wrongAttempts)
        assertFalse(snapshot.completed)
    }

    @Test
    fun `practice config uses design defaults`() {
        val config = PracticeConfig()

        assertEquals(450, config.fallDurationMs)
        assertEquals(150, config.advanceDelayMs)
    }
}
