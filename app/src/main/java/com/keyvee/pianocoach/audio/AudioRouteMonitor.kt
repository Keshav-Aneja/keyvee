package com.keyvee.pianocoach.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean

internal interface AudioRouteMonitor {
    fun start()
    fun stop()
}

internal fun interface AudioRouteMonitorFactory {
    fun create(onRouteChanged: () -> Unit): AudioRouteMonitor
}

/**
 * Watches input-device changes for the duration of one capture run.
 *
 * A callback is dispatched at most once per run. It runs on a dedicated handler
 * thread so stopping and joining the capture reader cannot block a system audio
 * callback thread.
 */
internal class AndroidAudioRouteMonitor(
    context: Context,
    private val onRouteChanged: () -> Unit,
    private val clock: () -> Long = SystemClock::elapsedRealtime
) : AudioRouteMonitor {
    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val lock = Any()
    private val notified = AtomicBoolean(false)
    private val routeGate = AudioRouteChangeGate(
        settleMs = ROUTE_SETTLE_MS,
        clock = clock
    )

    private var handlerThread: HandlerThread? = null
    private var callback: AudioDeviceCallback? = null

    @Synchronized
    override fun start() {
        if (handlerThread != null || audioManager == null) return
        notified.set(false)
        val initialInputIds = inputDeviceIds()
        synchronized(lock) {
            routeGate.start(initialInputIds)
        }

        val thread = HandlerThread(
            "keyvee-audio-route",
            Process.THREAD_PRIORITY_AUDIO
        ).apply { start() }
        val deviceCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                observeInputDevices()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                observeInputDevices()
            }
        }

        try {
            audioManager.registerAudioDeviceCallback(
                deviceCallback,
                Handler(thread.looper)
            )
        } catch (_: Throwable) {
            thread.quitSafely()
            return
        }

        handlerThread = thread
        callback = deviceCallback
    }

    @Synchronized
    override fun stop() {
        val thread = handlerThread
        val deviceCallback = callback
        handlerThread = null
        callback = null
        synchronized(lock) {
            routeGate.stop()
        }

        if (deviceCallback != null && audioManager != null) {
            try {
                audioManager.unregisterAudioDeviceCallback(deviceCallback)
            } catch (_: Throwable) {
                // The system may already have removed the callback with the route.
            }
        }
        thread?.quitSafely()
    }

    private fun observeInputDevices() {
        if (audioManager == null) return
        val currentIds = inputDeviceIds()
        val changed = synchronized(lock) {
            if (handlerThread == null) return
            routeGate.update(currentIds)
        }
        if (changed) notifyRouteChanged()
    }

    private fun inputDeviceIds(): Set<Int> =
        audioManager
            ?.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .orEmpty()
            .filter { it.isSource }
            .map { it.id }
            .toSet()

    private fun notifyRouteChanged() {
        if (notified.compareAndSet(false, true)) {
            onRouteChanged()
        }
    }

    private companion object {
        const val ROUTE_SETTLE_MS = 1_000L
    }
}

/**
 * Coalesces startup device churn into the initial route baseline.
 *
 * Registering an AudioDeviceCallback can replay already-present inputs, and
 * opening AudioRecord can make the host input appear just after capture starts.
 * Only a set change after [settleMs] represents a route replacement.
 */
internal class AudioRouteChangeGate(
    private val settleMs: Long,
    private val clock: () -> Long
) {
    private var baseline: Set<Int> = emptySet()
    private var armedAtMs = Long.MAX_VALUE

    fun start(initial: Set<Int>) {
        baseline = initial
        armedAtMs = clock() + settleMs
    }

    fun stop() {
        baseline = emptySet()
        armedAtMs = Long.MAX_VALUE
    }

    fun update(current: Set<Int>): Boolean {
        if (clock() < armedAtMs) {
            baseline = current
            return false
        }
        if (current == baseline) return false

        baseline = current
        return true
    }
}
