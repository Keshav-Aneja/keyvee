package com.keyvee.detector.note

import com.keyvee.detector.engine.Decision

/**
 * Result of applying the decision policy to one note window.
 *
 * Monophonic callers may keep using [detectedMidi]; polyphonic callers use the
 * full sets. [missingMidis] and [extraMidis] are for hints/lab logs and are
 * empty for a clean monophonic result.
 */
data class Verification(
    val decision: Decision,
    val detectedMidis: List<Int> = emptyList(),
    val missingMidis: List<Int> = emptyList(),
    val extraMidis: List<Int> = emptyList()
) {
    val detectedMidi: Int?
        get() = detectedMidis.firstOrNull()

    constructor(decision: Decision, detectedMidi: Int?) : this(
        decision = decision,
        detectedMidis = detectedMidi?.let { listOf(it) } ?: emptyList()
    )

    companion object {
        fun none(): Verification = Verification(Decision.NONE)
    }
}
