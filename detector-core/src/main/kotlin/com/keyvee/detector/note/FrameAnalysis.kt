package com.keyvee.detector.note

import com.keyvee.detector.engine.FrameFeatures
import com.keyvee.detector.engine.NoteScore

/**
 * One analyzed note window. [expectedMidis] is the full chart set; monophonic
 * steps contain exactly one note.
 */
data class FrameAnalysis(
    val expectedMidis: List<Int>,
    val scores: List<NoteScore>,
    val bestMidi: Int,
    val bestRank: Double,
    val secondRank: Double,
    val features: FrameFeatures
) {
    init {
        require(expectedMidis.isNotEmpty()) { "expectedMidis must not be empty" }
    }

    /** Primary (lowest) expected note, retained for monophonic callers and logs. */
    val expectedMidi: Int
        get() = expectedMidis.first()

    val isPolyphonic: Boolean
        get() = expectedMidis.size > 1

    fun scoreFor(midi: Int): NoteScore? = scores.firstOrNull { it.midi == midi }

    fun expectedScores(): List<NoteScore> = expectedMidis.mapNotNull(::scoreFor)

    constructor(
        expectedMidi: Int,
        scores: List<NoteScore>,
        bestMidi: Int,
        bestRank: Double,
        secondRank: Double,
        features: FrameFeatures
    ) : this(
        expectedMidis = listOf(expectedMidi),
        scores = scores,
        bestMidi = bestMidi,
        bestRank = bestRank,
        secondRank = secondRank,
        features = features
    )
}
