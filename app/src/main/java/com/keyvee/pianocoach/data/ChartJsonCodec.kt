package com.keyvee.pianocoach.data

import com.keyvee.chart.Chart
import kotlinx.serialization.json.Json

object ChartJsonCodec {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(chart: Chart): String = json.encodeToString(Chart.serializer(), chart)

    fun decode(value: String): Chart = json.decodeFromString(Chart.serializer(), value)

    fun decodeOrNull(value: String): Chart? =
        runCatching { decode(value) }.getOrNull()
}
