package com.keyvee.pianocoach.audio

import java.util.concurrent.atomic.AtomicReference

/**
 * Process-wide ownership of the single live microphone stream.
 *
 * Capture takes the lease immediately before AudioRecord.startRecording and
 * releases it only after the reader has been stopped. Two screens therefore
 * cannot leave two AudioRecord instances recording at the same time.
 */
internal interface AudioCaptureLease {
    val isHeld: Boolean

    fun acquire(owner: Any): Boolean
    fun release(owner: Any)
}

internal class AtomicAudioCaptureLease : AudioCaptureLease {
    private val owner = AtomicReference<Any?>(null)

    override val isHeld: Boolean
        get() = owner.get() != null

    override fun acquire(owner: Any): Boolean = this.owner.compareAndSet(null, owner)

    override fun release(owner: Any) {
        this.owner.compareAndSet(owner, null)
    }
}

internal object ProcessAudioCaptureLease : AudioCaptureLease {
    private val delegate = AtomicAudioCaptureLease()

    override val isHeld: Boolean
        get() = delegate.isHeld

    override fun acquire(owner: Any): Boolean = delegate.acquire(owner)

    override fun release(owner: Any) = delegate.release(owner)
}
