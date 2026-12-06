package com.keyvee.pianocoach.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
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
    private val onRouteChanged: () -> Unit
) : AudioRouteMonitor {
    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val notified = AtomicBoolean(false)

    private var handlerThread: HandlerThread? = null
    private var callback: AudioDeviceCallback? = null

    @Synchronized
    override fun start() {
        if (handlerThread != null || audioManager == null) return
        notified.set(false)

        val thread = HandlerThread(
            "keyvee-audio-route",
            Process.THREAD_PRIORITY_AUDIO
        ).apply { start() }
        val deviceCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                if (addedDevices.any { it.isSource }) notifyRouteChanged()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                if (removedDevices.any { it.isSource }) notifyRouteChanged()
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

        if (deviceCallback != null && audioManager != null) {
            try {
                audioManager.unregisterAudioDeviceCallback(deviceCallback)
            } catch (_: Throwable) {
                // The system may already have removed the callback with the route.
            }
        }
        thread?.quitSafely()
    }

    private fun notifyRouteChanged() {
        if (notified.compareAndSet(false, true)) {
            onRouteChanged()
        }
    }
}
