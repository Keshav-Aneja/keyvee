package com.keyvee.pianocoach.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRouteChangeGateTest {
    @Test
    fun `startup device churn becomes the baseline instead of a route error`() {
        var now = 0L
        val gate = AudioRouteChangeGate(settleMs = 1_000, clock = { now })
        gate.start(emptySet())

        now = 200
        assertFalse(gate.update(setOf(8)))

        now = 1_000
        assertFalse(gate.update(setOf(8)))
    }

    @Test
    fun `real input set changes after settling are reported once per change`() {
        var now = 0L
        val gate = AudioRouteChangeGate(settleMs = 1_000, clock = { now })
        gate.start(setOf(8))
        now = 1_001

        assertFalse(gate.update(setOf(8)))
        assertTrue(gate.update(setOf(8, 12)))
        assertFalse(gate.update(setOf(8, 12)))
        assertTrue(gate.update(setOf(12)))
        assertFalse(gate.update(setOf(12)))
    }

    @Test
    fun `stopped gate never reports a change`() {
        var now = 2_000L
        val gate = AudioRouteChangeGate(settleMs = 1_000, clock = { now })
        gate.start(setOf(8))
        gate.stop()

        now = 5_000
        assertFalse(gate.update(setOf(8, 12)))
    }
}
