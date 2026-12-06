package com.keyvee.chart

import java.nio.charset.StandardCharsets

internal object MidiTestBytes {
    fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

    fun concat(vararg parts: ByteArray): ByteArray {
        val result = ByteArray(parts.sumOf { it.size })
        var offset = 0
        for (part in parts) {
            part.copyInto(result, offset)
            offset += part.size
        }
        return result
    }

    fun ascii(text: String): ByteArray = text.toByteArray(StandardCharsets.US_ASCII)

    fun u16(value: Int): ByteArray = bytes((value ushr 8) and 0xFF, value and 0xFF)

    fun u24(value: Int): ByteArray = bytes(
        (value ushr 16) and 0xFF,
        (value ushr 8) and 0xFF,
        value and 0xFF
    )

    fun u32(value: Int): ByteArray = bytes(
        (value ushr 24) and 0xFF,
        (value ushr 16) and 0xFF,
        (value ushr 8) and 0xFF,
        value and 0xFF
    )

    fun vlq(value: Int): ByteArray {
        require(value >= 0)
        val encoded = mutableListOf(value and 0x7F)
        var remaining = value ushr 7
        while (remaining > 0) {
            encoded.add(0, (remaining and 0x7F) or 0x80)
            remaining = remaining ushr 7
        }
        return ByteArray(encoded.size) { encoded[it].toByte() }
    }

    fun header(
        format: Int = 0,
        trackCount: Int = 1,
        ppq: Int = 480,
        divisionOverride: Int? = null
    ): ByteArray = concat(
        ascii("MThd"),
        u32(6),
        u16(format),
        u16(trackCount),
        u16(divisionOverride ?: ppq)
    )

    fun track(payload: ByteArray): ByteArray = concat(
        ascii("MTrk"),
        u32(payload.size),
        payload
    )

    fun track(vararg payload: Int): ByteArray = track(bytes(*payload))

    fun file(
        format: Int = 0,
        ppq: Int = 480,
        tracks: List<ByteArray>,
        declaredTrackCount: Int = tracks.size,
        divisionOverride: Int? = null
    ): ByteArray = concat(
        header(format, declaredTrackCount, ppq, divisionOverride),
        *tracks.toTypedArray()
    )

    fun event(delta: Int, vararg message: Int): ByteArray = concat(vlq(delta), bytes(*message))

    fun noteOn(
        delta: Int,
        midi: Int,
        velocity: Int = 96,
        channel: Int = 0
    ): ByteArray = event(delta, 0x90 or channel, midi, velocity)

    fun noteOff(
        delta: Int,
        midi: Int,
        velocity: Int = 0,
        channel: Int = 0
    ): ByteArray = event(delta, 0x80 or channel, midi, velocity)

    fun meta(type: Int, vararg data: Int): ByteArray {
        val payload = bytes(*data)
        return concat(bytes(0xFF, type), vlq(payload.size), payload)
    }

    fun metaEvent(delta: Int, type: Int, vararg data: Int): ByteArray =
        concat(vlq(delta), meta(type, *data))

    fun trackName(name: String, delta: Int = 0): ByteArray {
        val payload = name.toByteArray(StandardCharsets.UTF_8)
        return concat(vlq(delta), bytes(0xFF, 0x03), vlq(payload.size), payload)
    }

    fun tempo(microsecondsPerQuarter: Int, delta: Int = 0): ByteArray {
        val payload = u24(microsecondsPerQuarter)
        return concat(
            vlq(delta),
            bytes(0xFF, 0x51, 3),
            payload
        )
    }

    fun timeSignature(delta: Int = 0): ByteArray = metaEvent(delta, 0x58, 4, 2, 24, 8)

    fun endOfTrack(delta: Int = 0): ByteArray = metaEvent(delta, 0x2F)
}
