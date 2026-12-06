package com.keyvee.chart

import java.nio.charset.StandardCharsets
import kotlin.math.roundToLong

/**
 * Small, dependency-free Standard MIDI File parser for format 0 and format 1 files
 * with PPQ timing.
 *
 * The parser deliberately stops at the SMF feature set required by Keyvee Piano
 * Coach. Tempo events are merged across all tracks into one tick-to-millisecond
 * timeline. Overlapping repeats of the same channel and note are matched FIFO.
 * Unmatched note-ons are closed at the end of their track.
 */
class SmfMidiParser : SmfParser {
    override fun parse(bytes: ByteArray): ParsedMidi {
        return try {
            parseInternal(bytes)
        } catch (e: MidiParseException) {
            throw e
        } catch (e: RuntimeException) {
            throw corrupt(e)
        }
    }

    private fun parseInternal(bytes: ByteArray): ParsedMidi {
        if (bytes.size < 4 || !bytes.hasAscii(0, "MThd")) {
            throw MidiParseException(MidiError.NOT_MIDI, MidiMessages.NOT_MIDI)
        }

        val headerReader = Reader(bytes)
        headerReader.skip(4)
        if (headerReader.remaining < 8) throw corrupt()

        val headerLength = headerReader.readUInt32()
        if (headerLength < 6) throw corrupt()
        if (headerLength > headerReader.remaining) throw corrupt()

        val format = headerReader.readUInt16()
        val declaredTrackCount = headerReader.readUInt16()
        val division = headerReader.readUInt16()

        if (format == 2) {
            throw MidiParseException(MidiError.FORMAT_2, MidiMessages.FORMAT_2)
        }
        if (format !in 0..1) throw corrupt()
        if (division and 0x8000 != 0) {
            throw MidiParseException(MidiError.SMPTE, MidiMessages.SMPTE)
        }

        val ppq = division and 0x7FFF
        if (ppq == 0) throw corrupt()
        if (declaredTrackCount == 0) throw corrupt()
        headerReader.skip((headerLength - 6).toInt())

        val parsedTracks = mutableListOf<ParsedTrack>()
        val tempoEvents = mutableListOf<TempoEvent>()

        while (headerReader.remaining > 0) {
            if (headerReader.remaining < 8) throw corrupt()
            val chunkId = headerReader.readAscii(4)
            val chunkLength = headerReader.readUInt32()
            if (chunkLength > headerReader.remaining) throw corrupt()

            val chunk = headerReader.readSlice(chunkLength)
            if (chunkId == "MTrk") {
                val track = parseTrack(chunk, parsedTracks.size)
                parsedTracks += track
                tempoEvents += track.tempoEvents
            }
        }

        if (parsedTracks.size != declaredTrackCount) throw corrupt()

        val tempoMap = TempoMap(ppq, tempoEvents)
        val notesByTrack = LinkedHashMap<Int, List<MidiNote>>(parsedTracks.size)
        val trackInfos = parsedTracks.map { track ->
            val notes = track.notes
                .sortedWith(compareBy<RawNote> { it.startTick }.thenBy { it.sequence })
                .map { note ->
                    val startMs = tempoMap.millisecondsAt(note.startTick)
                    val endMs = tempoMap.millisecondsAt(note.endTick)
                    MidiNote(
                        startMs = startMs,
                        durationMs = endMs - startMs,
                        midi = note.midi,
                        velocity = note.velocity,
                        channel = note.channel
                    )
                }
            notesByTrack[track.index] = notes

            MidiTrackInfo(
                index = track.index,
                name = track.name,
                channels = track.channels.toSet(),
                noteCount = notes.size,
                minMidi = notes.minOfOrNull { it.midi },
                maxMidi = notes.maxOfOrNull { it.midi },
                averageMidi = notes.takeIf { it.isNotEmpty() }
                    ?.map { it.midi }
                    ?.average(),
                isPercussion = track.channels.contains(PERCUSSION_CHANNEL)
            )
        }

        return ParsedMidi(
            format = format,
            ppq = ppq,
            tracks = trackInfos,
            notesByTrack = notesByTrack
        )
    }

    private fun parseTrack(bytes: ByteArray, index: Int): ParsedTrack {
        val reader = Reader(bytes)
        val notes = mutableListOf<RawNote>()
        val tempoEvents = mutableListOf<TempoEvent>()
        val channels = linkedSetOf<Int>()
        val openNotes = HashMap<Int, ArrayDeque<PendingNote>>()

        var tick = 0L
        var runningStatus = -1
        var trackName: String? = null
        var noteSequence = 0L

        fun closeNote(pending: PendingNote, endTick: Long) {
            notes += RawNote(
                startTick = pending.startTick,
                endTick = endTick,
                midi = pending.midi,
                velocity = pending.velocity,
                channel = pending.channel,
                sequence = pending.sequence
            )
        }

        fun closeAll(endTick: Long) {
            for (queue in openNotes.values) {
                while (queue.isNotEmpty()) closeNote(queue.removeFirst(), endTick)
            }
            openNotes.clear()
        }

        var reachedEndOfTrack = false
        while (reader.remaining > 0) {
            tick = addDelta(tick, reader.readVlq())

            val first = reader.readByte()
            val status: Int
            var firstData: Int? = null
            if (first < 0x80) {
                if (runningStatus < 0) throw corrupt()
                status = runningStatus
                firstData = first
            } else {
                status = first
                when (status) {
                    in 0x80..0xEF -> runningStatus = status
                    in 0xF8..0xFE -> Unit // System real-time messages preserve running status.
                    else -> runningStatus = -1
                }
            }

            when {
                status < 0xF0 -> {
                    val messageType = status and 0xF0
                    val dataLength = if (messageType == 0xC0 || messageType == 0xD0) 1 else 2
                    val data1 = firstData ?: reader.readDataByte()
                    val data2 = if (dataLength == 2) reader.readDataByte() else 0
                    val channel = status and 0x0F
                    channels += channel

                    when (messageType) {
                        0x80 -> {
                            closeMatching(openNotes, channel, data1, tick) { closeNote(it, tick) }
                        }

                        0x90 -> {
                            if (data2 == 0) {
                                closeMatching(openNotes, channel, data1, tick) { closeNote(it, tick) }
                            } else {
                                val key = noteKey(channel, data1)
                                openNotes.getOrPut(key) { ArrayDeque() }.addLast(
                                    PendingNote(
                                        startTick = tick,
                                        midi = data1,
                                        velocity = data2,
                                        channel = channel,
                                        sequence = noteSequence++
                                    )
                                )
                            }
                        }
                    }
                }

                status == 0xFF -> {
                    val metaType = reader.readByte()
                    val length = reader.readVlqLength()
                    when (metaType) {
                        0x2F -> {
                            if (length != 0) throw corrupt()
                            reachedEndOfTrack = true
                        }

                        0x51 -> {
                            if (length != 3) throw corrupt()
                            val tempo = reader.readUnsigned24()
                            if (tempo == 0) throw corrupt()
                            tempoEvents += TempoEvent(tick, tempo)
                        }

                        0x03 -> {
                            val payload = reader.readBytes(length)
                            if (trackName == null && payload.isNotEmpty()) {
                                trackName = String(payload, StandardCharsets.UTF_8)
                            }
                        }

                        0x58 -> {
                            if (length != 4) throw corrupt()
                            reader.skip(length)
                        }

                        else -> reader.skip(length)
                    }
                }

                status == 0xF0 || status == 0xF7 -> {
                    reader.skip(reader.readVlqLength())
                }

                status == 0xF1 || status == 0xF3 -> reader.skip(1)
                status == 0xF2 -> reader.skip(2)
                status == 0xF6 ||
                    status == 0xF8 ||
                    status == 0xFA ||
                    status == 0xFB ||
                    status == 0xFC ||
                    status == 0xFE -> Unit

                else -> throw corrupt()
            }

            if (reachedEndOfTrack) break
        }

        // A chunk boundary is a usable end-of-track even when the optional EOT meta
        // event is absent. This is forgiving of files written by older sequencers.
        closeAll(tick)

        return ParsedTrack(
            index = index,
            name = trackName,
            channels = channels,
            notes = notes,
            tempoEvents = tempoEvents
        )
    }

    private fun closeMatching(
        openNotes: MutableMap<Int, ArrayDeque<PendingNote>>,
        channel: Int,
        midi: Int,
        endTick: Long,
        close: (PendingNote) -> Unit
    ) {
        val key = noteKey(channel, midi)
        val queue = openNotes[key] ?: return
        val pending = queue.removeFirstOrNull() ?: return
        close(pending)
        if (queue.isEmpty()) openNotes.remove(key)
    }

    private fun addDelta(tick: Long, delta: Long): Long {
        return try {
            Math.addExact(tick, delta)
        } catch (e: ArithmeticException) {
            throw corrupt(e)
        }
    }

    private fun noteKey(channel: Int, midi: Int): Int = (channel shl 7) or midi

    private fun corrupt(cause: Throwable? = null): MidiParseException {
        return MidiParseException(MidiError.TRUNCATED, MidiMessages.CORRUPT, cause)
    }

    private data class PendingNote(
        val startTick: Long,
        val midi: Int,
        val velocity: Int,
        val channel: Int,
        val sequence: Long
    )

    private data class RawNote(
        val startTick: Long,
        val endTick: Long,
        val midi: Int,
        val velocity: Int,
        val channel: Int,
        val sequence: Long
    )

    private data class ParsedTrack(
        val index: Int,
        val name: String?,
        val channels: Set<Int>,
        val notes: List<RawNote>,
        val tempoEvents: List<TempoEvent>
    )

    private data class TempoEvent(
        val tick: Long,
        val microsecondsPerQuarter: Int
    )

    private class TempoMap(
        private val ppq: Int,
        tempoEvents: List<TempoEvent>
    ) {
        private data class Segment(
            val startTick: Long,
            val microsecondsPerQuarter: Int,
            val startMs: Double
        )

        private val segments: List<Segment>

        init {
            val effectiveTempo = sortedMapOf<Long, Int>()
            for (event in tempoEvents.sortedBy { it.tick }) {
                effectiveTempo[event.tick] = event.microsecondsPerQuarter
            }
            if (effectiveTempo.isEmpty() || !effectiveTempo.containsKey(0L)) {
                effectiveTempo[0L] = DEFAULT_TEMPO
            }

            val ticks = effectiveTempo.keys.toList()
            val built = ArrayList<Segment>(ticks.size)
            var elapsedMs = 0.0
            for ((position, tempoTick) in ticks.withIndex()) {
                if (position > 0) {
                    val previousTick = ticks[position - 1]
                    val previousTempo = effectiveTempo.getValue(previousTick)
                    elapsedMs +=
                        (tempoTick - previousTick) * previousTempo.toDouble() / ppq / 1000.0
                }
                built += Segment(
                    startTick = tempoTick,
                    microsecondsPerQuarter = effectiveTempo.getValue(tempoTick),
                    startMs = elapsedMs
                )
            }
            segments = built
        }

        fun millisecondsAt(tick: Long): Long {
            var low = 0
            var high = segments.lastIndex
            while (low < high) {
                val middle = (low + high + 1) ushr 1
                if (segments[middle].startTick <= tick) {
                    low = middle
                } else {
                    high = middle - 1
                }
            }
            val segment = segments[low]
            val milliseconds = segment.startMs +
                (tick - segment.startTick) *
                segment.microsecondsPerQuarter.toDouble() / ppq / 1000.0
            return milliseconds.roundToLong()
        }
    }

    private class Reader(
        private val bytes: ByteArray,
        private var position: Int = 0,
        private val limit: Int = bytes.size
    ) {
        val remaining: Int
            get() = limit - position

        fun readByte(): Int {
            requireAvailable(1)
            return bytes[position++].toInt() and 0xFF
        }

        fun readDataByte(): Int {
            val value = readByte()
            if (value and 0x80 != 0) {
                throw MidiParseException(MidiError.TRUNCATED, MidiMessages.CORRUPT)
            }
            return value
        }

        fun readUInt16(): Int = (readByte() shl 8) or readByte()

        fun readUInt32(): Long {
            return (readByte().toLong() shl 24) or
                (readByte().toLong() shl 16) or
                (readByte().toLong() shl 8) or
                readByte().toLong()
        }

        fun readUnsigned24(): Int = (readByte() shl 16) or (readByte() shl 8) or readByte()

        fun readVlq(): Long {
            var value = 0L
            repeat(4) {
                val byte = readByte()
                value = (value shl 7) or (byte and 0x7F).toLong()
                if (byte and 0x80 == 0) return value
            }
            throw MidiParseException(MidiError.TRUNCATED, MidiMessages.CORRUPT)
        }

        fun readVlqLength(): Int {
            val length = readVlq()
            if (length > Int.MAX_VALUE) {
                throw MidiParseException(MidiError.TRUNCATED, MidiMessages.CORRUPT)
            }
            return length.toInt()
        }

        fun readAscii(length: Int): String {
            return String(readBytes(length), StandardCharsets.US_ASCII)
        }

        fun readBytes(length: Int): ByteArray {
            if (length < 0) {
                throw MidiParseException(MidiError.TRUNCATED, MidiMessages.CORRUPT)
            }
            requireAvailable(length)
            val result = bytes.copyOfRange(position, position + length)
            position += length
            return result
        }

        fun readSlice(length: Long): ByteArray {
            if (length > Int.MAX_VALUE) {
                throw MidiParseException(MidiError.TRUNCATED, MidiMessages.CORRUPT)
            }
            return readBytes(length.toInt())
        }

        fun skip(length: Int) {
            if (length < 0) {
                throw MidiParseException(MidiError.TRUNCATED, MidiMessages.CORRUPT)
            }
            requireAvailable(length)
            position += length
        }

        private fun requireAvailable(length: Int) {
            if (length < 0 || length > remaining) {
                throw MidiParseException(MidiError.TRUNCATED, MidiMessages.CORRUPT)
            }
        }
    }

    private companion object {
        const val DEFAULT_TEMPO = 500_000
        const val PERCUSSION_CHANNEL = 9
    }
}

private fun ByteArray.hasAscii(offset: Int, text: String): Boolean {
    if (offset < 0 || offset + text.length > size) return false
    for (index in text.indices) {
        if (this[offset + index].toInt() and 0xFF != text[index].code) return false
    }
    return true
}
