package com.keyvee.chart

import kotlinx.serialization.Serializable

@Serializable
data class ChartNote(
    val index: Int,
    val midi: Int,
    val expectedMidis: List<Int> = listOf(midi),
    val startMs: Long,
    val durationMs: Long,
    val velocity: Int
)
