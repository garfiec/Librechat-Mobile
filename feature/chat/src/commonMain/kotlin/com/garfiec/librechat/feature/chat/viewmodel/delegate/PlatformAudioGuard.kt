package com.garfiec.librechat.feature.chat.viewmodel.delegate

/**
 * Holds the device's audio while a hands-free chat listens, and says when a call or another app's
 * sound takes it.
 */
interface PlatformAudioGuard {
    /** Takes the audio, or returns false when a call holds it. [onLost] runs on the main thread. */
    fun acquire(onLost: () -> Unit): Boolean

    /** Hands the audio back; safe to call when nothing is held. */
    fun release()
}
