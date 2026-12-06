package com.keyvee.pianocoach.lab

import android.content.Context
import com.keyvee.detector.engine.DetectionEvent
import com.keyvee.pianocoach.audio.AudioBlock
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * Configuration for one lab recording session.
 *
 * [deviceInfo] and [settings] are snapshotted into every exported [LabLog].
 * The sample rate in [deviceInfo] should be the actual capture rate.
 */
data class LabRecorderConfig(
    val deviceInfo: LabDeviceInfo,
    val settings: LabSettingsSnapshot,
    val preEventMs: Long = 1_500L,
    val postEventMs: Long = 1_500L,
    val recordAudioByDefault: Boolean = false
) {
    init {
        require(deviceInfo.sampleRate > 0) { "deviceInfo.sampleRate must be positive" }
        require(preEventMs >= 0L) { "preEventMs must not be negative" }
        require(postEventMs >= 0L) { "postEventMs must not be negative" }
    }
}

/**
 * File-backed [LabRecorder].
 *
 * Detection events are always logged. Microphone audio is buffered only while
 * [setAudioRecordingEnabled] is true, and it is discarded/never captured during
 * normal practice because practice does not attach this recorder.
 *
 * Clips are written to `<cacheDir>/lab/<sessionId>/audio/0001.wav`. Each clip
 * contains up to 1.5 seconds before the detection callback and 1.5 seconds
 * after it. If recording is stopped before the post-roll completes, the partial
 * clip is still written.
 */
class LabRecorderImpl(
    private val cacheRoot: File,
    private val config: LabRecorderConfig,
    private val clock: Clock = Clock.systemUTC(),
    private val onAudioWriteError: ((Throwable) -> Unit)? = null
) : LabRecorder {
    constructor(
        context: Context,
        config: LabRecorderConfig,
        clock: Clock = Clock.systemUTC(),
        onAudioWriteError: ((Throwable) -> Unit)? = null
    ) : this(
        cacheRoot = context.applicationContext.cacheDir,
        config = config,
        clock = clock,
        onAudioWriteError = onAudioWriteError
    )

    private val lock = Any()
    private var started = false
    private var sessionId: String? = null
    private var sessionDirectory: File? = null
    private var createdAt: String = ""
    private var sampleRate: Int = config.deviceInfo.sampleRate
    private var ring = SampleRing(samplesForMs(config.preEventMs, sampleRate))
    private var audioRecordingEnabled = config.recordAudioByDefault
    private val events = mutableListOf<LabEventRecord>()
    private val pendingClips = mutableListOf<PendingClip>()
    private val completedClips = sortedMapOf<Int, CompletedClip>()
    private var nextClipNumber = 1
    private var lastCompletedLog: LabLog? = null
    private var lastAudioWriteError: Throwable? = null

    /** Events captured so far, including labels applied through [labelLast]. */
    val eventRecords: List<LabEventRecord>
        get() = synchronized(lock) { events.toList() }

    /** Clips already finalized on disk, in deterministic clip-number order. */
    val audioFiles: List<File>
        get() = synchronized(lock) { completedClips.values.map { it.file } }

    val audioRelativePaths: List<String>
        get() = synchronized(lock) { completedClips.values.map { it.relativePath } }

    val audioIsRecording: Boolean
        get() = synchronized(lock) { audioRecordingEnabled }

    val audioWriteError: Throwable?
        get() = synchronized(lock) { lastAudioWriteError }

    override fun start(sessionId: String) {
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
        synchronized(lock) {
            val canonicalCache = cacheRoot.canonicalFile
            val labRoot = LabStorage.labRoot(canonicalCache).canonicalFile
            require(labRoot.parentFile == canonicalCache) {
                "Lab directory escaped the app cache: ${labRoot.path}"
            }
            val directory = LabStorage.sessionDir(canonicalCache, sessionId).canonicalFile
            require(directory.parentFile == labRoot) {
                "Lab session escaped the lab cache: ${directory.path}"
            }
            if (directory.exists()) {
                LabStorage.deleteSessionDir(canonicalCache, sessionId)
            }
            val audioDirectory = LabStorage.audioDir(directory)
            if (!audioDirectory.mkdirs() && !audioDirectory.isDirectory) {
                throw IOException("Unable to create lab audio directory: ${audioDirectory.path}")
            }

            this.sessionId = sessionId.trim()
            sessionDirectory = directory
            createdAt = Instant.now(clock).toString()
            sampleRate = config.deviceInfo.sampleRate
            ring = SampleRing(samplesForMs(config.preEventMs, sampleRate))
            events.clear()
            pendingClips.clear()
            completedClips.clear()
            nextClipNumber = 1
            lastCompletedLog = null
            lastAudioWriteError = null
            started = true
        }
    }

    override fun onBlock(block: AudioBlock) {
        synchronized(lock) {
            if (!started || !audioRecordingEnabled || block.samples.isEmpty()) return
            if (block.sampleRate <= 0) return
            if (block.sampleRate != sampleRate) {
                finishPendingClips()
                sampleRate = block.sampleRate
                ring = SampleRing(samplesForMs(config.preEventMs, sampleRate))
            }

            ring.append(block.samples)
            appendToPendingClips(block.samples)
        }
    }

    override fun onDetection(event: DetectionEvent) {
        synchronized(lock) {
            if (!started) return
            events += event.toLabEventRecord()
            if (!audioRecordingEnabled) return

            val preSampleCount = ring.size.coerceAtMost(
                samplesForMs(config.preEventMs, sampleRate)
            )
            val postSampleCount = samplesForMs(config.postEventMs, sampleRate)
            val targetLength = preSampleCount + postSampleCount
            if (targetLength == 0) return

            val samples = FloatArray(targetLength)
            ring.copyTail(preSampleCount, samples)
            val clipNumber = nextClipNumber++
            val relativePath = LabStorage.clipRelativePath(clipNumber)
            val clipFile = File(checkNotNull(sessionDirectory), relativePath)
            pendingClips += PendingClip(
                clipNumber = clipNumber,
                file = clipFile,
                relativePath = relativePath,
                sampleRate = sampleRate,
                samples = samples,
                length = preSampleCount,
                targetLength = targetLength
            )
            if (pendingClips.size > MAX_PENDING_CLIPS) {
                writeClip(pendingClips.removeAt(0), partial = true)
            }
            finishCompletedPendingClips()
        }
    }

    override fun labelLast(label: LabLabel) {
        synchronized(lock) {
            if (events.isEmpty()) return
            val index = events.lastIndex
            events[index] = events[index].copy(label = label)
        }
    }

    override fun setAudioRecordingEnabled(enabled: Boolean) {
        synchronized(lock) {
            if (audioRecordingEnabled == enabled) return
            if (!enabled) {
                finishPendingClips()
                ring.clear()
            } else {
                ring.clear()
            }
            audioRecordingEnabled = enabled
        }
    }

    override fun stop(): LabLog {
        synchronized(lock) {
            lastCompletedLog?.let { return it }
            check(started) { "LabRecorder.stop() called before start()" }
            finishPendingClips()
            started = false
            return buildLogLocked().also { lastCompletedLog = it }
        }
    }

    private fun appendToPendingClips(samples: FloatArray) {
        if (pendingClips.isEmpty()) return
        val iterator = pendingClips.iterator()
        while (iterator.hasNext()) {
            val clip = iterator.next()
            clip.append(samples)
            if (clip.isComplete) {
                writeClip(clip, partial = false)
                iterator.remove()
            }
        }
    }

    private fun finishCompletedPendingClips() {
        val iterator = pendingClips.iterator()
        while (iterator.hasNext()) {
            val clip = iterator.next()
            if (clip.isComplete) {
                writeClip(clip, partial = false)
                iterator.remove()
            }
        }
    }

    private fun finishPendingClips() {
        pendingClips.forEach { writeClip(it, partial = true) }
        pendingClips.clear()
    }

    private fun writeClip(clip: PendingClip, partial: Boolean) {
        if (clip.length == 0) return
        val writeLength = if (partial) clip.length else clip.targetLength
        if (writeLength == 0) return
        try {
            WavPcm16.write(
                file = clip.file,
                samples = clip.samples,
                sampleCount = writeLength,
                sampleRate = clip.sampleRate
            )
            completedClips[clip.clipNumber] = CompletedClip(clip.file, clip.relativePath)
        } catch (error: IOException) {
            recordAudioError(error)
        } catch (error: RuntimeException) {
            recordAudioError(error)
        }
    }

    private fun recordAudioError(error: Throwable) {
        lastAudioWriteError = error
        try {
            onAudioWriteError?.invoke(error)
        } catch (_: Throwable) {
            // A recorder must never take down the capture thread because a
            // diagnostic listener failed.
        }
    }

    private fun buildLogLocked(): LabLog = LabLog(
        sessionId = checkNotNull(sessionId),
        createdAt = createdAt,
        device = config.deviceInfo,
        settings = config.settings,
        events = events.toList(),
        audio = completedClips.values.map { it.relativePath }
    )

    private fun samplesForMs(milliseconds: Long, rate: Int): Int {
        if (milliseconds <= 0L) return 0
        return ceil(milliseconds.toDouble() * rate / 1_000.0)
            .toLong()
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
    }

    private class CompletedClip(
        val file: File,
        val relativePath: String
    )

    private class PendingClip(
        val clipNumber: Int,
        val file: File,
        val relativePath: String,
        val sampleRate: Int,
        val samples: FloatArray,
        var length: Int,
        val targetLength: Int
    ) {
        val isComplete: Boolean
            get() = length >= targetLength

        fun append(source: FloatArray) {
            if (isComplete) return
            val count = (targetLength - length).coerceAtMost(source.size)
            source.copyInto(samples, destinationOffset = length, startIndex = 0, endIndex = count)
            length += count
        }
    }

    /**
     * Fixed-capacity ring. [copyTail] returns the most recent samples in
     * chronological order.
     */
    private class SampleRing(private var capacity: Int) {
        private var data = FloatArray(capacity)
        private var writeIndex = 0
        var size = 0
            private set

        fun append(source: FloatArray) {
            if (capacity == 0 || source.isEmpty()) return
            val sourceStart = (source.size - capacity).coerceAtLeast(0)
            for (index in sourceStart until source.size) {
                data[writeIndex] = source[index]
                writeIndex = (writeIndex + 1) % capacity
                if (size < capacity) size++
            }
        }

        fun copyTail(sampleCount: Int, destination: FloatArray) {
            val count = sampleCount.coerceIn(0, minOf(size, destination.size))
            if (count == 0 || capacity == 0) return
            val start = (writeIndex - count + capacity) % capacity
            val first = minOf(count, capacity - start)
            data.copyInto(destination, destinationOffset = 0, startIndex = start, endIndex = start + first)
            if (first < count) {
                data.copyInto(
                    destination,
                    destinationOffset = first,
                    startIndex = 0,
                    endIndex = count - first
                )
            }
        }

        fun clear() {
            writeIndex = 0
            size = 0
        }
    }

    companion object {
        private const val MAX_PENDING_CLIPS = 8
    }
}

/**
 * Converts a detector event into the stable lab-log shape without changing the
 * detector event or its expected/detected sets.
 */
fun DetectionEvent.toLabEventRecord(label: LabLabel? = null): LabEventRecord {
    val expected = expectedMidis
        .ifEmpty { listOf(expectedMidi) }
        .distinct()
        .sorted()
    val detected = detectedMidis
        .ifEmpty { detectedMidi?.let(::listOf) ?: emptyList() }
        .distinct()
        .sorted()
    val expectedSet = expected.toSet()
    val detectedSet = detected.toSet()
    val reportedMissing = missingMidis
        .distinct()
        .sorted()
        .filter { it in expectedSet && it !in detectedSet }
    val reportedExtra = extraMidis
        .distinct()
        .sorted()
        .filter { it in detectedSet && it !in expectedSet }
    // Detector events normally supply both fields. Deriving them when a field
    // is absent keeps older/simplified adapters and v1 log fixtures useful.
    val missing = reportedMissing.ifEmpty {
        expected.filterNot { it in detectedSet }
    }
    val extra = reportedExtra.ifEmpty {
        detected.filterNot { it in expectedSet }
    }
    return LabEventRecord(
        tMs = decisionTimeMs.roundToLong(),
        expectedMidis = expected,
        detectedMidis = detected,
        decision = decision.name.lowercase(Locale.ROOT),
        expectedScoreDb = features.expectedScoreDb.finiteOrZero(),
        bestScoreDb = features.bestScoreDb.finiteOrZero(),
        onset = features.onsetFlux > 0.0,
        latencyMs = latencyMs.finiteOrZero(),
        label = label,
        missingMidis = missing,
        extraMidis = extra,
        noteCount = detected.size,
        chordSize = expected.size
    )
}

private fun Double.finiteOrZero(): Double = if (isFinite()) this else 0.0
